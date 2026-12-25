package me.ddggdd135.slimeae.libs.gugulib;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.nio.file.Path;
import java.util.UUID;
import me.ddggdd135.slimeae.libs.gugulib.listeners.InventoryListener;
import me.ddggdd135.slimeae.libs.gugulib.utils.UUIDUtils;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * GuguSlimefunLib 的运行时兼容层（已内嵌，不再依赖外部插件）。
 *
 * <p>server-uuid 沿用原插件路径 {@code plugins/GuguSlimefunLib/server-uuid} 与相同的
 * {@code UUID.nameUUIDFromBytes} 生成规则，保证与既有 V3 数据库、存储元件 UUID 完全兼容；
 * 即使服务器仍安装 GuguSlimefunLib 插件，双方也会读到同一份 UUID。
 */
public final class GuguLibSupport {
    private static UUID serverUUID;
    private static UUID legacyServerUUID;

    private GuguLibSupport() {}

    public static void init(JavaPlugin plugin) {
        File uuidFile = new File(plugin.getDataFolder().getParentFile(), "GuguSlimefunLib/server-uuid");
        try {
            loadServerIdentity(uuidFile.toPath());
        } catch (IOException e) {
            throw new IllegalStateException("Failed to initialize server-uuid: " + uuidFile, e);
        }
        Bukkit.getPluginManager().registerEvents(new InventoryListener(), plugin);
    }

    public static void loadServerIdentity(Path path) throws IOException {
        if (Files.notExists(path)) {
            Files.createDirectories(path.toAbsolutePath().getParent());
            Files.write(path, UUIDUtils.toByteArray(UUID.randomUUID()), StandardOpenOption.CREATE_NEW);
        }
        byte[] seed = Files.readAllBytes(path);
        if (seed.length == 0) throw new IOException("Empty server-uuid file: " + path);
        // 首次创建也按原插件的读取规则派生。仅兼容同一文件可证明的旧版首启随机 UUID。
        serverUUID = UUID.nameUUIDFromBytes(seed);
        legacyServerUUID = serverUUID;
        if (seed.length == 16) {
            ByteBuffer buffer = ByteBuffer.wrap(seed);
            UUID raw = new UUID(buffer.getLong(), buffer.getLong());
            if (raw.version() == 4 && raw.variant() == 2) legacyServerUUID = raw;
        }
    }

    public static UUID getLegacyServerUUID() {
        return legacyServerUUID == null ? serverUUID : legacyServerUUID;
    }

    public static boolean isServerUUID(UUID uuid) {
        return uuid != null && (uuid.equals(serverUUID) || uuid.equals(getLegacyServerUUID()));
    }

    public static UUID getServerUUID() {
        return serverUUID;
    }
}
