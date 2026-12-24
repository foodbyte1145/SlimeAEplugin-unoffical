package me.ddggdd135.slimeae.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ColorServiceTest {

    @Test
    void parsesHexAndLegacyColorsViaAdventure() {
        assertEquals("§c测试", ColorService.asLegacyString("<#ff5555>测试"));
        assertEquals("§x§3§3§6§6§f§f测试", ColorService.asLegacyString("<#3366ff>测试"));
        assertEquals("§eUUID: 123 §c红", ColorService.asLegacyString("&eUUID: 123 &c红"));
        assertEquals("§x§e§e§d§c§8§2金", ColorService.asLegacyString("&#EEDC82金"));
        assertEquals("§x§7§6§d§7§e§a天空", ColorService.asLegacyString("{#Sky_Blue}天空"));
        assertEquals("§x§7§6§d§7§e§a天空", ColorService.asLegacyString("§x§7§6§d§7§e§a天空"));
    }

    @Test
    void expandsGradientIntoPerCharacterHex() {
        String result = ColorService.asLegacyString("{#ff0000>}AB{#0000ff<}");
        assertEquals("§x§f§f§0§0§0§0A§x§0§0§0§0§f§fB", result);
        assertEquals("测试 绿色", ColorService.stripColor("{#3366ff>}测试{#33ccf3<} &a绿色"));
    }

    @Test
    void preservesBareAngleBracketsAndStripsColors() {
        assertEquals("a < b > c", ColorService.asLegacyString("a < b > c"));
        assertEquals("a < b > c", ColorService.stripColor("&ca < b > &fc"));
    }
}
