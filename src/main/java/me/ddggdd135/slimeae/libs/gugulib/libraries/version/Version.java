package me.ddggdd135.slimeae.libs.gugulib.libraries.version;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import org.bukkit.Bukkit;

public enum Version {
    v1_16_R1,
    v1_16_R2,
    v1_16_R3,
    v1_17_R1,
    v1_18_R1,
    v1_18_R2,
    v1_19_R1,
    v1_19_R2,
    v1_19_R3,
    v1_20_R1,
    v1_20_R2,
    v1_20_R3(4),
    v1_20_R4(5),
    v1_21_R1,
    v1_21_R2,
    v1_21_R3,
    v1_21_R4(5),
    v1_21_R5(6, 7),
    v1_21_R6(8),
    v1_21_R7(9),
    v1_21_R8(10, 11),
    v1_22_R1,
    v1_22_R2,
    v1_22_R3,
    v1_23_R1,
    v1_23_R2,
    v1_23_R3,
    v26_1_R1,
    v26_2_R1,
    v26_3_R1;

    private Integer value;

    private int[] minorVersions = null;

    private final String shortVersion;

    private static int subVersion = 0;
    private static Version current = null;
    private static MinecraftPlatform platform = null;

    static {
        getCurrent();
    }

    Version(int... versions) {
        this();
        minorVersions = versions;
    }

    Version() {
        try {
            this.value = Integer.valueOf(this.name().replaceAll("[^\\d.]", ""));
        } catch (Exception e) {
        }
        shortVersion = this.name().substring(0, this.name().length() - 3);
    }

    public static boolean isPaperBranch() {
        switch (getPlatform()) {
            case mohist:
                break;
            case purpur:
            case folia:
            case paper:
            case pufferfish:
                return true;
        }
        return false;
    }

    public Integer getValue() {
        return value;
    }

    public String getShortVersion() {
        return shortVersion;
    }

    public String getShortFormated() {
        return shortVersion.replace("v", "").replace("_", ".") + ".x";
    }

    public String getFormated() {
        return shortVersion.replace("v", "").replace("_", ".") + "." + subVersion;
    }

    public static boolean isPaper() {
        return getPlatform().equals(MinecraftPlatform.paper)
                || getPlatform().equals(MinecraftPlatform.folia)
                || getPlatform().equals(MinecraftPlatform.purpur);
    }

    public static boolean isFolia() {
        return getPlatform().equals(MinecraftPlatform.folia);
    }

    public static boolean isPurpur() {
        return getPlatform().equals(MinecraftPlatform.purpur);
    }

    public static MinecraftPlatform getPlatform() {
        if (platform != null) return platform;

        if (Bukkit.getVersion().toLowerCase().contains("mohist")) {
            platform = MinecraftPlatform.mohist;
            return platform;
        }

        if (Bukkit.getVersion().toLowerCase().contains("arclight")) {
            platform = MinecraftPlatform.arclight;
            return platform;
        }

        if (Bukkit.getVersion().toLowerCase().contains("purpur")) {
            platform = MinecraftPlatform.purpur;
            return platform;
        }

        try {
            Class.forName("io.papermc.paper.threadedregions.RegionizedServer");
            platform = MinecraftPlatform.folia;
            return platform;
        } catch (ClassNotFoundException e) {
        }

        try {
            Class.forName("com.destroystokyo.paper.PaperConfig");
            platform = MinecraftPlatform.paper;
            return platform;
        } catch (ClassNotFoundException e) {
        }

        return platform;
    }

    public static Version getCurrent() {
        if (current != null) return current;
        if (Bukkit.getServer() == null) return current = v1_20_R1;

        // MC 26.x 起 CraftBukkit 包名不再包含 v1_XX_RX，优先以 Bukkit.getMinecraftVersion() 判定
        String mcVersion = Bukkit.getMinecraftVersion();
        if (mcVersion != null) {
            try {
                String[] parts = mcVersion.split("\\.");
                int major = Integer.parseInt(parts[0]);
                int minor = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
                subVersion = parts.length > 2 ? Integer.parseInt(parts[2]) : 0;
                if (major >= 26) {
                    String target = "v" + major + "_" + minor + "_R1";
                    for (Version one : values()) {
                        if (one.name().equalsIgnoreCase(target)) {
                            return current = one;
                        }
                    }
                    // 未知更高的 26.x+ 版本：退到已定义的最高版本，避免版本判断 NPE
                    Version highest = values()[values().length - 1];
                    Bukkit.getConsoleSender()
                            .sendMessage("§c[SlimeAE] §e未识别的 MC 版本 " + mcVersion + "，按 " + highest.name() + " 处理");
                    return current = highest;
                }
            } catch (Throwable ignored) {
                // 解析失败则回退到旧版包名探测
            }
        }

        String[] v = Bukkit.getServer().getClass().getPackage().getName().split("\\.");

        try {
            String vr = Bukkit.getBukkitVersion().split("-", 2)[0];
            String[] split = vr.split("\\.");
            if (split.length <= 2) subVersion = 0;
            else {
                subVersion = Integer.parseInt(split[2]);
            }
        } catch (Throwable e) {
        }

        String vv = v[v.length - 1];
        for (Version one : values()) {
            if (one.name().equalsIgnoreCase(vv)) {
                current = one;
                break;
            }
        }

        if (current == null) {
            String ve = Bukkit.getBukkitVersion().split("-", 2)[0];
            main:
            for (Version one : values()) {
                if (one.name().equalsIgnoreCase(ve)) {
                    current = one;
                    break;
                }
                List<String> cleanVersion = one.getMinorVersions();
                for (String cv : cleanVersion) {
                    if (ve.equalsIgnoreCase(cv)) {
                        current = one;
                        break main;
                    }
                }
            }
        }

        if (current == null) {
            String ve = Bukkit.getBukkitVersion().split("-", 2)[0];
            for (Version one : values()) {
                if (ve.startsWith(one.getSimplifiedVersion())) {
                    current = one;
                    Bukkit.getConsoleSender()
                            .sendMessage("§c[SlimeAE] §eServer version detection needs additional update");
                    break;
                }
            }
        }

        // 兜底：避免未知版本返回 null 导致 Version.getCurrent().isEqualOrHigher(...) NPE
        if (current == null) {
            current = v1_20_R1;
            Bukkit.getConsoleSender()
                    .sendMessage("§c[SlimeAE] §e无法识别服务器版本，已回退到 v1_20_R1");
        }

        return current;
    }

    public boolean isLower(Version version) {
        return getValue() < version.getValue();
    }

    public boolean isHigher(Version version) {
        return getValue() > version.getValue();
    }

    public boolean isEqualOrLower(Version version) {
        return getValue() <= version.getValue();
    }

    public boolean isEqualOrHigher(Version version) {
        return getValue() >= version.getValue();
    }

    public static boolean isCurrentEqualOrHigher(Version v) {
        return current.getValue() >= v.getValue();
    }

    public static boolean isCurrentHigher(Version v) {
        return current.getValue() > v.getValue();
    }

    public static boolean isCurrentLower(Version v) {
        return current.getValue() < v.getValue();
    }

    public static boolean isCurrentEqualOrLower(Version v) {
        return current.getValue() <= v.getValue();
    }

    public static boolean isCurrentEqual(Version v) {
        return Objects.equals(current.getValue(), v.getValue());
    }

    public static boolean isCurrentSubEqualOrHigher(int subVersion) {
        return Version.subVersion >= subVersion;
    }

    public static boolean isCurrentSubHigher(int subVersion) {
        return Version.subVersion > subVersion;
    }

    public static boolean isCurrentSubLower(int subVersion) {
        return Version.subVersion < subVersion;
    }

    public static boolean isCurrentSubEqualOrLower(int subVersion) {
        return Version.subVersion <= subVersion;
    }

    public static boolean isCurrentSubEqual(int subVersion) {
        return Version.subVersion == subVersion;
    }

    public static Integer convertVersion(String v) {
        v = v.replaceAll("[^\\d.]", "");
        int version = 0;
        if (v.contains(".")) {
            StringBuilder lVersion = new StringBuilder();
            for (String one : v.split("\\.")) {
                String s = one;
                if (s.length() == 1) s = "0" + s;
                lVersion.append(s);
            }

            try {
                version = Integer.parseInt(lVersion.toString());
            } catch (Exception e) {
            }
        } else {
            try {
                version = Integer.parseInt(v);
            } catch (Exception e) {
            }
        }
        return version;
    }

    public static String deconvertVersion(Integer v) {

        StringBuilder version = new StringBuilder();

        String vs = String.valueOf(v);

        while (!vs.isEmpty()) {
            int subv;
            try {
                if (vs.length() > 2) {
                    subv = Integer.parseInt(vs.substring(vs.length() - 2));
                    version.insert(0, "." + subv);
                } else {
                    subv = Integer.parseInt(vs);
                    version.insert(0, subv);
                }
            } catch (Throwable ignored) {
            }

            if (vs.length() > 2) vs = vs.substring(0, vs.length() - 2);
            else break;
        }

        return version.toString();
    }

    private String getSimplifiedVersion() {
        return this.name().substring(1).replace("_", ".").split("R", 2)[0];
    }

    public List<String> getMinorVersions() {

        if (minorVersions == null) return new ArrayList<>();

        return Arrays.stream(minorVersions)
                .mapToObj(version -> getSimplifiedVersion() + version)
                .collect(Collectors.toList());
    }
}
