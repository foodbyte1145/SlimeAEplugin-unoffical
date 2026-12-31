package me.ddggdd135.slimeae.api.database.v3;

import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.core.slimefun.BoundedCache;
import me.ddggdd135.slimeae.utils.SerializeUtils;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

public class ItemTemplateRegistry {
    private static final Logger logger = Logger.getLogger("SlimeAE-Templates");
    // 两块盘可能同时解析同一坏模板。仅保留最近报告时间，不缓存异常或原始 NBT。
    private static final Map<Long, Long> decodeReports = BoundedCache.create(4096);
    /** 与桥接层一致的上限；淘汰后仍可从数据库按 key/tplId 重查。 */
    private static final int TEMPLATE_CACHE_LIMIT = 100_000;
    private final Map<String, Long> compositeKeyToTplId = BoundedCache.create(TEMPLATE_CACHE_LIMIT);
    private final Map<Long, ItemTemplate> tplIdToTemplate = BoundedCache.create(TEMPLATE_CACHE_LIMIT);
    /** 模板已解析 ItemKey 的只读缓存，避免冷加载时重复 sfItem.getItem().clone() 与 new ItemKey。 */
    private final Map<Long, ItemKey> tplIdToItemKey = BoundedCache.create(TEMPLATE_CACHE_LIMIT);
    /** 物品内容到模板 ID 的反向索引：同一物品存在等价的不同序列化表示时复用已有模板。 */
    private final Map<ItemKey, Long> itemKeyToTplId = BoundedCache.create(TEMPLATE_CACHE_LIMIT);
    // 仅供失败后的诊断与本地缺失判别使用，不保留原始 NBT，也不阻止下一次查库。
    private final Map<Long, FailedTemplate> failures = BoundedCache.create(4096);
    private record FailedTemplate(String itemId, String reason) {}
    private final ConnectionManager connMgr;
    private final DDLProvider ddl;

    public record ItemTemplate(long tplId, String itemId, String itemData, long itemDataHash) {}

    public ItemTemplateRegistry(ConnectionManager connMgr, DDLProvider ddl) {
        this.connMgr = connMgr;
        this.ddl = ddl;
    }

    private static String compositeKey(String itemId, long dataHash) {
        return itemId + "|" + dataHash;
    }

    private void rememberItemKey(@Nullable ItemKey key, long tplId) {
        if (key != null) itemKeyToTplId.put(key, tplId);
    }

    /** 与 DDLProvider 中的 MySQL TEXT 一致，防止 INSERT IGNORE 静默截断单条记录。 */
    static boolean exceedsMysqlText(String value) {
        // UTF-8 每个 UTF-16 代码单元最多占 3 字节，常规小物品不必分配字节数组。
        return value.length() > 65_535 / 3 && value.getBytes(StandardCharsets.UTF_8).length > 65_535;
    }

    /**
     * 将等价的 CUSTOM Base64 表示归一化为 compact 单行：
     * 去掉 MIME CRLF 与旧导入流程遗留的字面 \r\n，避免同一物品生成不同模板。
     */
    @Nullable public static String normalizeItemData(@Nullable String itemData) {
        if (itemData == null) return null;
        String data = itemData;
        if (data.indexOf('\\') >= 0) {
            data = data.replace("\\r\\n", "\r\n").replace("\\r", "\r").replace("\\n", "\n");
        }
        if (data.indexOf('\r') >= 0 || data.indexOf('\n') >= 0) {
            data = data.replace("\r", "").replace("\n", "");
        }
        return data.trim();
    }

    public static long computeItemDataHash(@Nonnull String itemId, @Nullable String itemData) {
        String normalized = "CUSTOM".equals(itemId) ? normalizeItemData(itemData) : itemData;
        String input = itemId + "|" + (normalized != null ? normalized : "");
        byte[] bytes = input.getBytes(StandardCharsets.UTF_8);
        return murmurHash3_128(bytes);
    }

    private static long murmurHash3_128(byte[] data) {
        int len = data.length;
        long h1 = 0;
        long h2 = 0;
        long c1 = 0x87c37b91114253d5L;
        long c2 = 0x4cf5ad432745937fL;
        int nblocks = len / 16;
        for (int i = 0; i < nblocks; i++) {
            long k1 = getLittleEndianLong(data, i * 16);
            long k2 = getLittleEndianLong(data, i * 16 + 8);
            k1 *= c1;
            k1 = Long.rotateLeft(k1, 31);
            k1 *= c2;
            h1 ^= k1;
            h1 = Long.rotateLeft(h1, 27);
            h1 += h2;
            h1 = h1 * 5 + 0x52dce729;
            k2 *= c2;
            k2 = Long.rotateLeft(k2, 33);
            k2 *= c1;
            h2 ^= k2;
            h2 = Long.rotateLeft(h2, 31);
            h2 += h1;
            h2 = h2 * 5 + 0x38495ab5;
        }
        int tail = nblocks * 16;
        long k1 = 0;
        long k2 = 0;
        switch (len - tail) {
            case 15:
                k2 ^= (long) (data[tail + 14] & 0xff) << 48;
            case 14:
                k2 ^= (long) (data[tail + 13] & 0xff) << 40;
            case 13:
                k2 ^= (long) (data[tail + 12] & 0xff) << 32;
            case 12:
                k2 ^= (long) (data[tail + 11] & 0xff) << 24;
            case 11:
                k2 ^= (long) (data[tail + 10] & 0xff) << 16;
            case 10:
                k2 ^= (long) (data[tail + 9] & 0xff) << 8;
            case 9:
                k2 ^= (long) (data[tail + 8] & 0xff);
                k2 *= c2;
                k2 = Long.rotateLeft(k2, 33);
                k2 *= c1;
                h2 ^= k2;
            case 8:
                k1 ^= (long) (data[tail + 7] & 0xff) << 56;
            case 7:
                k1 ^= (long) (data[tail + 6] & 0xff) << 48;
            case 6:
                k1 ^= (long) (data[tail + 5] & 0xff) << 40;
            case 5:
                k1 ^= (long) (data[tail + 4] & 0xff) << 32;
            case 4:
                k1 ^= (long) (data[tail + 3] & 0xff) << 24;
            case 3:
                k1 ^= (long) (data[tail + 2] & 0xff) << 16;
            case 2:
                k1 ^= (long) (data[tail + 1] & 0xff) << 8;
            case 1:
                k1 ^= (long) (data[tail] & 0xff);
                k1 *= c1;
                k1 = Long.rotateLeft(k1, 31);
                k1 *= c2;
                h1 ^= k1;
        }
        h1 ^= len;
        h2 ^= len;
        h1 += h2;
        h2 += h1;
        h1 = fmix64(h1);
        h2 = fmix64(h2);
        h1 += h2;
        return h1;
    }

    private static long fmix64(long k) {
        k ^= k >>> 33;
        k *= 0xff51afd7ed558ccdL;
        k ^= k >>> 33;
        k *= 0xc4ceb9fe1a85ec53L;
        k ^= k >>> 33;
        return k;
    }

    private static long getLittleEndianLong(byte[] data, int offset) {
        return ((long) data[offset] & 0xff)
                | (((long) data[offset + 1] & 0xff) << 8)
                | (((long) data[offset + 2] & 0xff) << 16)
                | (((long) data[offset + 3] & 0xff) << 24)
                | (((long) data[offset + 4] & 0xff) << 32)
                | (((long) data[offset + 5] & 0xff) << 40)
                | (((long) data[offset + 6] & 0xff) << 48)
                | (((long) data[offset + 7] & 0xff) << 56);
    }

    public long getOrRegister(@Nonnull ItemStack itemStack) {
        // 库存数量只存入 cell_items。与 ItemKey 一样用单件副本，避免同一物品因入库堆叠数不同生成多条模板。
        if (itemStack.getAmount() != 1) itemStack = itemStack.asOne();
        // 用 getIdForTemplate：带自定义 PDC 的 Slimefun 物品会被判为 CUSTOM，
        // 从而走完整序列化，保住 fish_type 等实例级 NBT。
        String itemId = SerializeUtils.getIdForTemplate(itemStack);
        String itemData = null;
        if (itemId == null) {
            // 带自定义 NBT / 非原样模板的物品必须走 CUSTOM 并完整序列化。
            // 用 object2StringFull 而非 object2String：后者内部会再次调用 getId，
            // 一旦判定出现偏差就可能退化成模板 id 字符串，导致 NBT 丢失。
            itemId = "CUSTOM";
            itemData = SerializeUtils.object2StringFull(itemStack);
            if (itemData == null || itemData.isBlank()) {
                throw new IllegalStateException("拒绝登记空 CUSTOM 模板");
            }
        }
        // 内容级查重：历史模板可能以 MIME 换行或坏转义入库，哈希不同但反序列化为同一物品。
        ItemKey itemKey = null;
        try {
            itemKey = new ItemKey(itemStack);
            Long byContent = itemKeyToTplId.get(itemKey);
            if (byContent != null) return byContent;
        } catch (RuntimeException | LinkageError ignored) {
            // 纯 JVM 单测可能没有 Bukkit Server，此时退回按规范化哈希查重。
            itemKey = null;
        }

        long dataHash = computeItemDataHash(itemId, itemData);
        String cacheKey = compositeKey(itemId, dataHash);

        Long cached = compositeKeyToTplId.get(cacheKey);
        if (cached != null) {
            rememberItemKey(itemKey,cached);
            return cached;
        }

        Long dbTplId = queryTplIdFromDb(itemId, dataHash, itemData);
        if (dbTplId != null) {
            compositeKeyToTplId.put(cacheKey, dbTplId);
            rememberItemKey(itemKey,dbTplId);
            return dbTplId;
        }

        long newTplId = insertTemplateIgnoreConflict(itemId, itemData, dataHash);
        if (newTplId > 0) {
            compositeKeyToTplId.put(cacheKey, newTplId);
            tplIdToTemplate.put(newTplId, new ItemTemplate(newTplId, itemId, itemData, dataHash));
            rememberItemKey(itemKey,newTplId);
            return newTplId;
        }

        dbTplId = queryTplIdFromDb(itemId, dataHash, itemData);
        if (dbTplId != null) {
            compositeKeyToTplId.put(cacheKey, dbTplId);
            rememberItemKey(itemKey,dbTplId);
            return dbTplId;
        }

        throw new IllegalStateException("Cannot register item template: itemId=" + itemId + ", dataHash=" + dataHash);
    }

    private long insertTemplateIgnoreConflict(String itemId, String itemData, long dataHash) {
        if (connMgr.isMysql() && itemData != null && exceedsMysqlText(itemData)) {
            throw new IllegalStateException("单条 CUSTOM 数据超过 MySQL TEXT 字段容量，拒绝写入截断模板");
        }
        String sql = ddl.insertIgnore()
                + " INTO ae_v3_item_templates (item_id, item_data, item_data_hash, crc32, created_at) VALUES (?, ?, ?, ?, ?)";
        try (Connection conn = connMgr.getWriteConnection();
                PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, itemId);
            ps.setString(2, itemData);
            ps.setLong(3, dataHash);
            ps.setInt(4, CRC32Utils.computeTemplate(itemId, itemData));
            ps.setLong(5, System.currentTimeMillis());
            int affected = ps.executeUpdate();
            if (affected == 0) return -1;
            try (ResultSet rs = ps.getGeneratedKeys()) {
                if (rs.next()) return rs.getLong(1);
            }
        } catch (SQLException e) {
            logger.log(Level.WARNING, "INSERT template error: " + e.getMessage(), e);
        }
        return -1;
    }

    @Nullable private Long queryTplIdFromDb(String itemId, long dataHash, String expectedItemData) {
        String sql = "SELECT tpl_id, item_data FROM ae_v3_item_templates WHERE item_id = ? AND item_data_hash = ?";
        try (Connection conn = connMgr.getReadConnection();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, itemId);
            ps.setLong(2, dataHash);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    String dbItemData = rs.getString("item_data");
                    long tplId = rs.getLong("tpl_id");
                    if (Objects.equals(
                            "CUSTOM".equals(itemId) ? normalizeItemData(dbItemData) : dbItemData,
                            "CUSTOM".equals(itemId) ? normalizeItemData(expectedItemData) : expectedItemData)) {
                        return tplId;
                    }
                    // 唯一键已占用。损坏的旧模板可能保留原哈希，不得绑定、覆盖或一次性扫描全服 CUSTOM。
                    throw new IllegalStateException("模板数据与待登记物品不一致，item_id=" + itemId + ", tpl_id=" + tplId);
                }
            }
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Query template error: " + e.getMessage(), e);
        }
        return null;
    }

    /** 仅在后台按需预取。用有界 IN 查询替代逐行借连接，查询结束后再解析物品。 */
    void prefetchTemplates(Collection<Long> tplIds) {
        final int limit = 128;
        List<Long> batch = new ArrayList<>(Math.min(limit, tplIds.size()));
        for (long id : tplIds) {
            if (tplIdToItemKey.containsKey(id)) continue;
            // 上一次读取可能在本批中途失败。未成功解码的后续行也必须重新查询，
            // 否则管理员一次修复多行后仍会逐行触发旧缓存中的错误。
            tplIdToTemplate.remove(id);
            batch.add(id);
            if (batch.size() == limit) {
                loadBatch(batch);
                batch.clear();
            }
        }
        if (!batch.isEmpty()) loadBatch(batch);
    }

    private void loadBatch(List<Long> batch) {
        String sql = "SELECT tpl_id, item_id, item_data, item_data_hash FROM ae_v3_item_templates WHERE tpl_id IN ("
                + String.join(",", Collections.nCopies(batch.size(), "?")) + ")";
        try (Connection conn = connMgr.getReadConnection();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < batch.size(); i++) ps.setLong(i + 1, batch.get(i));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ItemTemplate tpl = readTemplate(rs);
                    tplIdToTemplate.put(tpl.tplId(), tpl);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to prefetch " + batch.size() + " item templates", e);
        }
    }

    @Nullable public ItemStack resolveItem(long tplId) {
        ItemTemplate tpl = tplIdToTemplate.get(tplId);
        if (tpl == null) {
            tpl = loadTemplateFromDb(tplId);
            if (tpl == null) {
                failures.remove(tplId);
                return null;
            }
            tplIdToTemplate.putIfAbsent(tplId, tpl);
        }
        ItemStack item = null;
        try {
            item = templateToItemStack(tpl);
            return item;
        } finally {
            if (item == null) discardFailedTemplate(tpl);
            else failures.remove(tplId);
        }
    }

    private void discardFailedTemplate(ItemTemplate tpl) {
        String reason = "物品标识无法解析";
        if ("CUSTOM".equals(tpl.itemId())) {
            reason = tpl.itemData() == null || tpl.itemData().isBlank()
                    ? "CUSTOM 模板数据为空" : "CUSTOM 模板无法还原物品";
        }
        failures.put(tpl.tplId(), new FailedTemplate(tpl.itemId(), reason));
        tplIdToTemplate.remove(tpl.tplId(), tpl);
        compositeKeyToTplId.remove(compositeKey(tpl.itemId(), tpl.itemDataHash()), tpl.tplId());
    }

    String describeUnresolved(long tplId) {
        FailedTemplate failure = failures.get(tplId);
        return failure == null ? "模板记录缺失或未缓存" : failure.reason();
    }

    void invalidate(long tplId) {
        failures.remove(tplId);
        ItemKey key = tplIdToItemKey.remove(tplId);
        if (key != null) itemKeyToTplId.remove(key, tplId);
        ItemTemplate tpl = tplIdToTemplate.remove(tplId);
        if (tpl != null) compositeKeyToTplId.remove(compositeKey(tpl.itemId(), tpl.itemDataHash()), tplId);
    }

    void invalidateConflicts(ItemKey key) {
        itemKeyToTplId.remove(key);
        List<Long> ids;
        synchronized (tplIdToItemKey) {
            ids = tplIdToItemKey.entrySet().stream()
                    .filter(entry -> key.equals(entry.getValue()))
                    .map(Map.Entry::getKey)
                    .toList();
        }
        ids.forEach(this::invalidate);
    }

    /** 返回模板对应的共享只读 ItemKey，避免每次冷加载重复反序列化/克隆 ItemStack。 */
    @Nullable public ItemKey resolveItemKey(long tplId) {
        ItemKey cached = tplIdToItemKey.get(tplId);
        if (cached != null) return cached;
        ItemStack itemStack = resolveItem(tplId);
        if (itemStack == null) return null;
        ItemKey key;
        try {
            key = new ItemKey(itemStack);
        } catch (RuntimeException | LinkageError e) {
            invalidate(tplId);
            throw e;
        }
        tplIdToItemKey.put(tplId, key);
        itemKeyToTplId.put(key, tplId);
        return key;
    }

    @Nullable public String getTemplateItemId(long tplId) {
        ItemTemplate tpl = getTemplate(tplId);
        if (tpl != null) return tpl.itemId();
        FailedTemplate failure = failures.get(tplId);
        return failure == null ? null : failure.itemId();
    }

    /**
     * 模板指向的 Slimefun 物品或原版材质在当前服务器不存在（多为跨服导入时缺少附属或版本差异）。
     * 这类模板属于可恢复缺失：保留数据库记录，冷加载跳过即可，补装对应附属后重启会重新解析。
     */
    public boolean isLocallyMissing(long tplId) {
        String itemId = getTemplateItemId(tplId);
        if (itemId == null) {
            ItemTemplate tpl = loadTemplateFromDb(tplId);
            if (tpl == null) return false;
            itemId = tpl.itemId();
        }
        if (itemId.startsWith("SLIMEFUN_")) {
            return SlimefunItem.getById(itemId.substring("SLIMEFUN_".length())) == null;
        }
        if (itemId.startsWith("VANILLA_")) {
            return Material.getMaterial(itemId.substring("VANILLA_".length())) == null;
        }
        return false;
    }

    @Nullable public static ItemStack templateToItemStack(ItemTemplate tpl) {
        if ("CUSTOM".equals(tpl.itemId())) {
            if (tpl.itemData() == null || tpl.itemData().isBlank()) return null;
            Object obj = SerializeUtils.string2Object(tpl.itemData(), e -> reportDecodeFailure(tpl.tplId(), e));
            return obj instanceof ItemStack is ? is : null;
        }
        if (tpl.itemId().startsWith("SLIMEFUN_")) {
            String sfId = tpl.itemId().substring("SLIMEFUN_".length());
            SlimefunItem sfItem = SlimefunItem.getById(sfId);
            if (sfItem == null) return null;
            return sfItem.getItem().clone();
        }
        if (tpl.itemId().startsWith("VANILLA_")) {
            String matName = tpl.itemId().substring("VANILLA_".length());
            Material mat = Material.getMaterial(matName);
            if (mat == null) return null;
            return new ItemStack(mat);
        }
        return null;
    }

    private static void reportDecodeFailure(long tplId, Exception cause) {
        synchronized (decodeReports) {
            long now = System.nanoTime();
            Long last = decodeReports.get(tplId);
            if (last != null && now - last < TimeUnit.MINUTES.toNanos(1)) return;
            decodeReports.put(tplId, now);
        }
        logger.log(Level.WARNING, "CUSTOM 模板反序列化失败 tpl_id=" + tplId, cause);
    }

    private static ItemTemplate readTemplate(ResultSet rs) throws SQLException {
        return new ItemTemplate(rs.getLong("tpl_id"), rs.getString("item_id"),
                rs.getString("item_data"), rs.getLong("item_data_hash"));
    }

    @Nullable private ItemTemplate loadTemplateFromDb(long tplId) {
        String sql = "SELECT tpl_id, item_id, item_data, item_data_hash FROM ae_v3_item_templates WHERE tpl_id = ?";
        try (Connection conn = connMgr.getReadConnection();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, tplId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? readTemplate(rs) : null;
            }
        } catch (SQLException e) {
            // 连接失败必须让冷加载退避重试，不可误报为缺失模板。
            throw new IllegalStateException("Failed to load item template " + tplId, e);
        }
    }

    public void preloadAll() {
        String sql = "SELECT tpl_id, item_id, item_data, item_data_hash FROM ae_v3_item_templates";
        try (Connection conn = connMgr.getReadConnection();
                Statement stmt = conn.createStatement();
                ResultSet rs = stmt.executeQuery(sql)) {
            // 注册时再核对实际数据，不能信任历史损坏记录里的旧哈希。
            int count = 0;
            while (rs.next()) {
                ItemTemplate tpl = readTemplate(rs);
                tplIdToTemplate.put(tpl.tplId(), tpl);
                count++;
            }
            logger.info("Preloaded " + count + " item templates");
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Preload templates failed: " + e.getMessage(), e);
        }
    }

    @Nullable public ItemTemplate getTemplate(long tplId) {
        return tplIdToTemplate.get(tplId);
    }
}
