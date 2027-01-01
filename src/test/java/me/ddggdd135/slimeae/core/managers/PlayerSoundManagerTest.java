package me.ddggdd135.slimeae.core.managers;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/** 玩家下单完成音效 ID 与参数解析回归测试。 */
class PlayerSoundManagerTest {
    @Test
    void normalizeSoundIdHandlesNamespacesAndRejectsInvalid() {
        assertEquals("minecraft:entity.player.levelup",
                PlayerSoundManager.normalizeSoundId("Entity.Player.LevelUp"));
        assertEquals("minecraft:entity.player.levelup",
                PlayerSoundManager.normalizeSoundId("  entity.player.levelup  "));
        assertEquals("my_pack:custom.ding", PlayerSoundManager.normalizeSoundId("My_Pack:Custom.Ding"));
        assertEquals("my_pack:folder/ding", PlayerSoundManager.normalizeSoundId("my_pack:folder/ding"));
        assertNull(PlayerSoundManager.normalizeSoundId("reset"));
        assertNull(PlayerSoundManager.normalizeSoundId("none"));
        assertNull(PlayerSoundManager.normalizeSoundId("a:b:c"));
        assertNull(PlayerSoundManager.normalizeSoundId("bad id"));
        assertNull(PlayerSoundManager.normalizeSoundId(":path"));
    }

    @Test
    void parseSupportsResetNoneAndCustomVolumePitch() {
        var def = PlayerSoundManager.parse("reset", "2.0", "0.5");
        assertTrue(def.isDefault());
        assertEquals(PlayerSoundManager.DEFAULT_SOUND, def.sound());
        assertEquals(1.0f, def.volume());
        assertEquals(1.0f, def.pitch());

        var off = PlayerSoundManager.parse("NONE", null, null);
        assertTrue(off.isDisabled());

        var custom = PlayerSoundManager.parse("my_pack:custom.ding", "0.75", "1.25");
        assertEquals("my_pack:custom.ding", custom.sound());
        assertEquals(0.75f, custom.volume());
        assertEquals(1.25f, custom.pitch());
        assertFalse(custom.isDefault());
    }

    @Test
    void parseRejectsOutOfRangeOrNonNumericNumbers() {
        assertThrows(IllegalArgumentException.class, () -> PlayerSoundManager.parse("entity.player.levelup", "-1", null));
        assertThrows(IllegalArgumentException.class, () -> PlayerSoundManager.parse("entity.player.levelup", "11", null));
        assertThrows(IllegalArgumentException.class, () -> PlayerSoundManager.parse("entity.player.levelup", "abc", null));
        assertThrows(IllegalArgumentException.class, () -> PlayerSoundManager.parse("entity.player.levelup", "1", "0.05"));
        assertThrows(IllegalArgumentException.class, () -> PlayerSoundManager.parse("entity.player.levelup", "1", "NaN"));
        assertThrows(IllegalArgumentException.class, () -> PlayerSoundManager.parse("bad id", null, null));
    }
}
