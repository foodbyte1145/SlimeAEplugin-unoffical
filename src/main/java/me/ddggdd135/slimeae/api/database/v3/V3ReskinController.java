package me.ddggdd135.slimeae.api.database.v3;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import org.bukkit.Location;

public class V3ReskinController {
    private static final Logger logger = Logger.getLogger("SlimeAE-V3Reskin");
    private final Map<String, String[]> cache = new ConcurrentHashMap<>();
    private final Map<String, ReskinOp> pendingOps = new ConcurrentHashMap<>();
    private final Set<CompletableFuture<?>> activeFutures = ConcurrentHashMap.newKeySet();
    private final ConnectionManager connMgr;
    private final DDLProvider ddl;

    private record ReskinOp(String key, String[] values, boolean delete) {}

    public V3ReskinController(ConnectionManager connMgr, DDLProvider ddl) {
        this.connMgr = connMgr;
        this.ddl = ddl;
    }

    @Nonnull
    private static String toKey(@Nonnull Location location) {
        return location.getWorld().getName() + "," + location.getBlockX() + "," + location.getBlockY() + ","
                + location.getBlockZ();
    }

    /** 启动时一次性把有材质的坐标装入内存索引，破坏普通方块不再产生主线程 SELECT。 */
    public void preloadCache() {
        String sql = "SELECT world, x, y, z, reskin_type, reskin_value FROM ae_v3_reskin_data";
        try (Connection conn = connMgr.getReadConnection();
                PreparedStatement ps = conn.prepareStatement(sql);
                ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String key = rs.getString("world") + "," + rs.getInt("x") + "," + rs.getInt("y") + ","
                        + rs.getInt("z");
                cache.put(key, new String[] {rs.getString("reskin_type"), rs.getString("reskin_value")});
            }
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Preload reskin cache error: " + e.getMessage(), e);
        }
    }

    @Nullable public String[] getReskinData(@Nonnull Location location) {
        return cache.get(toKey(location));
    }

    public void setReskinData(@Nonnull Location location, @Nonnull String type, @Nonnull String value) {
        String key = toKey(location);
        String[] values = new String[] {type, value};
        cache.put(key, values);
        pendingOps.put(key, new ReskinOp(key, values, false));
    }

    public void removeReskinData(@Nonnull Location location) {
        String key = toKey(location);
        cache.remove(key);
        pendingOps.put(key, new ReskinOp(key, null, true));
    }

    /** 入队时即固定快照，仅在数据库确认后移除；失败保留并可由下一次保存重试。 */
    public void saveAllSync() {
        for (ReskinOp op : List.copyOf(pendingOps.values())) {
            if (!pendingOps.remove(op.key(), op)) continue;
            boolean ok = op.delete() ? deleteKey(op.key()) : saveKey(op.key(), op.values());
            if (!ok) pendingOps.putIfAbsent(op.key(), op);
        }
    }

    public CompletableFuture<?> saveAllAsync() {
        CompletableFuture<?> future = CompletableFuture.runAsync(this::saveAllSync);
        activeFutures.add(future);
        future.whenComplete((ignored, error) -> activeFutures.remove(future));
        return future;
    }

    private boolean saveKey(String key, String[] data) {
        if (data == null) return true;

        String[] parts = key.split(",", 4);
        if (parts.length != 4) return true;

        String world = parts[0];
        int x = Integer.parseInt(parts[1]);
        int y = Integer.parseInt(parts[2]);
        int z = Integer.parseInt(parts[3]);

        String sql = ddl.upsertReskin();
        try (Connection conn = connMgr.getWriteConnection();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, world);
            ps.setInt(2, x);
            ps.setInt(3, y);
            ps.setInt(4, z);
            ps.setString(5, data[0]);
            ps.setString(6, data[1]);
            ps.setInt(7, CRC32Utils.computeReskin(world, x, y, z, data[0], data[1]));
            ps.setLong(8, System.currentTimeMillis());
            ps.executeUpdate();
            return true;
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Save reskin data error: " + e.getMessage(), e);
            return false;
        }
    }

    private boolean deleteKey(String key) {
        String[] parts = key.split(",", 4);
        if (parts.length != 4) return true;

        try (Connection conn = connMgr.getWriteConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "DELETE FROM ae_v3_reskin_data WHERE world = ? AND x = ? AND y = ? AND z = ?")) {
            ps.setString(1, parts[0]);
            ps.setInt(2, Integer.parseInt(parts[1]));
            ps.setInt(3, Integer.parseInt(parts[2]));
            ps.setInt(4, Integer.parseInt(parts[3]));
            ps.executeUpdate();
            return true;
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Delete reskin data error: " + e.getMessage(), e);
            return false;
        }
    }

    public void shutdown() {
        // 关闭连接前等待已开始的异步写入，避免尚未提交的快照被丢弃。
        for (CompletableFuture<?> future : List.copyOf(activeFutures)) {
            try {
                future.get(15, java.util.concurrent.TimeUnit.SECONDS);
            } catch (Exception e) {
                logger.log(Level.WARNING, "Reskin async save did not finish: " + e.getMessage(), e);
            }
        }
        saveAllSync();
    }
}
