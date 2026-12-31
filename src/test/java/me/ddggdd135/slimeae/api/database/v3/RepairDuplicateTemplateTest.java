package me.ddggdd135.slimeae.api.database.v3;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.libs.gugulib.GuguLibSupport;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 第 5 级重复模板合并与 CUSTOM 序列化归一化回归测试。 */
class RepairDuplicateTemplateTest implements ConnectionManager {
    private final String url = "jdbc:sqlite:file:repair_dup_" + UUID.randomUUID() + "?mode=memory&cache=shared";
    private final DDLProvider ddl = new DDLProvider(false);
    private final UUID cell = UUID.randomUUID();
    private final UUID otherCell = UUID.randomUUID();
    private final ItemKey sameItem = ItemKey.fromSingle(new ItemStack(Material.STONE, 1) {
        @Override public int hashCode() { return 7; }
    });
    private final ItemKey otherItem = ItemKey.fromSingle(new ItemStack(Material.DIRT, 1) {
        @Override public int hashCode() { return 8; }
    });
    private Connection anchor;

    @BeforeEach void setup(@TempDir Path dir) throws Exception {
        GuguLibSupport.loadServerIdentity(dir.resolve("id"));
        anchor = getWriteConnection();
        new SchemaManager(this).initSchema();
        try (Statement st = anchor.createStatement()) {
            st.executeUpdate("INSERT INTO ae_v3_item_templates(tpl_id,item_id,item_data,item_data_hash,crc32,created_at)"
                    + " VALUES (46651,'CUSTOM','A',111,0,1),(46652,'CUSTOM','B',222,0,1),(46653,'CUSTOM','C',333,0,1)");
            st.executeUpdate("INSERT INTO ae_v3_cell_meta(cell_uuid,server_uuid,stored,size,created_at,updated_at)"
                    + " VALUES ('" + cell + "','test-server',10,100,1,1),('" + otherCell + "','test-server',4,100,1,1)");
            st.executeUpdate("INSERT INTO ae_v3_cell_items(cell_uuid,tpl_id,amount,crc32,updated_at)"
                    + " VALUES ('" + cell + "',46651,3,0,1),('" + cell + "',46652,5,0,1),('" + cell + "',46653,2,0,1)"
                    + ",('" + otherCell + "',46651,1,0,1),('" + otherCell + "',46652,3,0,1)");
        }
    }

    @AfterEach void close() throws SQLException {
        anchor.close();
    }

    @Override public Connection getWriteConnection() throws SQLException { return DriverManager.getConnection(url); }
    @Override public Connection getReadConnection() throws SQLException { return DriverManager.getConnection(url); }
    @Override public boolean isMysql() { return false; }
    @Override public void shutdown() {}

    private RepairTask task(int level, boolean dryRun, String cellFilter) {
        return new RepairTask(this, ddl, level, dryRun, cellFilter,
                tpl -> tpl.tplId() == 46653 ? otherItem : sameItem);
    }

    private long amount(String cellUuid, long tplId) throws SQLException {
        try (Statement st = anchor.createStatement();
                ResultSet rs = st.executeQuery("SELECT amount FROM ae_v3_cell_items WHERE cell_uuid='" + cellUuid
                        + "' AND tpl_id=" + tplId)) {
            return rs.next() ? rs.getLong(1) : -1;
        }
    }

    private long stored(String cellUuid) throws SQLException {
        try (Statement st = anchor.createStatement();
                ResultSet rs = st.executeQuery(
                        "SELECT stored FROM ae_v3_cell_meta WHERE cell_uuid='" + cellUuid + "'")) {
            assertTrue(rs.next());
            return rs.getLong(1);
        }
    }

    @Test void dryRunReportsDuplicateGroupsWithoutModifyingRows() throws Exception {
        var dryRun = task(5, true, cell.toString());
        var report = dryRun.run();
        assertTrue(report.stream().anyMatch(line -> line.contains("[L5] Duplicate item")
                && line.contains("keep=46651") && line.contains("merge=[46652]") && line.contains("amount=8")));
        assertEquals(3, amount(cell.toString(), 46651));
        assertEquals(5, amount(cell.toString(), 46652));
        assertEquals(10, stored(cell.toString()));
        assertTrue(dryRun.getTouchedCells().contains(cell));
    }

    @Test void mergePreservesTotalAmountAndTemplateRows() throws Exception {
        var repair = task(5, false, cell.toString());
        var report = repair.run();
        assertTrue(report.stream().anyMatch(line -> line.contains("merged=1")));
        assertEquals(8, amount(cell.toString(), 46651));
        assertEquals(-1, amount(cell.toString(), 46652), "重复库存行应被合并删除");
        assertEquals(2, amount(cell.toString(), 46653));
        assertEquals(10, stored(cell.toString()), "合并前后总量必须守恒");
        assertTrue(repair.getTouchedCells().contains(cell));
        assertEquals(1, amount(otherCell.toString(), 46651), "未指定 --cell 的其他元件不受影响");
        assertEquals(3, amount(otherCell.toString(), 46652), "未指定 --cell 的其他元件不受影响");
        try (Statement st = anchor.createStatement();
                ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM ae_v3_item_templates")) {
            assertTrue(rs.next());
            assertEquals(3, rs.getInt(1), "模板表记录应保留供其他元件使用");
        }
    }

    @Test void normalizeItemDataUnifiesEquivalentBase64Forms() {
        String mime = "AAAA\r\nBBBB\r\n";
        String escaped = "AAAA\\r\\nBBBB";
        String compact = "AAAABBBB";
        assertEquals(compact, ItemTemplateRegistry.normalizeItemData(mime));
        assertEquals(compact, ItemTemplateRegistry.normalizeItemData(escaped));
        long hash = ItemTemplateRegistry.computeItemDataHash("CUSTOM", compact);
        assertEquals(hash, ItemTemplateRegistry.computeItemDataHash("CUSTOM", mime));
        assertEquals(hash, ItemTemplateRegistry.computeItemDataHash("CUSTOM", escaped));
        assertEquals(ItemTemplateRegistry.computeItemDataHash("SLIMEFUN_X", "abc"),
                ItemTemplateRegistry.computeItemDataHash("SLIMEFUN_X", "abc"));
    }
}
