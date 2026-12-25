package me.ddggdd135.slimeae.api.database.v3;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import org.bukkit.Location;

/** 按坐标记录网络交换机放置者，用于包装条目超限时仅向放置者发送一次提醒，避免刷屏后台日志。 */
public class SwitchOwnerRegistry {
    private static final Logger logger = Logger.getLogger("SlimeAE-SwitchOwners");
    private final ConnectionManager connMgr;
    private final boolean mysql;
    private final Map<String, UUID> owners = new ConcurrentHashMap<>();
    private final ExecutorService writeExecutor;

    public SwitchOwnerRegistry(ConnectionManager connMgr) {
        this.connMgr = connMgr;
        this.mysql = connMgr.isMysql();
        this.writeExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "SlimeAE-SwitchOwnerSave");
            t.setDaemon(true);
            return t;
        });
    }

    public void init() {
        String ddl = mysql
                ? "CREATE TABLE IF NOT EXISTS ae_v3_switch_owners ("
                        + "world VARCHAR(128) NOT NULL, x INT NOT NULL, y INT NOT NULL, z INT NOT NULL, "
                        + "owner_uuid VARCHAR(36) NOT NULL, PRIMARY KEY(world,x,y,z))"
                        + " ENGINE=InnoDB DEFAULT CHARSET=utf8mb4"
                : "CREATE TABLE IF NOT EXISTS ae_v3_switch_owners ("
                        + "world TEXT NOT NULL, x INTEGER NOT NULL, y INTEGER NOT NULL, z INTEGER NOT NULL, "
                        + "owner_uuid TEXT NOT NULL, PRIMARY KEY(world,x,y,z))";
        try (Connection conn = connMgr.getWriteConnection()) {
            conn.createStatement().execute(ddl);
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Failed to create ae_v3_switch_owners", e);
            return;
        }
        try (Connection conn = connMgr.getReadConnection();
                PreparedStatement ps = conn.prepareStatement(
                        "SELECT world, x, y, z, owner_uuid FROM ae_v3_switch_owners");
                ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                UUID uuid;
                try {
                    uuid = UUID.fromString(rs.getString("owner_uuid"));
                } catch (IllegalArgumentException ignored) {
                    continue;
                }
                owners.put(key(rs.getString("world"), rs.getInt("x"), rs.getInt("y"), rs.getInt("z")), uuid);
            }
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Failed to preload switch owners", e);
        }
    }

    @Nullable public UUID getOwner(@Nonnull Location location) {
        if (location.getWorld() == null) return null;
        return owners.get(key(location));
    }

    public void record(@Nonnull Location location, @Nonnull UUID owner) {
        if (location.getWorld() == null) return;
        String key = key(location);
        owners.put(key, owner);
        enqueue(new OwnerOp(key, location.getWorld().getName(), location.getBlockX(),
                location.getBlockY(), location.getBlockZ(), owner, false));
    }

    public void remove(@Nonnull Location location) {
        if (location.getWorld() == null) return;
        String key = key(location);
        if (owners.remove(key) == null) return;
        enqueue(new OwnerOp(key, location.getWorld().getName(), location.getBlockX(),
                location.getBlockY(), location.getBlockZ(), null, true));
    }

    private void enqueue(@Nonnull OwnerOp op) {
        try {
            writeExecutor.execute(() -> {
                String sql = op.delete()
                        ? "DELETE FROM ae_v3_switch_owners WHERE world=? AND x=? AND y=? AND z=?"
                        : "INSERT INTO ae_v3_switch_owners(world,x,y,z,owner_uuid) VALUES(?,?,?,?,?) "
                                + (mysql
                                        ? "ON DUPLICATE KEY UPDATE owner_uuid=VALUES(owner_uuid)"
                                        : "ON CONFLICT(world,x,y,z) DO UPDATE SET owner_uuid=excluded.owner_uuid");
                try (Connection conn = connMgr.getWriteConnection();
                        PreparedStatement ps = conn.prepareStatement(sql)) {
                    ps.setString(1, op.world());
                    ps.setInt(2, op.x());
                    ps.setInt(3, op.y());
                    ps.setInt(4, op.z());
                    if (!op.delete()) ps.setString(5, op.owner().toString());
                    ps.executeUpdate();
                } catch (SQLException e) {
                    logger.log(Level.WARNING, "Failed to persist switch owner for " + op.key(), e);
                }
            });
        } catch (RejectedExecutionException ignored) {
            // 关服阶段队列已关闭，忽略
        }
    }

    public void shutdown() {
        writeExecutor.shutdown();
        try {
            writeExecutor.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private record OwnerOp(String key, String world, int x, int y, int z, UUID owner, boolean delete) {}

    @Nonnull private static String key(@Nonnull Location location) {
        return key(location.getWorld().getName(), location.getBlockX(), location.getBlockY(), location.getBlockZ());
    }

    @Nonnull private static String key(String world, int x, int y, int z) {
        return world + "," + x + "," + y + "," + z;
    }
}
