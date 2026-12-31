package me.ddggdd135.slimeae.api.database.v3;

import com.google.gson.JsonArray;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;
import me.ddggdd135.slimeae.core.items.MenuItems;
import me.ddggdd135.slimeae.libs.gugulib.GuguLibSupport;
import me.ddggdd135.slimeae.utils.SerializeUtils;
import org.bukkit.inventory.ItemStack;

public class MigrationV2ToV3 {
    private static final Logger logger = Logger.getLogger("SlimeAE-Migration");
    private final ConnectionManager connMgr;
    private final ItemTemplateRegistry registry;
    private final DDLProvider ddl;

    public MigrationV2ToV3(ConnectionManager connMgr, ItemTemplateRegistry registry, DDLProvider ddl) {
        this.connMgr = connMgr;
        this.registry = registry;
        this.ddl = ddl;
    }

    public boolean needsMigration() {
        boolean hasSchemaVersion3 = false;
        try (Connection conn = connMgr.getReadConnection();
                var stmt = conn.createStatement();
                var rs = stmt.executeQuery(
                        "SELECT config_value FROM ae_v3_schema_info WHERE config_key = 'schema_version'")) {
            if (rs.next()) {
                hasSchemaVersion3 = "3".equals(rs.getString("config_value"));
            }
        } catch (SQLException ignored) {
        }

        if (hasSchemaVersion3) {
            boolean v3HasData = false;
            try (Connection conn = connMgr.getReadConnection();
                    var stmt = conn.createStatement();
                    var rs = stmt.executeQuery("SELECT COUNT(*) FROM ae_v3_cell_items")) {
                if (rs.next()) {
                    v3HasData = rs.getInt(1) > 0;
                }
            } catch (SQLException ignored) {
            }
            if (v3HasData) {
                return false;
            }
            boolean v2HasData = false;
            try (Connection conn = connMgr.getReadConnection();
                    var rs = conn.getMetaData().getTables(null, null, "ae_storagecell_data", null)) {
                if (rs.next()) {
                    try (Connection conn2 = connMgr.getReadConnection();
                            var stmt2 = conn2.createStatement();
                            var rs2 = stmt2.executeQuery("SELECT COUNT(*) FROM ae_storagecell_data")) {
                        if (rs2.next()) {
                            v2HasData = rs2.getInt(1) > 0;
                        }
                    }
                }
            } catch (SQLException ignored) {
            }
            return v2HasData;
        }

        boolean hasV2Table = false;
        try (Connection conn = connMgr.getReadConnection();
                var rs = conn.getMetaData().getTables(null, null, "ae_storagecell_data", null)) {
            hasV2Table = rs.next();
        } catch (SQLException ignored) {
        }

        if (hasV2Table) {
            boolean hasV2Data = false;
            try (Connection conn = connMgr.getReadConnection();
                    var stmt = conn.createStatement();
                    var rs = stmt.executeQuery("SELECT COUNT(*) FROM ae_storagecell_data")) {
                if (rs.next()) {
                    hasV2Data = rs.getInt(1) > 0;
                }
            } catch (SQLException ignored) {
            }
            return hasV2Data;
        }

        return false;
    }

    public void migrate() {
        logger.info("Starting v2 -> v3 migration...");
        try {
            boolean hasFilters = backupV2Tables();
            migrateStorageData(hasFilters ? readFilterData() : Map.of());
            migrateReskinData();
            renameV2Tables();
            logger.info("Migration v2 -> v3 completed successfully");
        } catch (Exception e) {
            logger.log(Level.SEVERE, "Migration failed: " + e.getMessage(), e);
            // 调用方只有在迁移成功后才能标记 schema_version 并通知管理员。
            throw new IllegalStateException("Migration failed: " + e.getMessage(), e);
        }
    }

    /** 返回旧库是否包含过滤表，复用备份时的探测结果。 */
    private boolean backupV2Tables() throws SQLException {
        logger.info("Creating backup of v2 tables...");
        try (Connection conn = connMgr.getWriteConnection();
                var stmt = conn.createStatement()) {
            if (tableExists("ae_storagecell_data")) {
                stmt.execute("DROP TABLE IF EXISTS ae_storagecell_data_v2_backup");
                stmt.execute("CREATE TABLE ae_storagecell_data_v2_backup AS SELECT * FROM ae_storagecell_data");
                logger.info("Backed up ae_storagecell_data -> ae_storagecell_data_v2_backup");
            }
            boolean hasFilters = tableExists("ae_storagecell_filter_data");
            if (hasFilters) {
                stmt.execute("DROP TABLE IF EXISTS ae_storagecell_filter_data_v2_backup");
                stmt.execute(
                        "CREATE TABLE ae_storagecell_filter_data_v2_backup AS SELECT * FROM ae_storagecell_filter_data");
                logger.info("Backed up ae_storagecell_filter_data -> ae_storagecell_filter_data_v2_backup");
            }
            if (tableExists("ae_reskin_data")) {
                stmt.execute("DROP TABLE IF EXISTS ae_reskin_data_v2_backup");
                stmt.execute("CREATE TABLE ae_reskin_data_v2_backup AS SELECT * FROM ae_reskin_data");
                logger.info("Backed up ae_reskin_data -> ae_reskin_data_v2_backup");
            }
            return hasFilters;
        }
    }

    private boolean tableExists(String tableName) throws SQLException {
        try (Connection conn = connMgr.getReadConnection();
                var rs = conn.getMetaData().getTables(null, null, tableName, null)) {
            return rs.next();
        }
    }

    private void renameV2Tables() throws SQLException {
        logger.info("Renaming original v2 tables...");
        try (Connection conn = connMgr.getWriteConnection();
                var stmt = conn.createStatement()) {
            if (tableExists("ae_storagecell_data")) {
                stmt.execute("DROP TABLE ae_storagecell_data");
                logger.info("Dropped original ae_storagecell_data (backup preserved as ae_storagecell_data_v2_backup)");
            }
            if (tableExists("ae_storagecell_filter_data")) {
                stmt.execute("DROP TABLE ae_storagecell_filter_data");
                logger.info(
                        "Dropped original ae_storagecell_filter_data (backup preserved as ae_storagecell_filter_data_v2_backup)");
            }
            if (tableExists("ae_reskin_data")) {
                stmt.execute("DROP TABLE ae_reskin_data");
                logger.info("Dropped original ae_reskin_data (backup preserved as ae_reskin_data_v2_backup)");
            }
        }
    }

    private void migrateStorageData(Map<String, FilterInfo> filters) throws SQLException {
        String selectSql = "SELECT uuid, item_hash, item_base64, amount FROM ae_storagecell_data";
        String serverUuid = GuguLibSupport.getServerUUID().toString();
        long now = System.currentTimeMillis();

        java.util.List<RawRow> rawRows = new java.util.ArrayList<>();
        try (Connection readConn = connMgr.getReadConnection();
                var stmt = readConn.createStatement();
                ResultSet rs = stmt.executeQuery(selectSql)) {
            while (rs.next()) {
                String uuid = rs.getString("uuid");
                String base64 = rs.getString("item_base64");
                long amount = rs.getLong("amount");
                if (amount <= 0) continue;
                rawRows.add(new RawRow(uuid, base64, amount));
            }
        }

        Map<String, Map<Long, Long>> cellMap = new LinkedHashMap<>();
        // 先解析全部正数库存。出错时保留原表，避免部分元件写入后 needsMigration 跳过重试。
        for (RawRow raw : rawRows) {
            try {
                Object obj = SerializeUtils.string2Object(raw.base64, cause -> {
                    throw new IllegalStateException("Cannot decode v2 item", cause);
                });
                if (obj == null && raw.base64.startsWith("SLIMEFUN_")
                        && raw.base64.equals("SLIMEFUN_" + MenuItems.EMPTY.getItemId())) continue;
                if (!(obj instanceof ItemStack item)) throw new IllegalStateException("Unresolved v2 item");
                if (item.getType().isAir()) continue;
                long tplId = registry.getOrRegister(item);
                // 单件归一化后，旧库中堆叠数不同的行可能指向同一个模板。直接 upsert 会丢失前一行。
                cellMap.computeIfAbsent(raw.uuid, k -> new LinkedHashMap<>())
                        .merge(tplId, raw.amount, Math::addExact);
            } catch (RuntimeException | LinkageError e) {
                logMigrationError(raw.uuid, raw.base64, e.getMessage());
                throw new IllegalStateException("Cannot migrate item in cell " + raw.uuid, e);
            }
        }

        try (Connection writeConn = connMgr.getWriteConnection()) {
            writeConn.setAutoCommit(false);
            try {
                for (var entry : cellMap.entrySet()) {
                    String cellUuid = entry.getKey();
                    long totalStored = 0;

                    try (PreparedStatement ps = writeConn.prepareStatement(ddl.upsertCellItem())) {
                        for (var row : entry.getValue().entrySet()) {
                            long tplId = row.getKey();
                            long amount = row.getValue();
                            ps.setString(1, cellUuid);
                            ps.setLong(2, tplId);
                            ps.setLong(3, amount);
                            ps.setInt(4, CRC32Utils.computeCellItem(cellUuid, tplId, amount));
                            ps.setLong(5, now);
                            ps.addBatch();
                            totalStored = Math.addExact(totalStored, amount);
                        }
                        ps.executeBatch();
                    }

                    try (PreparedStatement ps = writeConn.prepareStatement(ddl.upsertCellMeta())) {
                        ps.setString(1, cellUuid);
                        ps.setString(2, serverUuid);
                        ps.setLong(3, 0);
                        ps.setLong(4, totalStored);
                        ps.setString(5, null);
                        ps.setString(6, null);
                        ps.setLong(7, now);
                        ps.setLong(8, now);
                        ps.executeUpdate();
                    }
                }
                // 库存和过滤条件一同提交，过滤器损坏时保留旧库并允许重试。
                migrateFilterData(writeConn, filters);
                writeConn.commit();
            } catch (SQLException | RuntimeException e) {
                writeConn.rollback();
                throw e;
            }
        }

        logger.info("Migrated " + cellMap.size() + " storage cells");
    }

    private Map<String, FilterInfo> readFilterData() throws SQLException {
        String selectSql = "SELECT uuid, field_name, data FROM ae_storagecell_filter_data";

        Map<String, FilterInfo> filterMap = new LinkedHashMap<>();

        try (Connection readConn = connMgr.getReadConnection();
                var stmt = readConn.createStatement();
                ResultSet rs = stmt.executeQuery(selectSql)) {
            while (rs.next()) {
                String uuid = rs.getString("uuid");
                String fieldName = rs.getString("field_name");
                String fieldData = rs.getString("data");

                FilterInfo fi = filterMap.computeIfAbsent(uuid, k -> new FilterInfo());
                if ("filter".equals(fieldName)) {
                    if (fieldData == null || fieldData.isBlank()) {
                        throw new SQLException("Cannot migrate empty filter for cell " + uuid);
                    }
                    fi.filters.add(fieldData);
                } else if ("reversed".equals(fieldName)) {
                    fi.reversed = "true".equals(fieldData);
                } else if ("fuzzy".equals(fieldName)) {
                    fi.fuzzy = "true".equals(fieldData);
                }
            }
        }

        return filterMap;
    }

    private void migrateFilterData(Connection writeConn, Map<String, FilterInfo> filterMap) throws SQLException {
        long now = System.currentTimeMillis();
        for (var entry : filterMap.entrySet()) {
            String cellUuid = entry.getKey();
            FilterInfo fi = entry.getValue();
            String filterJson = V3FilterController.encodeFilterJson(fi.filters, fi.reversed, fi.fuzzy, connMgr.isMysql());

            try (PreparedStatement ps = writeConn.prepareStatement(
                    "UPDATE ae_v3_cell_meta SET filter_json = ?, updated_at = ? WHERE cell_uuid = ?")) {
                ps.setString(1, filterJson);
                ps.setLong(2, now);
                ps.setString(3, cellUuid);
                int updated = ps.executeUpdate();
                if (updated == 0) {
                    try (PreparedStatement ins = writeConn.prepareStatement(ddl.upsertCellMeta())) {
                        ins.setString(1, cellUuid);
                        ins.setString(2, GuguLibSupport.getServerUUID().toString());
                        ins.setLong(3, 0);
                        ins.setLong(4, 0);
                        ins.setString(5, filterJson);
                        ins.setString(6, null);
                        ins.setLong(7, now);
                        ins.setLong(8, now);
                        ins.executeUpdate();
                    }
                }
            }
        }

        logger.info("Migrated " + filterMap.size() + " filter entries");
    }

    private void migrateReskinData() throws SQLException {
        try (Connection readConn = connMgr.getReadConnection();
                var rs = readConn.getMetaData().getTables(null, null, "ae_reskin_data", null)) {
            if (!rs.next()) return;
        }

        String selectSql = "SELECT world, x, y, z, reskin_type, reskin_value FROM ae_reskin_data";

        record ReskinRow(String world, int x, int y, int z, String type, String value) {}

        java.util.List<ReskinRow> reskinRows = new java.util.ArrayList<>();
        try (Connection readConn = connMgr.getReadConnection();
                var stmt = readConn.createStatement();
                ResultSet rs = stmt.executeQuery(selectSql)) {
            while (rs.next()) {
                reskinRows.add(new ReskinRow(
                        rs.getString("world"),
                        rs.getInt("x"),
                        rs.getInt("y"),
                        rs.getInt("z"),
                        rs.getString("reskin_type"),
                        rs.getString("reskin_value")));
            }
        }

        int count = 0;
        try (Connection writeConn = connMgr.getWriteConnection()) {
            try (PreparedStatement ps = writeConn.prepareStatement(ddl.upsertReskin())) {
                for (ReskinRow row : reskinRows) {
                    ps.setString(1, row.world);
                    ps.setInt(2, row.x);
                    ps.setInt(3, row.y);
                    ps.setInt(4, row.z);
                    ps.setString(5, row.type);
                    ps.setString(6, row.value);
                    ps.setInt(7, CRC32Utils.computeReskin(row.world, row.x, row.y, row.z, row.type, row.value));
                    ps.setLong(8, System.currentTimeMillis());
                    ps.addBatch();
                    count++;
                }
                ps.executeBatch();
            }
        }
        logger.info("Migrated " + count + " reskin entries");
    }

    private void logMigrationError(String cellUuid, String itemBase64, String errorMsg) {
        try (Connection conn = connMgr.getWriteConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO ae_v3_migration_errors (cell_uuid, item_base64, error_msg, created_at) VALUES (?, ?, ?, ?)")) {
            ps.setString(1, cellUuid);
            ps.setString(2, itemBase64);
            ps.setString(3, errorMsg);
            ps.setLong(4, System.currentTimeMillis());
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.warning("Failed to log migration error: " + e.getMessage());
        }
    }

    private record RawRow(String uuid, String base64, long amount) {}

    private static class FilterInfo {
        final JsonArray filters = new JsonArray();
        boolean reversed = false;
        boolean fuzzy = false;
    }
}
