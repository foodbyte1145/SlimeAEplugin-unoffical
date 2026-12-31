package me.ddggdd135.slimeae.api.database.v3;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.Base64;
import java.sql.*;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.libs.gugulib.GuguLibSupport;

public class ExportImportManager {
    private static final Logger logger = Logger.getLogger("SlimeAE-ExportImport");
    private final ConnectionManager connMgr;
    private final ItemTemplateRegistry registry;
    private final DDLProvider ddl;

    public ExportImportManager(ConnectionManager connMgr, ItemTemplateRegistry registry, DDLProvider ddl) {
        this.connMgr = connMgr;
        this.registry = registry;
        this.ddl = ddl;
    }

    public List<File> exportAll(File exportDir) throws Exception {
        // 元信息与物品明细取并集：meta 缺失时仍要导出 cell_items 中的真实数据，避免整元件漏导。
        Set<String> cellUuids = new LinkedHashSet<>();
        try (Connection conn = connMgr.getReadConnection();
                Statement stmt = conn.createStatement();
                ResultSet rs = stmt.executeQuery("SELECT cell_uuid FROM ae_v3_cell_meta")) {
            while (rs.next()) cellUuids.add(rs.getString("cell_uuid"));
        }
        try (Connection conn = connMgr.getReadConnection();
                Statement stmt = conn.createStatement();
                ResultSet rs = stmt.executeQuery("SELECT DISTINCT cell_uuid FROM ae_v3_cell_items")) {
            while (rs.next()) cellUuids.add(rs.getString("cell_uuid"));
        }
        List<File> files = new ArrayList<>();
        for (String uuid : cellUuids) {
            files.add(exportCell(uuid, exportDir));
        }
        return files;
    }

    public int importAll(File exportDir) throws Exception {
        int total = 0;
        File[] files = exportDir.listFiles((dir, name) -> name.endsWith(".json"));
        if (files == null || files.length == 0) return 0;
        for (File file : files) {
            total += importCell(file);
        }
        return total;
    }

    /** 导出为格式化多行 JSON：每个物品独立一行，CUSTOM 的 Base64 为单行，便于阅读、diff 与检索。 */
    public File exportCell(String cellUuid, File exportDir) throws Exception {
        exportDir.mkdirs();
        File file = new File(exportDir, cellUuid + ".json");
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("  \"format_version\": 3,\n");
        sb.append("  \"exported_at\": ").append(System.currentTimeMillis()).append(",\n");
        sb.append("  \"source_server\": \"")
                .append(escape(GuguLibSupport.getServerUUID().toString()))
                .append("\",\n");
        sb.append("  \"cell_meta\": ").append(exportCellMeta(cellUuid)).append(",\n");

        List<String> items = exportCellItems(cellUuid);
        sb.append("  \"items\": [\n");
        for (int i = 0; i < items.size(); i++) {
            sb.append("    ").append(items.get(i));
            if (i + 1 < items.size()) sb.append(',');
            sb.append('\n');
        }
        sb.append("  ],\n");
        String checksum = sha256(sb.toString());
        sb.append("  \"checksum\": \"sha256:").append(checksum).append("\"\n}");

        // 原子写入，避免异常中断留下半截 JSON
        File tmp = new File(exportDir, cellUuid + ".json.tmp");
        try {
            Files.writeString(tmp.toPath(), sb.toString() + "\n", StandardCharsets.UTF_8);
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp.toPath());
        }
        return file;
    }

    private String exportCellMeta(String cellUuid) throws SQLException {
        try (Connection conn = connMgr.getReadConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "SELECT cell_uuid, `size`, `stored`, filter_json FROM ae_v3_cell_meta WHERE cell_uuid = ?")) {
            ps.setString(1, cellUuid);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return formatCellMeta(rs.getString("cell_uuid"), rs.getLong("size"), rs.getLong("stored"),
                            rs.getString("filter_json"));
                }
            }
        }
        // meta 缺失时按实际明细估算容量，避免导入后 size=0 导致元件无法使用。
        long stored = sumCellItems(cellUuid);
        long size = minimumCapacityFor(stored);
        logger.warning("[SlimeAE] 导出元件 " + cellUuid + " 缺少 ae_v3_cell_meta 记录，估算 size=" + size
                + ", stored=" + stored);
        return formatCellMeta(cellUuid, size, stored, null);
    }

    private static String formatCellMeta(String uuid, long size, long stored, String filterJson) {
        return "{\n"
                + "    \"uuid\": \"" + escape(uuid) + "\",\n"
                + "    \"size\": " + size + ",\n"
                + "    \"stored\": " + stored + ",\n"
                + "    \"filter_json\": "
                + (filterJson != null ? "\"" + escape(filterJson) + "\"" : "null")
                + "\n  }";
    }

    private long sumCellItems(String cellUuid) throws SQLException {
        try (Connection conn = connMgr.getReadConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "SELECT COALESCE(SUM(amount), 0) FROM ae_v3_cell_items WHERE cell_uuid = ?")) {
            ps.setString(1, cellUuid);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        }
    }

    /** 与 1K/4K/16K/64K... 容量档位对齐，取不小于 stored 的最小档位。 */
    private static long minimumCapacityFor(long stored) {
        long size = 1024;
        while (size < stored && size < Long.MAX_VALUE / 4) size *= 4;
        return size;
    }

    private List<String> exportCellItems(String cellUuid) throws SQLException {
        List<String> items = new ArrayList<>();
        try (Connection conn = connMgr.getReadConnection();
                PreparedStatement ps = conn.prepareStatement("SELECT ci.tpl_id, ci.amount, it.item_id, it.item_data "
                        + "FROM ae_v3_cell_items ci "
                        + "LEFT JOIN ae_v3_item_templates it ON ci.tpl_id = it.tpl_id "
                        + "WHERE ci.cell_uuid = ? ORDER BY ci.tpl_id")) {
            ps.setString(1, cellUuid);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    long tplId = rs.getLong("tpl_id");
                    long amount = rs.getLong("amount");
                    String itemId = rs.getString("item_id");
                    String itemData = rs.getString("item_data");
                    if (itemId == null || itemId.isBlank()
                            || ("CUSTOM".equals(itemId) && (itemData == null || itemData.isBlank()))) {
                        // 导出中断前尚未替换旧文件，避免把残缺快照当作完整备份。
                        throw new SQLException("元件 " + cellUuid + " 缺少有效模板，无法完整导出 tpl_id=" + tplId);
                    }
                    StringBuilder item = new StringBuilder();
                    item.append("{\"tpl_id\":")
                            .append(tplId)
                            .append(",\"item_id\":\"")
                            .append(escape(itemId))
                            .append("\",\"amount\":")
                            .append(amount);
                    if (itemData != null && !itemData.isBlank()) {
                        // 去掉 Base64 MIME 的 CRLF，导出为连续单行；兼容旧含换行模板的哈希复用。
                        String compact = compactBase64(itemData);
                        String exported = compact != null ? compact : itemData;
                        item.append(",\"item_data\":\"").append(escape(exported)).append("\"");
                    }
                    item.append("}");
                    items.add(item.toString());
                }
            }
        }
        return items;
    }

    public int importCell(File file) throws Exception {
        JsonObject root;
        try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            root = JsonParser.parseReader(reader).getAsJsonObject();
        }
        if (!root.has("cell_meta") || !root.get("cell_meta").isJsonObject()
                || !root.has("items") || !root.get("items").isJsonArray()) {
            throw new IllegalArgumentException("Invalid export format: missing cell_meta or items");
        }
        JsonObject meta = root.getAsJsonObject("cell_meta");
        String cellUuid = readString(meta, "uuid");
        if (cellUuid == null || !UUID.fromString(cellUuid).toString().equalsIgnoreCase(cellUuid)) {
            throw new IllegalArgumentException("Invalid export format: invalid cell uuid");
        }
        long size = meta.has("size") ? readLong(meta, "size") : 0;
        if (size < 0) throw new IllegalArgumentException("Invalid export format: negative cell size");
        var items = root.getAsJsonArray("items");
        String serverUuid = GuguLibSupport.getServerUUID().toString();
        long now = System.currentTimeMillis();

        int count = 0;
        try (Connection conn = connMgr.getWriteConnection()) {
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement ps = conn.prepareStatement(ddl.upsertCellMeta())) {
                    ps.setString(1, cellUuid);
                    ps.setString(2, serverUuid);
                    ps.setLong(3, size);
                    ps.setLong(4, 0);
                    String filterJson = readString(meta, "filter_json");
                    if (connMgr.isMysql() && filterJson != null && ItemTemplateRegistry.exceedsMysqlText(filterJson)) {
                        throw new SQLException("元件过滤器超过 MySQL TEXT 字段容量，拒绝导入截断数据");
                    }
                    ps.setString(5, filterJson);
                    ps.setString(6, null);
                    ps.setLong(7, now);
                    ps.setLong(8, now);
                    ps.executeUpdate();
                }

                if (items.size() > 0) {
                    Set<Long> imported = new HashSet<>();
                    long totalStored = 0;
                    try (PreparedStatement ps = conn.prepareStatement(ddl.upsertCellItem())) {
                        for (var entry : items) {
                            if (!entry.isJsonObject()) throw new SQLException("元件 " + cellUuid + " 包含无效物品行");
                            JsonObject item = entry.getAsJsonObject();
                            String itemId = readString(item, "item_id");
                            String itemData = readString(item, "item_data");
                            long amount = readLong(item, "amount");
                            if (itemId == null || itemId.isBlank() || amount <= 0 || amount > Long.MAX_VALUE - totalStored) {
                                throw new SQLException("元件 " + cellUuid + " 包含无效物品记录或库存数量溢出");
                            }
                            long dataHash = ItemTemplateRegistry.computeItemDataHash(itemId, itemData);
                            long tplId = ensureTemplate(conn, itemId, itemData, dataHash);
                            if (!imported.add(tplId)) {
                                throw new SQLException("元件 " + cellUuid + " 导入时出现重复模板，tpl_id=" + tplId);
                            }
                            ps.setString(1, cellUuid);
                            ps.setLong(2, tplId);
                            ps.setLong(3, amount);
                            ps.setInt(4, CRC32Utils.computeCellItem(cellUuid, tplId, amount));
                            ps.setLong(5, now);
                            ps.addBatch();
                            totalStored += amount;
                            count++;
                        }
                        ps.executeBatch();
                    }
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE ae_v3_cell_meta SET `stored` = ?, updated_at = ? WHERE cell_uuid = ?")) {
                        ps.setLong(1, totalStored);
                        ps.setLong(2, now);
                        ps.setString(3, cellUuid);
                        ps.executeUpdate();
                    }
                }
                conn.commit();
            } catch (SQLException | RuntimeException e) {
                conn.rollback();
                throw e;
            }
        }
        return count;
    }

    private long ensureTemplate(Connection conn, String itemId, String itemData, long dataHash) throws SQLException {
        if ("CUSTOM".equals(itemId) && (itemData == null || itemData.isBlank())) {
            // 必须走 importCell 的事务回滚，不可跳过坏行后提交其余库存。
            throw new SQLException("拒绝导入空 CUSTOM 模板");
        }
        Long existing = queryTemplateId(conn, itemId, itemData, dataHash);
        if (existing != null) return existing;

        // 新版导出把 MIME Base64 压成单行；双向检查 compact/MIME 形式，复用库中同一模板避免重复膨胀。
        String alternative = compactBase64(itemData);
        if (alternative == null) alternative = mimeBase64(itemData);
        if (alternative != null && !alternative.isBlank() && !alternative.equals(itemData)) {
            existing = queryTemplateId(
                    conn, itemId, alternative, ItemTemplateRegistry.computeItemDataHash(itemId, alternative));
            if (existing != null) return existing;
        }

        if (connMgr.isMysql() && itemData != null && ItemTemplateRegistry.exceedsMysqlText(itemData)) {
            throw new SQLException("单条物品数据超过 MySQL TEXT 字段容量，拒绝导入截断模板");
        }
        String insertSql = ddl.insertIgnore()
                + " INTO ae_v3_item_templates (item_id, item_data, item_data_hash, crc32, created_at) VALUES (?, ?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(insertSql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, itemId);
            ps.setString(2, itemData);
            ps.setLong(3, dataHash);
            ps.setInt(4, CRC32Utils.computeTemplate(itemId, itemData));
            ps.setLong(5, System.currentTimeMillis());
            // SQLite 忽略冲突时，生成键可能仍是本连接上一次插入的 ID。
            if (ps.executeUpdate() > 0) {
                try (ResultSet rs = ps.getGeneratedKeys()) {
                    if (rs.next()) return rs.getLong(1);
                }
            }
        }
        existing = queryTemplateId(conn, itemId, itemData, dataHash);
        if (existing != null) return existing;
        throw new SQLException("Failed to ensure template for itemId=" + itemId);
    }

    @Nullable private static Long queryTemplateId(Connection conn, String itemId, String itemData, long dataHash)
            throws SQLException {
        String sql = "SELECT tpl_id, item_data FROM ae_v3_item_templates WHERE item_id = ? AND item_data_hash = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, itemId);
            ps.setLong(2, dataHash);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                long tplId = rs.getLong(1);
                // 空模板或被修改的旧记录可能仍带着原始物品的哈希，不能据此绑定新库存。
                // MIME 换行、字面 \r\n 与 compact 单行归一化后等价的模板允许复用。
                String dbItemData = rs.getString(2);
                if ("CUSTOM".equals(itemId) && !java.util.Objects.equals(
                        ItemTemplateRegistry.normalizeItemData(itemData),
                        ItemTemplateRegistry.normalizeItemData(dbItemData))) {
                    throw new SQLException("CUSTOM 模板数据与导入内容不一致，tpl_id=" + tplId);
                }
                return tplId;
            }
        }
    }

    /** 去掉 MIME Base64 中的 CRLF；含字面反斜杠的历史坏数据不在此处理，交由 SerializeUtils 修复。 */
    @Nullable private static String compactBase64(@Nullable String data) {
        if (data == null || (data.indexOf('\r') < 0 && data.indexOf('\n') < 0) || data.indexOf('\\') >= 0) {
            return null;
        }
        return data.replace("\r", "").replace("\n", "").trim();
    }

    /** 将单行 Base64 还原为 Base64.getMimeEncoder() 的规范形式，用于命中历史模板。 */
    @Nullable private static String mimeBase64(@Nullable String data) {
        if (data == null || data.indexOf('\\') >= 0) return null;
        try {
            return Base64.getMimeEncoder().encodeToString(Base64.getMimeDecoder().decode(data));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static String escape(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r");
    }

    private static String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(String.format("%02x", b & 0xff));
            }
            return sb.toString();
        } catch (Exception e) {
            return "error";
        }
    }

    /** 用 JSON 解析器还原 MIME Base64 中的换行，拒绝把非文本字段强制转成字符串。 */
    @Nullable private static String readString(JsonObject object, String key) throws SQLException {
        var field = object.get(key);
        if (field == null || field.isJsonNull()) return null;
        if (!field.isJsonPrimitive() || !field.getAsJsonPrimitive().isString()) {
            throw new SQLException("元件导入字段应为字符串 " + key);
        }
        return field.getAsString();
    }

    private static long readLong(JsonObject object, String key) throws SQLException {
        var field = object.get(key);
        if (field == null || !field.isJsonPrimitive() || !field.getAsJsonPrimitive().isNumber()) {
            throw new SQLException("元件导入字段应为整数 " + key);
        }
        try {
            // JsonElement.getAsLong 会截断小数，也可能将超出范围的值截成普通库存数量。
            return Long.parseLong(field.getAsString());
        } catch (NumberFormatException e) {
            throw new SQLException("元件导入字段超出整数范围或格式无效 " + key, e);
        }
    }
}
