package me.ddggdd135.slimeae.api.database.v3;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.libs.gugulib.GuguLibSupport;
import me.ddggdd135.slimeae.api.items.ItemKey;
import me.ddggdd135.slimeae.api.MEStorageCellFilterData;
import me.ddggdd135.slimeae.utils.SerializeUtils;
import org.bukkit.inventory.ItemStack;

public class V3FilterController {
    private static final Logger logger = Logger.getLogger("SlimeAE-V3Filter");
    private final ConnectionManager connMgr;
    private final DDLProvider ddl;
    private final java.util.concurrent.ScheduledExecutorService saveExecutor;
    private final Map<UUID, FilterSnapshot> pendingSaves = new ConcurrentHashMap<>();
    private final AtomicBoolean saveScheduled = new AtomicBoolean(false);

    // 删除和保存共用同一有序队列，允许后来的新设置替代尚未开始的删除。
    private static final FilterSnapshot DELETE = new FilterSnapshot(List.of(), false, false);

    /** 入队时固定不可变快照，避免后台读取被主线程继续修改的对象。 */
    private record FilterSnapshot(List<ItemKey> filters, boolean reversed, boolean fuzzy) {
        static FilterSnapshot of(@Nonnull MEStorageCellFilterData data) {
            return new FilterSnapshot(List.copyOf(data.getFilters()), data.isReversed(), data.isFuzzy());
        }

        String toJson(boolean mysql) {
            JsonArray items = new JsonArray();
            for (ItemKey key : filters) {
                String id = SerializeUtils.getId(key.getItemStack());
                if (id == null) id = SerializeUtils.object2StringFull(key.getItemStack());
                if (id == null || id.isBlank()) throw new IllegalStateException("拒绝保存空过滤器物品");
                items.add(id);
            }
            return encodeFilterJson(items, reversed, fuzzy, mysql);
        }
    }

    public V3FilterController(ConnectionManager connMgr, DDLProvider ddl) {
        this.connMgr = connMgr;
        this.ddl = ddl;
        this.saveExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "SlimeAE-FilterSave");
            t.setDaemon(true);
            return t;
        });
    }

    public MEStorageCellFilterData loadData(@Nonnull ItemStack itemStack) {
        MEStorageCellFilterData filterData = new MEStorageCellFilterData(itemStack);
        return loadDataByUuid(filterData.getUuid(), filterData);
    }

    /** 仅按 UUID 读取过滤配置，不触碰 ItemStack NBT，可供后台线程调用。 */
    @Nonnull public MEStorageCellFilterData loadDataByUuid(@Nonnull UUID uuid) {
        MEStorageCellFilterData filterData = new MEStorageCellFilterData();
        filterData.setUuid(uuid);
        return loadDataByUuid(uuid, filterData);
    }

    @Nonnull private MEStorageCellFilterData loadDataByUuid(@Nonnull UUID uuid, @Nonnull MEStorageCellFilterData filterData) {
        FilterSnapshot pending = pendingSaves.get(uuid);
        if (pending != null) {
            filterData.getFilters().addAll(pending.filters());
            filterData.setReversed(pending.reversed());
            filterData.setFuzzy(pending.fuzzy());
            filterData.updateItemTypes();
            return filterData;
        }
        String cellUuid = uuid.toString();

        String json;
        String sql = "SELECT filter_json FROM ae_v3_cell_meta WHERE cell_uuid = ?";
        try (Connection conn = connMgr.getReadConnection();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, cellUuid);
            try (ResultSet rs = ps.executeQuery()) {
                json = rs.next() ? rs.getString("filter_json") : null;
            }
        } catch (SQLException e) {
            // 保留原始堆栈，由冷加载入口按元件限频报告。
            throw new IllegalStateException("Failed to load filter data for " + cellUuid, e);
        }

        // 归还连接后再解码；失败时不允许将部分过滤条件发布为可用元件。
        if (json != null && !json.isEmpty()) parseFilterJson(filterData, json);
        filterData.updateItemTypes();
        return filterData;
    }

    public void markDirty(@Nonnull MEStorageCellFilterData data) {
        pendingSaves.put(data.getUuid(), FilterSnapshot.of(data));
        scheduleSave();
    }

    public boolean hasPendingChanges(@Nonnull UUID uuid) {
        return pendingSaves.containsKey(uuid);
    }

    private void scheduleSave() {
        scheduleSave(0);
    }

    private void scheduleSave(long delayMillis) {
        if (saveScheduled.compareAndSet(false, true)) {
            try {
                if (delayMillis <= 0) saveExecutor.execute(this::drainSaves);
                else saveExecutor.schedule(this::drainSaves, delayMillis, TimeUnit.MILLISECONDS);
            } catch (RejectedExecutionException e) {
                saveScheduled.set(false);
                logger.log(Level.WARNING, "Failed to schedule filter persistence", e);
            }
        }
    }

    private void drainSaves() {
        boolean failed = false;
        try {
            for (Map.Entry<UUID, FilterSnapshot> entry : pendingSaves.entrySet()) {
                UUID uuid = entry.getKey();
                FilterSnapshot snapshot = entry.getValue();
                boolean saved;
                try {
                    saved = snapshot == DELETE ? deleteMeta(uuid.toString()) : saveMeta(uuid, snapshot);
                } catch (RuntimeException | LinkageError e) {
                    // 单个过滤器序列化失败也需要退避，并继续处理其他元件。
                    logger.log(Level.WARNING, "Failed to persist filter for " + uuid, e);
                    failed = true;
                    continue;
                }
                if (saved) {
                    // 完成之前保留在途快照；值相同的新设置和删除也必须按不同请求处理。
                    pendingSaves.computeIfPresent(uuid, (key, latest) -> latest == snapshot ? null : latest);
                } else {
                    failed = true;
                }
            }
        } finally {
            saveScheduled.set(false);
            if (!pendingSaves.isEmpty()) scheduleSave(failed ? 1000L : 0L);
        }
    }

    /** 等待异步过滤器保存队列全部完成（journal/关服前调用）。 */
    public boolean flush() {
        if (pendingSaves.isEmpty() && !saveScheduled.get()) return true;
        try {
            Future<?> future = saveExecutor.submit(this::drainSaves);
            future.get(15, TimeUnit.SECONDS);
            return pendingSaves.isEmpty();
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            logger.log(Level.WARNING, "Failed to flush pending filter saves: " + e.getMessage(), e);
            return false;
        }
    }

    public void shutdown() {
        if (!flush()) logger.severe("There are unsaved cell filters at shutdown");
        saveExecutor.shutdownNow();
    }

    public void delete(@Nonnull MEStorageCellFilterData data) {
        delete(data.getUuid());
    }

    public void delete(@Nonnull UUID uuid) {
        pendingSaves.put(uuid, DELETE);
        scheduleSave();
    }

    private boolean saveMeta(@Nonnull UUID cellUuid, @Nonnull FilterSnapshot snapshot) {
        String filterJson = snapshot.toJson(connMgr.isMysql());
        long now = System.currentTimeMillis();
        String updateSql = ddl.updateFilterJsonOnly();
        try (Connection conn = connMgr.getWriteConnection()) {
            int updated;
            try (PreparedStatement ps = conn.prepareStatement(updateSql)) {
                ps.setString(1, filterJson);
                ps.setLong(2, now);
                ps.setString(3, cellUuid.toString());
                updated = ps.executeUpdate();
            }

            if (updated == 0) {
                String serverUuid = GuguLibSupport.getServerUUID().toString();
                String upsertSql = ddl.upsertCellMeta();
                try (PreparedStatement ps = conn.prepareStatement(upsertSql)) {
                    ps.setString(1, cellUuid.toString());
                    ps.setString(2, serverUuid);
                    ps.setLong(3, 0);
                    ps.setLong(4, 0);
                    ps.setString(5, filterJson);
                    ps.setString(6, null);
                    ps.setLong(7, now);
                    ps.setLong(8, now);
                    ps.executeUpdate();
                }
            }
            return true;
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Save filter meta error: " + e.getMessage(), e);
            return false;
        }
    }

    private boolean deleteMeta(String cellUuid) {
        try (Connection conn = connMgr.getWriteConnection();
                PreparedStatement ps = conn.prepareStatement("DELETE FROM ae_v3_cell_meta WHERE cell_uuid = ?")) {
            ps.setString(1, cellUuid);
            ps.executeUpdate();
            return true;
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Delete filter meta error: " + e.getMessage(), e);
            return false;
        }
    }

    public void ensureMeta(
            @Nonnull String cellUuid, @Nonnull String serverUuid, long size, @Nonnull MEStorageCellFilterData filter) {
        String filterJson = FilterSnapshot.of(filter).toJson(connMgr.isMysql());
        long now = System.currentTimeMillis();

        String sql = ddl.upsertCellMeta();
        try (Connection conn = connMgr.getWriteConnection();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, cellUuid);
            ps.setString(2, serverUuid);
            ps.setLong(3, size);
            ps.setLong(4, 0);
            ps.setString(5, filterJson);
            ps.setString(6, null);
            ps.setLong(7, now);
            ps.setLong(8, now);
            ps.executeUpdate();
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Ensure meta error: " + e.getMessage(), e);
        }
    }

    static String encodeFilterJson(JsonArray items, boolean reversed, boolean fuzzy, boolean mysql) {
        JsonObject filter = new JsonObject();
        filter.add("filters", items);
        filter.addProperty("reversed", reversed);
        filter.addProperty("fuzzy", fuzzy);
        String json = filter.toString();
        if (mysql && ItemTemplateRegistry.exceedsMysqlText(json)) {
            throw new IllegalStateException("过滤器数据超过 MySQL TEXT 字段容量，拒绝写入截断数据");
        }
        return json;
    }

    private static void parseFilterJson(@Nonnull MEStorageCellFilterData data, @Nonnull String json) {
        JsonObject filter;
        try {
            // 旧版 MIME Base64 字符串可包含原始换行，Gson 也能读取新版转义后的换行。
            filter = JsonParser.parseString(json).getAsJsonObject();
        } catch (JsonParseException | IllegalStateException e) {
            throw new IllegalStateException("元件过滤器配置损坏 UUID=" + data.getUuid(), e);
        }
        if (!filter.has("filters") || !filter.get("filters").isJsonArray()) {
            throw new IllegalStateException("元件过滤器列表损坏 UUID=" + data.getUuid());
        }
        data.setReversed(readFlag(filter, "reversed"));
        data.setFuzzy(readFlag(filter, "fuzzy"));
        for (var entry : filter.getAsJsonArray("filters")) {
            if (!entry.isJsonPrimitive() || !entry.getAsJsonPrimitive().isString() || entry.getAsString().isBlank()) {
                throw new IllegalStateException("元件过滤器物品无效 UUID=" + data.getUuid());
            }
            String value = entry.getAsString();
            Object decoded = SerializeUtils.string2Object(value, cause -> {
                throw new IllegalStateException("元件过滤器物品反序列化失败 UUID=" + data.getUuid(), cause);
            });
            if (decoded instanceof ItemStack item) {
                data.getFilters().add(item);
            } else if (!value.startsWith("SLIMEFUN_") && !value.startsWith("VANILLA_")) {
                // 保留旧服缺少附属或材质时的兼容行为。无法还原的自定义过滤器不得静默丢失。
                throw new IllegalStateException("元件过滤器物品无效 UUID=" + data.getUuid());
            }
        }
    }

    private static boolean readFlag(JsonObject filter, String name) {
        var flag = filter.get(name);
        if (flag == null) return false;
        if (!flag.isJsonPrimitive() || !flag.getAsJsonPrimitive().isBoolean()) {
            throw new IllegalStateException("无效的元件过滤器开关 " + name);
        }
        return flag.getAsBoolean();
    }
}
