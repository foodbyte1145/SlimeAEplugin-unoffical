package me.ddggdd135.slimeae.core.managers;

import java.io.File;
import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.regex.Pattern;
import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.interfaces.IManager;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

/** 玩家个人下单完成音效设置：按 UUID 持久化到 player-sounds.yml，支持自定义资源包音效 ID。 */
public final class PlayerSoundManager implements IManager {
    public static final String DEFAULT_SOUND = "minecraft:entity.arrow.hit_player";
    public static final String NONE = "none";
    public static final String RESET = "reset";
    public static final float DEFAULT_VOLUME = 1.0f;
    public static final float DEFAULT_PITCH = 1.0f;
    private static final Pattern SOUND_ID = Pattern.compile("^[a-z0-9_.-]+:[a-z0-9_./-]+$");
    private static final Setting DEFAULT_SETTING = new Setting(DEFAULT_SOUND, DEFAULT_VOLUME, DEFAULT_PITCH);
    private static final Setting DISABLED_SETTING = new Setting(NONE, DEFAULT_VOLUME, DEFAULT_PITCH);

    public record Setting(@Nonnull String sound, float volume, float pitch) {
        public boolean isDisabled() {
            return NONE.equals(sound);
        }

        public boolean isDefault() {
            return DEFAULT_SOUND.equals(sound) && volume == DEFAULT_VOLUME && pitch == DEFAULT_PITCH;
        }
    }

    private final File file;
    private final Map<UUID, Setting> settings = new ConcurrentHashMap<>();

    public PlayerSoundManager(@Nonnull SlimeAEPlugin plugin) {
        this.file = new File(plugin.getDataFolder(), "player-sounds.yml");
        load();
    }

    /** 规范化音效空间命名 ID；省略命名空间时补 minecraft，非法格式返回 null。 */
    @Nullable public static String normalizeSoundId(@Nonnull String raw) {
        String id = raw.trim().toLowerCase(Locale.ROOT);
        if (id.isEmpty() || RESET.equals(id) || NONE.equals(id)) return null;
        if (!id.contains(":")) id = "minecraft:" + id;
        return SOUND_ID.matcher(id).matches() ? id : null;
    }

    /** 解析命令参数为个人设置；reset 恢复默认，none 禁用，其余为自定义音效与可选音量/音调。 */
    @Nonnull public static Setting parse(@Nonnull String rawId, @Nullable String volumeArg, @Nullable String pitchArg) {
        String keyword = rawId.trim().toLowerCase(Locale.ROOT);
        if (RESET.equals(keyword)) return DEFAULT_SETTING;
        if (NONE.equals(keyword)) return DISABLED_SETTING;
        String sound = normalizeSoundId(rawId);
        if (sound == null) throw new IllegalArgumentException("音效 ID 格式不正确，应为 命名空间:路径，例如 minecraft:entity.player.levelup");
        float volume = parseNumber(volumeArg, 0.0f, 10.0f, "音量");
        float pitch = parseNumber(pitchArg, 0.1f, 10.0f, "音调");
        return new Setting(sound, volume, pitch);
    }

    private static float parseNumber(@Nullable String raw, float min, float max, @Nonnull String label) {
        if (raw == null) return DEFAULT_VOLUME;
        float value;
        try {
            value = Float.parseFloat(raw);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(label + "必须为数字");
        }
        if (!Float.isFinite(value) || value < min || value > max) {
            throw new IllegalArgumentException(label + "必须在 " + min + " ~ " + max + " 之间");
        }
        return value;
    }

    @Nonnull public Setting get(@Nonnull UUID uuid) {
        return settings.getOrDefault(uuid, DEFAULT_SETTING);
    }

    public void set(@Nonnull UUID uuid, @Nonnull Setting setting) {
        if (setting.isDefault()) settings.remove(uuid);
        else settings.put(uuid, setting);
        save();
    }

    /** 播放下单完成音效；自定义资源包音效在服务端不存在时静默跳过。 */
    public void playCompletionSound(@Nonnull Player player) {
        UUID uuid = player.getUniqueId();
        Setting setting = uuid == null ? DEFAULT_SETTING : get(uuid);
        if (setting.isDisabled()) return;
        try {
            // 默认音效沿用 Sound 枚举重载，保持与原版行为一致。
            if (setting.isDefault()) {
                player.playSound(player.getLocation(), Sound.ENTITY_ARROW_HIT_PLAYER,
                        setting.volume(), setting.pitch());
            } else {
                player.playSound(player.getLocation(), setting.sound(), setting.volume(), setting.pitch());
            }
        } catch (RuntimeException | LinkageError ignored) {
            // 自定义资源包音效可能没有服务端注册表条目，不能影响合成任务完成。
        }
    }

    private void load() {
        if (!file.exists()) return;
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection players = yaml.getConfigurationSection("players");
        if (players == null) return;
        for (String key : players.getKeys(false)) {
            UUID uuid;
            try {
                uuid = UUID.fromString(key);
            } catch (IllegalArgumentException e) {
                continue;
            }
            ConfigurationSection section = players.getConfigurationSection(key);
            if (section == null) continue;
            String sound = section.getString("sound");
            if (sound == null) continue;
            Setting setting;
            if (NONE.equals(sound)) {
                setting = DISABLED_SETTING;
            } else {
                String normalized = normalizeSoundId(sound);
                if (normalized == null) continue;
                float volume = (float) section.getDouble("volume", DEFAULT_VOLUME);
                float pitch = (float) section.getDouble("pitch", DEFAULT_PITCH);
                setting = new Setting(normalized,
                        Math.max(0.0f, Math.min(10.0f, volume)),
                        Math.max(0.1f, Math.min(10.0f, pitch)));
            }
            settings.put(uuid, setting);
        }
    }

    private void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        ConfigurationSection players = yaml.createSection("players");
        for (Map.Entry<UUID, Setting> entry : settings.entrySet()) {
            ConfigurationSection section = players.createSection(entry.getKey().toString());
            Setting setting = entry.getValue();
            section.set("sound", setting.sound());
            section.set("volume", setting.volume());
            section.set("pitch", setting.pitch());
        }
        try {
            yaml.save(file);
        } catch (IOException e) {
            SlimeAEPlugin.getInstance().getLogger().log(Level.WARNING, "保存玩家音效设置失败", e);
        }
    }
}
