package me.ddggdd135.slimeae.api.database.v3;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import me.ddggdd135.slimeae.libs.gugulib.GuguLibSupport;

public class JournalWriter {
    private static final Logger logger = Logger.getLogger("SlimeAE-Journal");
    private final int batchSize;
    private final WriteConcurrencyStrategy writeStrategy;
    private final DirtyTracker dirtyTracker;
    private final ConnectionManager connMgr;

    public JournalWriter(WriteConcurrencyStrategy writeStrategy, DirtyTracker dirtyTracker, ConnectionManager connMgr) {
        this(writeStrategy, dirtyTracker, connMgr, 2000);
    }

    public JournalWriter(WriteConcurrencyStrategy writeStrategy, DirtyTracker dirtyTracker, ConnectionManager connMgr,
            int batchSize) {
        if (batchSize < 1) throw new IllegalArgumentException("journal-flush-batch-size must be positive");
        this.batchSize = batchSize;
        this.writeStrategy = writeStrategy;
        this.dirtyTracker = dirtyTracker;
        this.connMgr = connMgr;
    }

    public void flush() {
        flushRows(null);
    }

    /** 与 flush 相同，但向调用方返回真实落盘结果。 */
    /** @return 实际写入的日志行数；-1 表示失败，0 表示没有待写变更。 */
    public int flushAndReport() {
        return flushRows(null);
    }

    public void flushCell(UUID cellUUID) {
        flushRows(cellUUID);
    }

    /** 将摘取、写入、确认放在同一个临界区。业务线程仍可向下一批记录变更。 */
    synchronized int flushRows(UUID cellUUID) {
        if (!validateServerUuid()) return -1;
        List<JournalRow> rows = cellUUID == null ? dirtyTracker.drainPhase1() : dirtyTracker.drainCell(cellUUID);
        if (rows.isEmpty()) return 0;
        boolean committed = false;
        try {
            for (List<JournalRow> batch : partition(rows, batchSize)) {
                if (!writeStrategy.acquireJournalWrite(5, TimeUnit.SECONDS)) {
                    logger.warning("Timed out waiting for journal write lock");
                    return -1;
                }
                try {
                    batchInsertJournal(batch);
                } finally {
                    writeStrategy.releaseJournalWrite();
                }
            }
            dirtyTracker.commitFlush();
            committed = true;
            return rows.size();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.log(Level.WARNING, "Journal flush interrupted", e);
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Journal flush failed, retaining pending changes", e);
        } finally {
            if (!committed) dirtyTracker.rollbackFlush();
        }
        return -1;
    }

    private void batchInsertJournal(List<JournalRow> rows) throws SQLException {
        String sql = "INSERT INTO ae_v3_journal (cell_uuid, op, tpl_id, new_amount, crc32, timestamp, applied) "
                + "VALUES (?, ?, ?, ?, ?, ?, 0)";
        try (Connection conn = connMgr.getWriteConnection()) {
            conn.setAutoCommit(false);
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                for (JournalRow row : rows) {
                    ps.setString(1, row.cellUuid());
                    ps.setString(2, String.valueOf(row.op()));
                    if (row.tplId() != null) ps.setLong(3, row.tplId());
                    else ps.setNull(3, java.sql.Types.BIGINT);
                    if (row.newAmount() != null) ps.setLong(4, row.newAmount());
                    else ps.setNull(4, java.sql.Types.BIGINT);
                    ps.setInt(5, row.crc32());
                    ps.setLong(6, row.timestamp());
                    ps.addBatch();
                }
                ps.executeBatch();
                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            }
        }
    }

    static <T> List<List<T>> partition(List<T> list, int batchSize) {
        List<List<T>> batches = new ArrayList<>();
        for (int i = 0; i < list.size(); i += batchSize) {
            batches.add(list.subList(i, Math.min(i + batchSize, list.size())));
        }
        return batches;
    }

    private boolean validateServerUuid() {
        String expected = GuguLibSupport.getServerUUID().toString();
        try (Connection conn = connMgr.getReadConnection();
                PreparedStatement ps =
                        conn.prepareStatement("SELECT cell_uuid FROM ae_v3_cell_meta WHERE server_uuid NOT IN (?, ?) LIMIT 1")) {
            ps.setString(1, expected);
            ps.setString(2, GuguLibSupport.getLegacyServerUUID().toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    logger.severe("Found cell belonging to a different server: " + rs.getString(1)
                            + "; aborting journal flush to prevent cross-server data corruption.");
                    return false;
                }
            }
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Server UUID validation failed, retaining pending changes", e);
            return false;
        }
        return true;
    }
}
