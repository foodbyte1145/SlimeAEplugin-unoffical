package me.ddggdd135.slimeae.api.database.v3;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.Base64;
import java.sql.*;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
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
                    if (itemId == null) {
                        logger.warning("[SlimeAE] 导出元件 " + cellUuid + " 跳过缺失模板 tpl_id=" + tplId
                                + ", amount=" + amount);
                        continue;
                    }
                    StringBuilder item = new StringBuilder();
                    item.append("{\"tpl_id\":")
                            .append(tplId)
                            .append(",\"item_id\":\"")
                            .append(escape(itemId))
                            .append("\",\"amount\":")
                            .append(amount);
                    String itemData = rs.getString("item_data");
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
        String content = Files.readString(file.toPath(), StandardCharsets.UTF_8);

        int arrStart = findItemsArrayStart(content);
        if (arrStart < 0) throw new IllegalArgumentException("Invalid export format: no items array");

        // 只在 cell_meta 段内解析元信息，避免 filter_json 或 items 中的同名字段干扰。
        int metaEnd = content.lastIndexOf('}', arrStart);
        String metaSection = metaEnd > 0 ? content.substring(0, metaEnd + 1) : content;
        String cellUuid = extractJsonString(metaSection, "uuid");
        if (cellUuid == null) throw new IllegalArgumentException("Invalid export format: no cell uuid");

        long size = extractJsonLong(metaSection, "size");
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
                    String filterJson = extractJsonString(metaSection, "filter_json");
                    ps.setString(5, filterJson);
                    ps.setString(6, null);
                    ps.setLong(7, now);
                    ps.setLong(8, now);
                    ps.executeUpdate();
                }

                int arrEnd = findClosingBracket(content, arrStart);
                if (arrStart >= 0 && arrEnd > arrStart) {
                    String arrContent = content.substring(arrStart + 1, arrEnd);
                    List<String> itemJsons = splitJsonArray(arrContent);
                    long totalStored = 0;
                    try (PreparedStatement ps = conn.prepareStatement(ddl.upsertCellItem())) {
                        for (String itemJson : itemJsons) {
                            String itemId = extractJsonString(itemJson, "item_id");
                            String itemData = extractJsonString(itemJson, "item_data");
                            long amount = extractJsonLong(itemJson, "amount");
                            if (itemId == null || amount <= 0) continue;
                            long dataHash = ItemTemplateRegistry.computeItemDataHash(itemId, itemData);
                            long tplId = ensureTemplate(conn, itemId, itemData, dataHash);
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
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            }
        }
        return count;
    }

    private long ensureTemplate(Connection conn, String itemId, String itemData, long dataHash) throws SQLException {
        String selectSql = "SELECT tpl_id FROM ae_v3_item_templates WHERE item_id = ? AND item_data_hash = ?";
        Long existing = queryTemplateId(conn, selectSql, itemId, dataHash);
        if (existing != null) return existing;

        // 新版导出把 MIME Base64 压成单行；双向检查 compact/MIME 形式，复用库中同一模板避免重复膨胀。
        String alternative = compactBase64(itemData);
        if (alternative == null) alternative = mimeBase64(itemData);
        if (alternative != null && !alternative.equals(itemData)) {
            existing = queryTemplateId(
                    conn, selectSql, itemId, ItemTemplateRegistry.computeItemDataHash(itemId, alternative));
            if (existing != null) return existing;
        }

        String insertSql = ddl.insertIgnore()
                + " INTO ae_v3_item_templates (item_id, item_data, item_data_hash, crc32, created_at) VALUES (?, ?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(insertSql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, itemId);
            ps.setString(2, itemData);
            ps.setLong(3, dataHash);
            ps.setInt(4, CRC32Utils.computeTemplate(itemId, itemData));
            ps.setLong(5, System.currentTimeMillis());
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                if (rs.next()) return rs.getLong(1);
            }
        }
        existing = queryTemplateId(conn, selectSql, itemId, dataHash);
        if (existing != null) return existing;
        throw new SQLException("Failed to ensure template for itemId=" + itemId);
    }

    @Nullable private static Long queryTemplateId(Connection conn, String sql, String itemId, long dataHash)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, itemId);
            ps.setLong(2, dataHash);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return rs.getLong(1);
            }
        }
        return null;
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

    /**
     * 单遍解析 JSON 字符串值，完整还原 {@link #escape(String)} 写入的转义序列。
     *
     * <p>旧实现只反转义 {@code \"} 与 {@code \\}，漏掉了 {@code \r} / {@code \n}。
     * 而 Base64 MIME 编码每 76 字符插入 CRLF，导出时会被转义为字面 {@code \r\n}；
     * 导入后未还原就入库，导致 {@code Base64.getMimeDecoder()} 把字面 {@code r}/{@code n}
     * 当有效 Base64 字符解码，引发 "Last unit does not have enough valid bits" 与
     * {@code UTFDataFormatException}。
     */
    private static String extractJsonString(String json, String key) {
        int start = findJsonValueStart(json, key);
        if (start < 0 || start >= json.length() || json.charAt(start) != '"') return null;
        start++;
        StringBuilder sb = new StringBuilder();
        for (int i = start; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '"') return sb.toString();
            if (c != '\\' || i + 1 >= json.length()) {
                sb.append(c);
                continue;
            }
            char next = json.charAt(++i);
            switch (next) {
                case '"' -> sb.append('"');
                case '\\' -> sb.append('\\');
                case '/' -> sb.append('/');
                case 'b' -> sb.append('\b');
                case 'f' -> sb.append('\f');
                case 'n' -> sb.append('\n');
                case 'r' -> sb.append('\r');
                case 't' -> sb.append('\t');
                case 'u' -> {
                    if (i + 4 < json.length()) {
                        try {
                            sb.append((char) Integer.parseInt(json.substring(i + 1, i + 5), 16));
                            i += 4;
                        } catch (NumberFormatException ignored) {
                            sb.append('u');
                        }
                    } else {
                        sb.append('u');
                    }
                }
                default -> sb.append(next);
            }
        }
        return null;
    }

    private static long extractJsonLong(String json, String key) {
        int start = findJsonValueStart(json, key);
        if (start < 0) return 0;
        int end = start;
        while (end < json.length() && (Character.isDigit(json.charAt(end)) || json.charAt(end) == '-')) {
            end++;
        }
        if (end == start) return 0;
        try {
            return Long.parseLong(json.substring(start, end));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** 定位 key 的冒号后第一个非空白字符，兼容紧凑与缩进格式化 JSON。 */
    private static int findJsonValueStart(String json, String key) {
        String keyToken = "\"" + key + "\"";
        int idx = json.indexOf(keyToken);
        if (idx < 0) return -1;
        int pos = idx + keyToken.length();
        while (pos < json.length() && Character.isWhitespace(json.charAt(pos))) pos++;
        if (pos >= json.length() || json.charAt(pos) != ':') return -1;
        pos++;
        while (pos < json.length() && Character.isWhitespace(json.charAt(pos))) pos++;
        return pos;
    }

    /** 定位 "items" 后的 '['，兼容 "items":[ 与 "items": [ 等格式化空白。 */
    private static int findItemsArrayStart(String content) {
        int key = content.indexOf("\"items\"");
        if (key < 0) return -1;
        int colon = content.indexOf(':', key + 7);
        if (colon < 0) return -1;
        for (int i = colon + 1; i < content.length(); i++) {
            char c = content.charAt(i);
            if (Character.isWhitespace(c)) continue;
            return c == '[' ? i : -1;
        }
        return -1;
    }

    /** 从 '[' 出发做括号匹配，跳过字符串内字符，返回对应的 ']' 下标。 */
    private static int findClosingBracket(String json, int openIndex) {
        if (openIndex < 0 || openIndex >= json.length() || json.charAt(openIndex) != '[') return -1;
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = openIndex; i < json.length(); i++) {
            char c = json.charAt(i);
            if (inString) {
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == '"') inString = false;
                continue;
            }
            if (c == '"') inString = true;
            else if (c == '[' || c == '{') depth++;
            else if (c == ']' || c == '}') {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    private static List<String> splitJsonArray(String content) {
        List<String> results = new ArrayList<>();
        int depth = 0;
        int start = -1;
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            if (inString) {
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == '"') inString = false;
                continue;
            }
            if (c == '"') {
                inString = true;
                continue;
            }
            if (c == '{') {
                if (depth == 0) start = i;
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0 && start >= 0) {
                    results.add(content.substring(start, i + 1));
                    start = -1;
                }
            }
        }
        return results;
    }
}
