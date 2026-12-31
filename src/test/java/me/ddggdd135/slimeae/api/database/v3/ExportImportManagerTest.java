package me.ddggdd135.slimeae.api.database.v3;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Base64;
import java.util.UUID;
import me.ddggdd135.slimeae.libs.gugulib.GuguLibSupport;
import me.ddggdd135.slimeae.utils.SerializeUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 导出/导入 JSON 转义回归：Base64 MIME 的 CRLF 必须完整往返，不得破坏模板数据。 */
class ExportImportManagerTest {

    private static final class MemoryDb implements ConnectionManager, AutoCloseable {
        private final String url = "jdbc:sqlite:file:ae_import_test_" + UUID.randomUUID() + "?mode=memory&cache=shared";
        private final Connection anchor;

        MemoryDb() throws SQLException {
            anchor = DriverManager.getConnection(url);
            new SchemaManager(this).initSchema();
        }

        @Override public Connection getWriteConnection() throws SQLException {
            return DriverManager.getConnection(url);
        }

        @Override public Connection getReadConnection() throws SQLException {
            return getWriteConnection();
        }

        @Override public boolean isMysql() { return false; }

        @Override public void shutdown() {}

        @Override public void close() throws SQLException { anchor.close(); }
    }

    /** 模拟 ExportImportManager.escape 的 JSON 字符串转义。 */
    private static String escape(String s) {
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r");
    }

    @Test
    void importedStringsKeepControlCharactersAndTrailingBackslashes(@TempDir Path tempDir) throws Exception {
        GuguLibSupport.loadServerIdentity(tempDir.resolve("server-identity.yml"));
        String uuid = UUID.randomUUID().toString();
        var file = tempDir.resolve(uuid + ".json");
        String raw = "rO0ABXNy\r\n\"quote\" \\ path\t中文\\r\\n\\";
        Files.writeString(file, """
                {"cell_meta":{"uuid":"%s","size":0},
                 "items":[{"item_id":"CUSTOM","item_data":"%s","amount":1}]}
                """.formatted(uuid, escape(raw)));
        try (MemoryDb db = new MemoryDb(); Connection conn = db.getReadConnection(); Statement st = conn.createStatement()) {
            var ddl = new DDLProvider(false);
            var manager = new ExportImportManager(db, new ItemTemplateRegistry(db, ddl), ddl);
            assertEquals(1, manager.importCell(file.toFile()));
            try (var rs = st.executeQuery("SELECT item_data FROM ae_v3_item_templates")) {
                assertTrue(rs.next());
                assertEquals(raw, rs.getString(1));
            }
        }
    }

    @Test
    void blankCustomTemplateRollsBackTheEntireCellImport(@TempDir Path tempDir) throws Exception {
        GuguLibSupport.loadServerIdentity(tempDir.resolve("server-identity.yml"));
        String uuid = UUID.randomUUID().toString();
        var file = tempDir.resolve(uuid + ".json");
        try (MemoryDb db = new MemoryDb(); Connection conn = db.getWriteConnection(); Statement st = conn.createStatement()) {
            st.executeUpdate("INSERT INTO ae_v3_cell_meta(cell_uuid,server_uuid,size,stored,schema_ver,updated_at,created_at)"
                    + " VALUES ('" + uuid + "','original',1024,7,3,1,1)");
            st.executeUpdate("INSERT INTO ae_v3_item_templates(tpl_id,item_id,item_data_hash,crc32,created_at)"
                    + " VALUES (1,'VANILLA_STONE',0,0,1)");
            st.executeUpdate("INSERT INTO ae_v3_cell_items(cell_uuid,tpl_id,amount,crc32,updated_at)"
                    + " VALUES ('" + uuid + "',1,7,0,1)");
            DDLProvider ddl = new DDLProvider(false);
            var manager = new ExportImportManager(db, new ItemTemplateRegistry(db, ddl), ddl);
            for (String value : new String[] {"null", "\"\"", "\"   \""}) {
                Files.writeString(file, """
                        {"format_version":3,"cell_meta":{"uuid":"%s","size":4096,"stored":0,"filter_json":null},
                         "items":[{"item_id":"VANILLA_DIRT","amount":4},
                                  {"item_id":"CUSTOM","item_data":%s,"amount":2}]}
                        """.formatted(uuid, value));
                var error = assertThrows(SQLException.class, () -> manager.importCell(file.toFile()));
                assertTrue(error.getMessage().contains("CUSTOM"));
                try (ResultSet rs = st.executeQuery("SELECT size,stored,amount,"
                        + "(SELECT COUNT(*) FROM ae_v3_item_templates) FROM ae_v3_cell_meta"
                        + " JOIN ae_v3_cell_items USING(cell_uuid)")) {
                    assertTrue(rs.next());
                    assertEquals(1024, rs.getLong(1));
                    assertEquals(7, rs.getLong(2));
                    assertEquals(7, rs.getLong(3));
                    assertEquals(1, rs.getInt(4));
                }
            }
        }
    }

    @Test
    void importRejectsAnEmptyExistingTemplateWithAStaleMatchingHash(@TempDir Path tempDir) throws Exception {
        GuguLibSupport.loadServerIdentity(tempDir.resolve("server-identity.yml"));
        String uuid = UUID.randomUUID().toString();
        var file = tempDir.resolve(uuid + ".json");
        String payload = "AQIDBA==";
        Files.writeString(file, """
                {"format_version":3,"cell_meta":{"uuid":"%s","size":4096},
                 "items":[{"item_id":"CUSTOM","item_data":"%s","amount":2}]}
                """.formatted(uuid, payload));
        try (MemoryDb db = new MemoryDb(); Connection conn = db.getWriteConnection(); Statement st = conn.createStatement()) {
            st.executeUpdate("INSERT INTO ae_v3_item_templates(tpl_id,item_id,item_data,item_data_hash,crc32,created_at)"
                    + " VALUES (8,'CUSTOM',''," + ItemTemplateRegistry.computeItemDataHash("CUSTOM", payload) + ",0,1)");
            DDLProvider ddl = new DDLProvider(false);
            var manager = new ExportImportManager(db, new ItemTemplateRegistry(db, ddl), ddl);
            var error = assertThrows(SQLException.class, () -> manager.importCell(file.toFile()));
            assertTrue(error.getMessage().contains("tpl_id=8"));
            try (ResultSet rs = st.executeQuery("SELECT (SELECT COUNT(*) FROM ae_v3_cell_items),"
                    + "(SELECT COUNT(*) FROM ae_v3_cell_meta),item_data FROM ae_v3_item_templates")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1));
                assertEquals(0, rs.getInt(2));
                assertEquals("", rs.getString(3));
            }
        }
    }

    @Test
    void invalidCustomExportPreservesLastCompleteFile(@TempDir Path tempDir) throws Exception {
        GuguLibSupport.loadServerIdentity(tempDir.resolve("server-identity.yml"));
        String uuid = UUID.randomUUID().toString();
        var file = tempDir.resolve(uuid + ".json");
        Files.writeString(file, "last good export");
        try (MemoryDb db = new MemoryDb(); Connection conn = db.getWriteConnection(); Statement st = conn.createStatement()) {
            st.executeUpdate("INSERT INTO ae_v3_item_templates(tpl_id,item_id,item_data,item_data_hash,crc32,created_at)"
                    + " VALUES (8,'CUSTOM','',0,0,1)");
            st.executeUpdate("INSERT INTO ae_v3_cell_items(cell_uuid,tpl_id,amount,crc32,updated_at)"
                    + " VALUES ('" + uuid + "',8,7,0,1)");
            DDLProvider ddl = new DDLProvider(false);
            var manager = new ExportImportManager(db, new ItemTemplateRegistry(db, ddl), ddl);
            var error = assertThrows(SQLException.class, () -> manager.exportCell(uuid, tempDir.toFile()));
            assertTrue(error.getMessage().contains("tpl_id=8"));
            assertEquals("last good export", Files.readString(file));
        }
    }

    @Test
    void invalidDuplicateOrOverflowingRowsCannotOverwriteImportedAmounts(@TempDir Path tempDir) throws Exception {
        GuguLibSupport.loadServerIdentity(tempDir.resolve("server-identity.yml"));
        String uuid = UUID.randomUUID().toString();
        var file = tempDir.resolve(uuid + ".json");
        try (MemoryDb db = new MemoryDb(); Connection conn = db.getWriteConnection(); Statement st = conn.createStatement()) {
            DDLProvider ddl = new DDLProvider(false);
            var manager = new ExportImportManager(db, new ItemTemplateRegistry(db, ddl), ddl);
            st.executeUpdate("INSERT INTO ae_v3_cell_meta(cell_uuid,server_uuid,size,stored,schema_ver,updated_at,created_at)"
                    + " VALUES ('" + uuid + "','original',1024,0,3,1,1)");
            for (String second : new String[] {
                    "null", "3", "[]",
                    "{\"item_id\":\"VANILLA_DIRT\",\"amount\":1.5}",
                    "{\"item_id\":\"VANILLA_DIRT\",\"amount\":18446744073709551617}",
                    "{\"item_id\":\"VANILLA_DIRT\",\"amount\":\"5\"}",
                    "{\"item_id\":\"CUSTOM\",\"item_data\":\"AQIDBA==\",\"amount\":3}",
                    "{\"item_id\":\"VANILLA_DIRT\",\"amount\":9223372036854775807}"}) {
                Files.writeString(file, """
                        {"format_version":3,"cell_meta":{"uuid":"%s","size":4096},
                         "items":[{"item_id":"CUSTOM","item_data":"AQIDBA==","amount":2},%s]}
                        """.formatted(uuid, second));
                assertThrows(SQLException.class, () -> manager.importCell(file.toFile()));
                try (var rs = st.executeQuery("SELECT (SELECT COUNT(*) FROM ae_v3_cell_items),"
                        + "(SELECT size FROM ae_v3_cell_meta),(SELECT COUNT(*) FROM ae_v3_item_templates)")) {
                    assertTrue(rs.next());
                    assertEquals(0, rs.getInt(1));
                    assertEquals(1024, rs.getInt(2));
                    assertEquals(0, rs.getInt(3));
                }
            }
        }
    }

    @Test
    void importedMimeBase64SurvivesRoundTrip(@TempDir Path tempDir) throws Exception {
        String uuid = "483f5b92-342b-4e89-96c7-b8272061dfd0";
        GuguLibSupport.loadServerIdentity(tempDir.resolve("server-identity.yml"));

        // 构造超过 76 字符的 Java 序列化头部风格 Base64 MIME 数据，包含多处 CRLF
        byte[] payload = new byte[1800];
        for (int i = 0; i < payload.length; i++) payload[i] = (byte) (i * 31 + 7);
        String base64 = Base64.getMimeEncoder().encodeToString(payload);
        assertNotNull(base64);
        assertEquals('\r', base64.charAt(76));
        assertEquals('\n', base64.charAt(77));

        String json = "{\"format_version\":3,\"cell_meta\":{\"uuid\":\"" + uuid
                + "\",\"size\":0,\"stored\":0,\"filter_json\":null},\"items\":[{\"tpl_id\":123,\"item_id\":\"CUSTOM\","
                + "\"amount\":1,\"item_data\":\"" + escape(base64) + "\"}],\"checksum\":\"sha256:0\"}";
        File file = tempDir.resolve(uuid + ".json").toFile();
        Files.writeString(file.toPath(), json, StandardCharsets.UTF_8);

        try (MemoryDb db = new MemoryDb()) {
            DDLProvider ddl = new DDLProvider(false);
            ExportImportManager manager = new ExportImportManager(db, new ItemTemplateRegistry(db, ddl), ddl);
            assertEquals(1, manager.importCell(file));

            String stored;
            try (Connection conn = db.getReadConnection();
                    PreparedStatement ps = conn.prepareStatement(
                            "SELECT it.item_data FROM ae_v3_cell_items ci "
                                    + "JOIN ae_v3_item_templates it ON ci.tpl_id = it.tpl_id "
                                    + "WHERE ci.cell_uuid = ?")) {
                ps.setString(1, uuid);
                try (ResultSet rs = ps.executeQuery()) {
                    assertEquals(true, rs.next());
                    stored = rs.getString("item_data");
                }
            }
            assertEquals(base64, stored);
            assertArrayEquals(payload, Base64.getMimeDecoder().decode(stored));
        }
    }

    @Test
    void formattedExportIsReadableAndRoundTrips(@TempDir Path tempDir) throws Exception {
        String uuid = "aaaaaaaa-1111-2222-3333-444444444444";
        GuguLibSupport.loadServerIdentity(tempDir.resolve("server-identity.yml"));
        byte[] payload = new byte[1800];
        for (int i = 0; i < payload.length; i++) payload[i] = (byte) (i * 29 + 11);
        String mimeBase64 = Base64.getMimeEncoder().encodeToString(payload);
        String plainBase64 = Base64.getEncoder().encodeToString(payload);

        try (MemoryDb db = new MemoryDb()) {
            try (Connection conn = db.getWriteConnection(); Statement st = conn.createStatement()) {
                st.executeUpdate("INSERT INTO ae_v3_item_templates(tpl_id,item_id,item_data,item_data_hash,crc32,created_at)"
                        + " VALUES (1,'SLIMEFUN_TEST_ITEM',NULL,11,0,1)");
                st.executeUpdate("INSERT INTO ae_v3_item_templates(tpl_id,item_id,item_data,item_data_hash,crc32,created_at)"
                        + " VALUES (2,'CUSTOM','" + mimeBase64 + "',22,0,1)");
                st.executeUpdate("INSERT INTO ae_v3_cell_meta(cell_uuid,server_uuid,size,stored,filter_json,schema_ver,updated_at,created_at)"
                        + " VALUES ('" + uuid + "','srv',16384,65,'{\"k\":1}',3,1,1)");
                st.executeUpdate("INSERT INTO ae_v3_cell_items(cell_uuid,tpl_id,amount,crc32,updated_at)"
                        + " VALUES ('" + uuid + "',1,64,0,1),('" + uuid + "',2,1,0,1)");
            }
            DDLProvider ddl = new DDLProvider(false);
            ExportImportManager manager = new ExportImportManager(db, new ItemTemplateRegistry(db, ddl), ddl);
            File exported = manager.exportCell(uuid, tempDir.resolve("exports").toFile());
            String text = Files.readString(exported.toPath(), StandardCharsets.UTF_8);

            String[] lines = text.split("\n");
            assertEquals(true, lines.length > 10, "导出应为多行格式化 JSON");
            assertEquals(true, text.contains("  \"items\": [\n"), "items 数组应换行缩进");
            assertEquals(true, text.contains("    {\"tpl_id\":1,"), "每个物品应独立一行");
            assertEquals(true, text.contains("\"item_data\":\"" + plainBase64 + "\""), "CUSTOM Base64 应为单行");
            assertEquals(false, text.contains("\\r\\n"), "不应再出现字面 \\r\\n 转义");

            try (MemoryDb target = new MemoryDb()) {
                DDLProvider targetDdl = new DDLProvider(false);
                ExportImportManager importer = new ExportImportManager(target, new ItemTemplateRegistry(target, targetDdl), targetDdl);
                assertEquals(2, importer.importCell(exported));
                try (Connection conn = target.getReadConnection();
                        PreparedStatement ps = conn.prepareStatement(
                                "SELECT it.item_data, ci.amount FROM ae_v3_cell_items ci "
                                        + "JOIN ae_v3_item_templates it ON ci.tpl_id = it.tpl_id "
                                        + "WHERE ci.cell_uuid = ? AND it.item_id = 'CUSTOM'")) {
                    ps.setString(1, uuid);
                    try (ResultSet rs = ps.executeQuery()) {
                        assertEquals(true, rs.next());
                        assertEquals(1L, rs.getLong("amount"));
                        assertArrayEquals(payload, Base64.getMimeDecoder().decode(rs.getString("item_data")));
                    }
                }
                try (Connection conn = target.getReadConnection();
                        PreparedStatement ps = conn.prepareStatement("SELECT size, filter_json FROM ae_v3_cell_meta WHERE cell_uuid = ?")) {
                    ps.setString(1, uuid);
                    try (ResultSet rs = ps.executeQuery()) {
                        assertEquals(true, rs.next());
                        assertEquals(16384L, rs.getLong("size"));
                        assertEquals("{\"k\":1}", rs.getString("filter_json"));
                    }
                }
            }
        }
    }

    @Test
    void exportAllIncludesCellsWithoutMeta(@TempDir Path tempDir) throws Exception {
        String uuid = "bbbbbbbb-1111-2222-3333-444444444444";
        GuguLibSupport.loadServerIdentity(tempDir.resolve("server-identity.yml"));
        try (MemoryDb db = new MemoryDb()) {
            try (Connection conn = db.getWriteConnection(); Statement st = conn.createStatement()) {
                st.executeUpdate("INSERT INTO ae_v3_item_templates(tpl_id,item_id,item_data_hash,crc32,created_at)"
                        + " VALUES (9,'SLIMEFUN_TEST_ITEM',99,0,1)");
                // 仅存在明细、缺少 meta，exportAll 仍须导出且不能给出 size=0
                st.executeUpdate("INSERT INTO ae_v3_cell_items(cell_uuid,tpl_id,amount,crc32,updated_at)"
                        + " VALUES ('" + uuid + "',9,1500,0,1)");
            }
            DDLProvider ddl = new DDLProvider(false);
            ExportImportManager manager = new ExportImportManager(db, new ItemTemplateRegistry(db, ddl), ddl);
            File exportDir = tempDir.resolve("exports").toFile();
            assertEquals(1, manager.exportAll(exportDir).size());
            File file = new File(exportDir, uuid + ".json");
            assertEquals(true, file.exists());
            String text = Files.readString(file.toPath(), StandardCharsets.UTF_8);
            assertEquals(true, text.contains("\"size\": 4096"), "meta 缺失时应按档位估算容量");
            assertEquals(true, text.contains("\"stored\": 1500"));
        }
    }

    @Test
    void importReusesExistingMimeTemplate(@TempDir Path tempDir) throws Exception {
        String uuid = "cccccccc-1111-2222-3333-444444444444";
        GuguLibSupport.loadServerIdentity(tempDir.resolve("server-identity.yml"));
        byte[] payload = new byte[500];
        for (int i = 0; i < payload.length; i++) payload[i] = (byte) (i * 13 + 5);
        String mimeBase64 = Base64.getMimeEncoder().encodeToString(payload);
        String plainBase64 = Base64.getEncoder().encodeToString(payload);

        String json = "{\"format_version\":3,\"cell_meta\":{\"uuid\":\"" + uuid
                + "\",\"size\":1024,\"stored\":0,\"filter_json\":null},\"items\":[{\"tpl_id\":99,\"item_id\":\"CUSTOM\","
                + "\"amount\":3,\"item_data\":\"" + plainBase64 + "\"}],\"checksum\":\"sha256:0\"}";
        File file = tempDir.resolve(uuid + ".json").toFile();
        Files.writeString(file.toPath(), json, StandardCharsets.UTF_8);

        try (MemoryDb db = new MemoryDb()) {
            try (Connection conn = db.getWriteConnection(); Statement st = conn.createStatement()) {
                st.executeUpdate("INSERT INTO ae_v3_item_templates(tpl_id,item_id,item_data,item_data_hash,crc32,created_at)"
                        + " VALUES (7,'CUSTOM','" + mimeBase64 + "',"
                        + ItemTemplateRegistry.computeItemDataHash("CUSTOM", mimeBase64) + ",0,1)");
            }
            DDLProvider ddl = new DDLProvider(false);
            ExportImportManager manager = new ExportImportManager(db, new ItemTemplateRegistry(db, ddl), ddl);
            assertEquals(1, manager.importCell(file));
            try (Connection conn = db.getReadConnection(); Statement st = conn.createStatement();
                    ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM ae_v3_item_templates")) {
                assertEquals(1, rs.getInt(1), "单行 Base64 应复用已存在的 MIME 模板");
            }
            try (Connection conn = db.getReadConnection();
                    PreparedStatement ps = conn.prepareStatement("SELECT tpl_id FROM ae_v3_cell_items WHERE cell_uuid = ?")) {
                ps.setString(1, uuid);
                try (ResultSet rs = ps.executeQuery()) {
                    assertEquals(true, rs.next());
                    assertEquals(7L, rs.getLong(1));
                }
            }
        }
    }

    @Test
    void legacyDamagedBase64CanBeRepaired() throws Exception {
        byte[] payload = new byte[1200];
        for (int i = 0; i < payload.length; i++) payload[i] = (byte) (i * 17 + 3);
        String base64 = Base64.getMimeEncoder().encodeToString(payload);
        String damaged = escape(base64); // 历史导入遗留：字面 \r\n 未还原

        Method repair = SerializeUtils.class.getDeclaredMethod("repairLegacyEscapedBase64", String.class);
        repair.setAccessible(true);
        String restored = (String) repair.invoke(null, damaged);
        assertEquals(base64, restored);
        assertArrayEquals(payload, Base64.getMimeDecoder().decode(restored));
    }
}
