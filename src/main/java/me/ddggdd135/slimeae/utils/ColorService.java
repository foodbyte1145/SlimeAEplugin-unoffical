package me.ddggdd135.slimeae.utils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

/**
 * 基于 Paper 核心自带的 Adventure API 的统一颜色解析服务。
 *
 * <p>所有颜色最终归一化为 MiniMessage 的 {@code <#RRGGBB>} 十六进制标签，
 * 由 Adventure 解析为 {@link Component}；仅在 Slimefun 等仍要求 String 的边界，
 * 序列化为 Paper 1.16+ 的 {@code §x§R§R§G§G§B§B} 十六进制格式。
 */
public final class ColorService {

    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
    private static final LegacyComponentSerializer SECTION_HEX = LegacyComponentSerializer.builder()
            .character('§')
            .hexCharacter('§')
            .hexColors()
            .useUnusualXRepeatedCharacterHexFormat()
            .build();
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    private static final Map<String, String> LEGACY_COLORS = Map.ofEntries(
            Map.entry("0", "<#000000>"),
            Map.entry("1", "<#0000aa>"),
            Map.entry("2", "<#00aa00>"),
            Map.entry("3", "<#00aaaa>"),
            Map.entry("4", "<#aa0000>"),
            Map.entry("5", "<#aa00aa>"),
            Map.entry("6", "<#ffaa00>"),
            Map.entry("7", "<#aaaaaa>"),
            Map.entry("8", "<#555555>"),
            Map.entry("9", "<#5555ff>"),
            Map.entry("a", "<#55ff55>"),
            Map.entry("b", "<#55ffff>"),
            Map.entry("c", "<#ff5555>"),
            Map.entry("d", "<#ff55ff>"),
            Map.entry("e", "<#ffff55>"),
            Map.entry("f", "<#ffffff>"));

    private static final Map<String, String> LEGACY_FORMATS = Map.of(
            "k", "<obfuscated>",
            "l", "<bold>",
            "m", "<strikethrough>",
            "n", "<underlined>",
            "o", "<italic>",
            "r", "<reset>");

    /** 仅保留源码实际使用的命名色映射，供外部配置/动态文本兜底。 */
    private static final Map<String, String> NAMED_COLORS = Map.ofEntries(
            Map.entry("sky_blue", "<#76d7ea>"),
            Map.entry("vanilla_ice", "<#f3d9df>"),
            Map.entry("spring_green", "<#00ff7f>"),
            Map.entry("starship", "<#ecf245>"),
            Map.entry("bright_red", "<#b10000>"),
            Map.entry("bright_green", "<#66ff00>"),
            Map.entry("zumthor", "<#edf6ff>"),
            Map.entry("fuchsia_pink", "<#c154c1>"),
            Map.entry("bright_gray", "<#3c4151>"));

    private static final Pattern GRADIENT = Pattern.compile(
            "\\{(#[0-9a-fA-F]{3,6})>\\}(.*?)\\{(#[0-9a-fA-F]{3,6})<\\}", Pattern.DOTALL);
    private static final Pattern BRACE_HEX = Pattern.compile("\\{#([0-9a-fA-F]{6})\\}");
    private static final Pattern BRACE_SHORT_HEX = Pattern.compile("\\{#([0-9a-fA-F]{3})\\}");
    private static final Pattern BRACE_NAME = Pattern.compile("\\{#([a-zA-Z_]{3,})\\}");
    private static final Pattern QUIRKY_HEX = Pattern.compile("&#([0-9a-fA-F]{6}|[0-9a-fA-F]{3})");
    private static final Pattern LEGACY_HEX = Pattern.compile("&x((?:&[0-9a-fA-F]){6})");
    private static final Pattern LEGACY_CODE = Pattern.compile("&([0-9a-fA-FklmnorKLMNOR])");
    private static final Pattern VALID_TAGS = Pattern.compile(
            "<#[0-9a-fA-F]{6}>|<(?:bold|italic|underlined|strikethrough|obfuscated|reset)>");

    private ColorService() {}

    /** 将旧颜色语法归一化为 MiniMessage 十六进制标签，并转义文本中裸的 {@code <}。 */
    private static String normalize(String text) {
        if (text == null || text.isEmpty()) return text;

        // § 与 & 等价处理，使从 ItemMeta 读回的 §x 十六进制字符串也能再次解析
        text = text.replace('§', '&');

        Matcher gradient = GRADIENT.matcher(text);
        StringBuffer expanded = new StringBuffer();
        while (gradient.find()) {
            String from = expandHex(gradient.group(1));
            String to = expandHex(gradient.group(3));
            String body = LEGACY_CODE.matcher(gradient.group(2)).replaceAll("");
            gradient.appendReplacement(expanded, Matcher.quoteReplacement(expandGradient(from, to, body)));
        }
        gradient.appendTail(expanded);
        text = expanded.toString();

        text = BRACE_HEX.matcher(text).replaceAll(result -> "<#" + result.group(1) + ">");
        text = BRACE_SHORT_HEX.matcher(text).replaceAll(result -> "<#" + expandHex(result.group(1)) + ">");
        text = BRACE_NAME.matcher(text).replaceAll(result -> {
            String named = NAMED_COLORS.get(result.group(1).toLowerCase());
            return named != null ? named : result.group();
        });
        text = QUIRKY_HEX.matcher(text).replaceAll(result -> "<#" + expandHex(result.group(1)) + ">");
        text = LEGACY_HEX.matcher(text).replaceAll(result -> "<#" + result.group(1).replace("&", "") + ">");
        text = LEGACY_CODE.matcher(text).replaceAll(result -> {
            String code = result.group(1).toLowerCase();
            String replacement = LEGACY_COLORS.get(code);
            return replacement != null ? replacement : LEGACY_FORMATS.getOrDefault(code, result.group());
        });

        // 仅转义不属于合法 MiniMessage 标签的裸 '<'，避免玩家文本中的尖括号被误解析
        Matcher tags = VALID_TAGS.matcher(text);
        StringBuilder safe = new StringBuilder(text.length());
        int last = 0;
        while (tags.find()) {
            appendEscaped(safe, text, last, tags.start());
            safe.append(tags.group());
            last = tags.end();
        }
        appendEscaped(safe, text, last, text.length());
        return safe.toString();
    }

    private static void appendEscaped(StringBuilder out, String text, int from, int to) {
        for (int i = from; i < to; i++) {
            char c = text.charAt(i);
            if (c == '<') out.append("\\<");
            else out.append(c);
        }
    }

    private static String expandHex(String hex) {
        if (hex.startsWith("#")) hex = hex.substring(1);
        if (hex.length() == 3) {
            return "" + hex.charAt(0) + hex.charAt(0) + hex.charAt(1) + hex.charAt(1) + hex.charAt(2) + hex.charAt(2);
        }
        return hex;
    }

    /** 逐字符线性插值，与原 CMIChatColor 渐变视觉保持一致。 */
    private static String expandGradient(String fromHex, String toHex, String body) {
        int from = Integer.parseInt(fromHex, 16);
        int to = Integer.parseInt(toHex, 16);
        int fr = (from >> 16) & 0xff, fg = (from >> 8) & 0xff, fb = from & 0xff;
        int tr = (to >> 16) & 0xff, tg = (to >> 8) & 0xff, tb = to & 0xff;
        int length = Math.max(body.length(), 2) - 1;
        StringBuilder out = new StringBuilder(body.length() * 12);
        for (int i = 0; i < body.length(); i++) {
            double p = length == 0 ? 0 : (i * 100.0) / length;
            int r = (int) Math.round(fr + (tr - fr) * p / 100.0);
            int g = (int) Math.round(fg + (tg - fg) * p / 100.0);
            int b = (int) Math.round(fb + (tb - fb) * p / 100.0);
            out.append(String.format("<#%02x%02x%02x>", r, g, b));
            char ch = body.charAt(i);
            out.append(ch);
            if (Character.isHighSurrogate(ch) && i + 1 < body.length()
                    && Character.isLowSurrogate(body.charAt(i + 1))) {
                out.append(body.charAt(++i));
            }
        }
        return out.toString();
    }

    /** 核心入口：把带旧/新颜色代码的文本解析为 Adventure Component。 */
    public static Component component(String text) {
        if (text == null) return Component.empty();
        try {
            return MINI_MESSAGE.deserialize(normalize(text));
        } catch (RuntimeException e) {
            // 兜底：极端畸形标签不应导致消息发送失败
            return Component.text(text);
        }
    }

    /** 多行文本按换行拼接为 Component。 */
    public static Component component(List<String> lines) {
        if (lines == null || lines.isEmpty()) return Component.empty();
        List<Component> components = new ArrayList<>(lines.size());
        for (String line : lines) components.add(component(line));
        return Component.join(JoinConfiguration.newlines(), components);
    }

    /** Slimefun/Bukkit String 边界：输出可正确显示的 §x 十六进制文本。 */
    public static String asLegacyString(String text) {
        if (text == null) return null;
        return SECTION_HEX.serialize(component(text));
    }

    public static List<String> asLegacyString(List<String> lines) {
        if (lines == null) return null;
        List<String> result = new ArrayList<>(lines.size());
        for (String line : lines) result.add(asLegacyString(line));
        return result;
    }

    public static String[] asLegacyString(String... lines) {
        if (lines == null) return null;
        return Arrays.stream(lines).map(ColorService::asLegacyString).toArray(String[]::new);
    }

    /** 去除所有颜色与格式代码，返回纯文本。 */
    public static String stripColor(String text) {
        if (text == null) return null;
        return PLAIN.serialize(component(text));
    }

    public static List<String> stripColor(List<String> lines) {
        if (lines == null) return null;
        List<String> result = new ArrayList<>(lines.size());
        for (String line : lines) result.add(stripColor(line));
        return result;
    }
}
