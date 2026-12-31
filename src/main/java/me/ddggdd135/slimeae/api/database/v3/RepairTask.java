package me.ddggdd135.slimeae.api.database.v3;

import java.sql.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.api.items.ItemKey;
import org.bukkit.inventory.ItemStack;

public class RepairTask {
    private final ConnectionManager connMgr;
    private final DDLProvider ddl;
    private final boolean dryRun;
    private final int maxLevel;
    @Nullable private final String cellFilter;
    private final Function<ItemTemplateRegistry.ItemTemplate, ItemKey> keyResolver;
    private final List<String> report = new ArrayList<>();
    private final Set<UUID> touchedCells = new HashSet<>();

    public RepairTask(ConnectionManager connMgr, DDLProvider ddl, int maxLevel, boolean dryRun) {
        this(connMgr, ddl, maxLevel, dryRun, null, null);
    }

    public RepairTask(
            ConnectionManager connMgr, DDLProvider ddl, int maxLevel, boolean dryRun, @Nullable String cellFilter) {
        this(connMgr, ddl, maxLevel, dryRun, cellFilter, null);
    }

    /** 测试可注入纯内存解码器；生产路径反序列化真实物品并比较完整 ItemKey。 */
    RepairTask(
            ConnectionManager connMgr,
            DDLProvider ddl,
            int maxLevel,
            boolean dryRun,
            @Nullable String cellFilter,
            @Nullable Function<ItemTemplateRegistry.ItemTemplate, ItemKey> keyResolver) {
        this.connMgr = connMgr;
        this.ddl = ddl;
        this.maxLevel = maxLevel;
        this.dryRun = dryRun;
        this.cellFilter = cellFilter;
        this.keyResolver = keyResolver != null
                ? keyResolver
                : tpl -> {
                    ItemStack stack = ItemTemplateRegistry.templateToItemStack(tpl);
                    return stack == null ? null : new ItemKey(stack);
                };
    }

    /** 实际被合并过的元件 UUID，供命令在修复后清缓存与复位熔断。 */
    public Set<UUID> getTouchedCells() {
        return Set.copyOf(touchedCells);
    }

    public List<String> run() {
        report.clear();
        touchedCells.clear();
        if (maxLevel >= 0) level0IntegrityCheck();
        if (maxLevel >= 1) level1TableStructure();
        if (maxLevel >= 2) level2RowCrc();
        if (maxLevel >= 3) level3LogicConsistency();
        if (maxLevel >= 4) level4OrphanReferences();
        if (maxLevel >= 5) level5DuplicateTemplates();
        return report;
    }

    private void level0IntegrityCheck() {
        if (connMgr.isMysql()) {
            report.add("[L0] Skipped: integrity_check not available for MySQL");
            return;
        }
        try (Connection conn = connMgr.getReadConnection();
                Statement stmt = conn.createStatement();
                ResultSet rs = stmt.executeQuery("PRAGMA integrity_check")) {
            if (rs.next()) {
                String result = rs.getString(1);
                if ("ok".equalsIgnoreCase(result)) {
                    report.add("[L0] PASS: Database integrity check OK");
                } else {
                    report.add("[L0] FAIL: " + result);
                }
            }
        } catch (SQLException e) {
            report.add("[L0] ERROR: " + e.getMessage());
        }
    }

    private void level1TableStructure() {
        String[] tables = {
            "ae_v3_schema_info",
            "ae_v3_item_templates",
            "ae_v3_cell_meta",
            "ae_v3_cell_items",
            "ae_v3_journal",
            "ae_v3_journal_archive",
            "ae_v3_reskin_data"
        };
        int missing = 0;
        for (String table : tables) {
            try (Connection conn = connMgr.getReadConnection();
                    ResultSet rs = conn.getMetaData().getTables(null, null, table, null)) {
                if (!rs.next()) {
                    report.add("[L1] MISSING TABLE: " + table);
                    missing++;
                    if (!dryRun) {
                        rebuildTable(table);
                        report.add("[L1] REBUILT: " + table);
                    }
                }
            } catch (SQLException e) {
                report.add("[L1] ERROR checking " + table + ": " + e.getMessage());
            }
        }
        if (missing == 0) {
            report.add("[L1] PASS: All tables present");
        }
    }

    private void rebuildTable(String table) {
        try (Connection conn = connMgr.getWriteConnection();
                Statement stmt = conn.createStatement()) {
            switch (table) {
                case "ae_v3_schema_info":
                    stmt.execute(ddl.createSchemaInfoTable());
                    break;
                case "ae_v3_item_templates":
                    stmt.execute(ddl.createItemTemplatesTable());
                    break;
                case "ae_v3_cell_meta":
                    stmt.execute(ddl.createCellMetaTable());
                    break;
                case "ae_v3_cell_items":
                    stmt.execute(ddl.createCellItemsTable());
                    break;
                case "ae_v3_journal":
                    stmt.execute(ddl.createJournalTable());
                    break;
                case "ae_v3_journal_archive":
                    stmt.execute(ddl.createJournalArchiveTable());
                    break;
                case "ae_v3_reskin_data":
                    stmt.execute(ddl.createReskinTable());
                    break;
            }
        } catch (SQLException e) {
            report.add("[L1] REBUILD FAILED " + table + ": " + e.getMessage());
        }
    }

    private void level2RowCrc() {
        int corrupted = 0;
        int repaired = 0;
        try (Connection conn = connMgr.getReadConnection();
                Statement stmt = conn.createStatement();
                ResultSet rs = stmt.executeQuery("SELECT cell_uuid, tpl_id, amount, crc32 FROM ae_v3_cell_items")) {
            while (rs.next()) {
                String cellUuid = rs.getString("cell_uuid");
                long tplId = rs.getLong("tpl_id");
                long amount = rs.getLong("amount");
                int storedCrc = rs.getInt("crc32");
                int expectedCrc = CRC32Utils.computeCellItem(cellUuid, tplId, amount);
                if (storedCrc != expectedCrc) {
                    corrupted++;
                    report.add("[L2] CRC mismatch: cell=" + cellUuid + " tpl=" + tplId + " expected=" + expectedCrc
                            + " actual=" + storedCrc);
                    if (!dryRun) {
                        Long journalAmount = findLatestJournalAmount(cellUuid, tplId);
                        if (journalAmount != null) {
                            repairCellItem(cellUuid, tplId, journalAmount);
                            repaired++;
                        }
                    }
                }
            }
        } catch (SQLException e) {
            report.add("[L2] ERROR: " + e.getMessage());
        }
        if (corrupted == 0) {
            report.add("[L2] PASS: All CRC32 values valid");
        } else {
            report.add("[L2] FOUND " + corrupted + " corrupted rows, repaired " + repaired);
        }
    }

    private Long findLatestJournalAmount(String cellUuid, long tplId) {
        String sql = "SELECT new_amount FROM ae_v3_journal "
                + "WHERE cell_uuid = ? AND tpl_id = ? AND op = 'P' "
                + "ORDER BY journal_id DESC LIMIT 1";
        try (Connection conn = connMgr.getReadConnection();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, cellUuid);
            ps.setLong(2, tplId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return rs.getLong("new_amount");
            }
        } catch (SQLException ignored) {
        }
        String archiveSql = "SELECT new_amount FROM ae_v3_journal_archive "
                + "WHERE cell_uuid = ? AND tpl_id = ? AND op = 'P' "
                + "ORDER BY timestamp DESC LIMIT 1";
        try (Connection conn = connMgr.getReadConnection();
                PreparedStatement ps = conn.prepareStatement(archiveSql)) {
            ps.setString(1, cellUuid);
            ps.setLong(2, tplId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return rs.getLong("new_amount");
            }
        } catch (SQLException ignored) {
        }
        return null;
    }

    private void repairCellItem(String cellUuid, long tplId, long amount) {
        int crc = CRC32Utils.computeCellItem(cellUuid, tplId, amount);
        try (Connection conn = connMgr.getWriteConnection();
                PreparedStatement ps =
                        conn.prepareStatement("UPDATE ae_v3_cell_items SET amount = ?, crc32 = ?, updated_at = ? "
                                + "WHERE cell_uuid = ? AND tpl_id = ?")) {
            ps.setLong(1, amount);
            ps.setInt(2, crc);
            ps.setLong(3, System.currentTimeMillis());
            ps.setString(4, cellUuid);
            ps.setLong(5, tplId);
            ps.executeUpdate();
        } catch (SQLException e) {
            report.add("[L2] REPAIR FAILED: cell=" + cellUuid + " tpl=" + tplId + ": " + e.getMessage());
        }
    }

    private void level3LogicConsistency() {
        int inconsistent = 0;
        try (Connection conn = connMgr.getReadConnection();
                Statement stmt = conn.createStatement();
                ResultSet rs = stmt.executeQuery("SELECT cell_uuid, `stored` FROM ae_v3_cell_meta")) {
            while (rs.next()) {
                String cellUuid = rs.getString("cell_uuid");
                long metaStored = rs.getLong("stored");
                long actualStored = queryActualStored(cellUuid);
                if (metaStored != actualStored) {
                    inconsistent++;
                    report.add("[L3] Stored mismatch: cell=" + cellUuid + " meta=" + metaStored + " actual="
                            + actualStored);
                    if (!dryRun) {
                        fixStored(cellUuid, actualStored);
                    }
                }
            }
        } catch (SQLException e) {
            report.add("[L3] ERROR: " + e.getMessage());
        }
        if (inconsistent == 0) {
            report.add("[L3] PASS: All stored counts consistent");
        } else {
            report.add("[L3] FIXED " + inconsistent + " inconsistent cells");
        }
    }

    private long queryActualStored(String cellUuid) {
        try (Connection conn = connMgr.getReadConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "SELECT COALESCE(SUM(amount), 0) FROM ae_v3_cell_items WHERE cell_uuid = ?")) {
            ps.setString(1, cellUuid);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return rs.getLong(1);
            }
        } catch (SQLException ignored) {
        }
        return 0;
    }

    private void fixStored(String cellUuid, long actualStored) {
        try (Connection conn = connMgr.getWriteConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "UPDATE ae_v3_cell_meta SET `stored` = ?, updated_at = ? WHERE cell_uuid = ?")) {
            ps.setLong(1, actualStored);
            ps.setLong(2, System.currentTimeMillis());
            ps.setString(3, cellUuid);
            ps.executeUpdate();
        } catch (SQLException e) {
            report.add("[L3] FIX FAILED: cell=" + cellUuid + ": " + e.getMessage());
        }
    }

    private void level4OrphanReferences() {
        int orphans = 0;
        try (Connection conn = connMgr.getReadConnection();
                Statement stmt = conn.createStatement();
                ResultSet rs = stmt.executeQuery("SELECT DISTINCT ci.tpl_id, ci.cell_uuid FROM ae_v3_cell_items ci "
                        + "LEFT JOIN ae_v3_item_templates it ON ci.tpl_id = it.tpl_id "
                        + "WHERE it.tpl_id IS NULL")) {
            while (rs.next()) {
                orphans++;
                long tplId = rs.getLong("tpl_id");
                String cellUuid = rs.getString("cell_uuid");
                report.add("[L4] Orphan reference: cell=" + cellUuid + " tpl_id=" + tplId);
                if (!dryRun) {
                    deleteOrphanItem(cellUuid, tplId);
                }
            }
        } catch (SQLException e) {
            report.add("[L4] ERROR: " + e.getMessage());
        }
        if (orphans == 0) {
            report.add("[L4] PASS: No orphan references");
        } else {
            report.add("[L4] FOUND " + orphans + " orphan references" + (dryRun ? " (dry-run)" : ", removed"));
        }
    }

    private void deleteOrphanItem(String cellUuid, long tplId) {
        try (Connection conn = connMgr.getWriteConnection();
                PreparedStatement ps =
                        conn.prepareStatement("DELETE FROM ae_v3_cell_items WHERE cell_uuid = ? AND tpl_id = ?")) {
            ps.setString(1, cellUuid);
            ps.setLong(2, tplId);
            ps.executeUpdate();
        } catch (SQLException e) {
            report.add("[L4] DELETE FAILED: cell=" + cellUuid + " tpl=" + tplId + ": " + e.getMessage());
        }
    }

    /**
     * 合并同一元件内反序列化为相同 ItemKey 的多条 tpl_id 库存行。
     * 仅合并库存数量到主 tpl_id，不删除模板表记录，保持 stored 总量与物品数量守恒。
     */
    private void level5DuplicateTemplates() {
        int groups = 0;
        int merged = 0;
        try (Connection conn = connMgr.getReadConnection()) {
            Map<String, Map<Long, Long>> rows = readCellItems(conn);
            Set<Long> tplIds = new HashSet<>();
            for (Map<Long, Long> cellRows : rows.values()) tplIds.addAll(cellRows.keySet());
            Map<Long, ItemKey> resolved = resolveTemplateKeys(conn, tplIds);

            for (Map.Entry<String, Map<Long, Long>> cellEntry : rows.entrySet()) {
                String cellUuid = cellEntry.getKey();
                Map<ItemKey, List<Long>> byItem = new LinkedHashMap<>();
                for (long tplId : cellEntry.getValue().keySet()) {
                    ItemKey key = resolved.get(tplId);
                    if (key != null) byItem.computeIfAbsent(key, ignored -> new ArrayList<>()).add(tplId);
                }
                for (Map.Entry<ItemKey, List<Long>> group : byItem.entrySet()) {
                    if (group.getValue().size() <= 1) continue;
                    List<Long> ids = new ArrayList<>(group.getValue());
                    ids.sort(Long::compare);
                    long keep = ids.getFirst();
                    List<Long> duplicates = ids.subList(1, ids.size());
                    long amount = 0;
                    boolean overflow = false;
                    for (long id : ids) {
                        try {
                            amount = Math.addExact(amount, cellEntry.getValue().get(id));
                        } catch (ArithmeticException e) {
                            overflow = true;
                            break;
                        }
                    }
                    if (overflow) {
                        report.add("[L5] SKIP overflow: cell=" + cellUuid + " keep=" + keep + " ids=" + ids);
                        continue;
                    }
                    UUID uuid;
                    try {
                        uuid = UUID.fromString(cellUuid);
                    } catch (IllegalArgumentException e) {
                        continue;
                    }
                    groups++;
                    touchedCells.add(uuid);
                    report.add("[L5] Duplicate item: cell=" + cellUuid + " keep=" + keep
                            + " merge=" + duplicates + " amount=" + amount + (dryRun ? " (dry-run)" : ""));
                    if (!dryRun && mergeDuplicateRows(cellUuid, keep, duplicates, amount)) merged++;
                }
            }
        } catch (SQLException e) {
            report.add("[L5] ERROR: " + e.getMessage());
        }
        if (groups == 0) {
            report.add("[L5] PASS: No duplicate item templates found");
        } else {
            report.add("[L5] FOUND " + groups + " duplicate groups" + (dryRun ? " (dry-run)" : ", merged=" + merged));
        }
    }

    private Map<String, Map<Long, Long>> readCellItems(Connection conn) throws SQLException {
        String sql = "SELECT cell_uuid, tpl_id, amount FROM ae_v3_cell_items"
                + (cellFilter == null ? "" : " WHERE cell_uuid = ?");
        Map<String, Map<Long, Long>> rows = new LinkedHashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            if (cellFilter != null) ps.setString(1, cellFilter);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.computeIfAbsent(rs.getString(1), ignored -> new HashMap<>())
                            .put(rs.getLong(2), rs.getLong(3));
                }
            }
        }
        return rows;
    }

    private Map<Long, ItemKey> resolveTemplateKeys(Connection conn, Set<Long> tplIds) throws SQLException {
        Map<Long, ItemKey> resolved = new HashMap<>();
        List<Long> all = new ArrayList<>(tplIds);
        final int batchSize = 128;
        for (int start = 0; start < all.size(); start += batchSize) {
            List<Long> batch = all.subList(start, Math.min(start + batchSize, all.size()));
            String sql = "SELECT tpl_id, item_id, item_data, item_data_hash FROM ae_v3_item_templates WHERE tpl_id IN ("
                    + String.join(",", java.util.Collections.nCopies(batch.size(), "?")) + ")";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                for (int i = 0; i < batch.size(); i++) ps.setLong(i + 1, batch.get(i));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        long tplId = rs.getLong(1);
                        ItemTemplateRegistry.ItemTemplate tpl = new ItemTemplateRegistry.ItemTemplate(
                                tplId, rs.getString(2), rs.getString(3), rs.getLong(4));
                        try {
                            ItemKey key = keyResolver.apply(tpl);
                            if (key != null) resolved.put(tplId, key);
                        } catch (RuntimeException | LinkageError e) {
                            report.add("[L5] SKIP decode tpl_id=" + tplId + ": " + e.getMessage());
                        }
                    }
                }
            }
        }
        return resolved;
    }

    private boolean mergeDuplicateRows(String cellUuid, long keep, List<Long> duplicates, long amount) {
        try (Connection conn = connMgr.getWriteConnection()) {
            boolean autoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                long now = System.currentTimeMillis();
                try (PreparedStatement ps = conn.prepareStatement("UPDATE ae_v3_cell_items SET amount = ?, crc32 = ?,"
                        + " updated_at = ? WHERE cell_uuid = ? AND tpl_id = ?")) {
                    ps.setLong(1, amount);
                    ps.setInt(2, CRC32Utils.computeCellItem(cellUuid, keep, amount));
                    ps.setLong(3, now);
                    ps.setString(4, cellUuid);
                    ps.setLong(5, keep);
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = conn.prepareStatement(
                        "DELETE FROM ae_v3_cell_items WHERE cell_uuid = ? AND tpl_id = ?")) {
                    for (long dup : duplicates) {
                        ps.setString(1, cellUuid);
                        ps.setLong(2, dup);
                        ps.executeUpdate();
                    }
                }
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE ae_v3_cell_meta SET `stored` = (SELECT COALESCE(SUM(amount), 0)"
                                + " FROM ae_v3_cell_items WHERE cell_uuid = ?), updated_at = ? WHERE cell_uuid = ?")) {
                    ps.setString(1, cellUuid);
                    ps.setLong(2, now);
                    ps.setString(3, cellUuid);
                    ps.executeUpdate();
                }
                conn.commit();
                return true;
            } catch (SQLException e) {
                conn.rollback();
                report.add("[L5] MERGE ERROR: cell=" + cellUuid + " keep=" + keep + ": " + e.getMessage());
                return false;
            } finally {
                conn.setAutoCommit(autoCommit);
            }
        } catch (SQLException e) {
            report.add("[L5] CONNECTION ERROR: " + e.getMessage());
            return false;
        }
    }
}
