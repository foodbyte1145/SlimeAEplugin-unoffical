package me.ddggdd135.slimeae.libs.gugulib;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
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

    private GuguLibSupport() {}

    public static void init(JavaPlugin plugin) {
        File uuidFile = new File(plugin.getDataFolder().getParentFile(), "GuguSlimefunLib/server-uuid");
        if (uuidFile.exists()) {
            try {
                serverUUID = UUID.nameUUIDFromBytes(Files.readAllBytes(Path.of(uuidFile.getPath())));
            } catch (IOException e) {
                throw new RuntimeException("Failed to read server-uuid: " + uuidFile, e);
            }
        } else {
            serverUUID = UUID.randomUUID();
            try {
                uuidFile.getParentFile().mkdirs();
                uuidFile.createNewFile();
                Files.write(Path.of(uuidFile.getPath()), UUIDUtils.toByteArray(serverUUID));
            } catch (IOException e) {
                throw new RuntimeException("Failed to write server-uuid: " + uuidFile, e);
            }
        }

        Bukkit.getPluginManager().registerEvents(new InventoryListener(), plugin);
    }

    public static UUID getServerUUID() {
        return serverUUID;
    }
}
