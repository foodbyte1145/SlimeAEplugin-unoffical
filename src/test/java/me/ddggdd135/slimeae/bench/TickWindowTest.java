package me.ddggdd135.slimeae.bench;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.Test;

class TickWindowTest {
    @Test
    void paperCanReadTheStandaloneProbeDescriptor() throws Exception {
        try (var input = Files.newInputStream(Path.of("tools/performance/tick-probe/plugin.yml"))) {
            var descriptor = new PluginDescriptionFile(input);
            assertEquals(TickProbe.class.getName(), descriptor.getMain());
            assertEquals("slimeaetickprobe.run", descriptor.getCommands().get("aetickprobe").get("permission"));
        }
    }

    @Test
    void reportsNearestRanksAndStrictThresholdsOverAllTicks() {
        var window = new TickWindow();
        assertEquals("无完整 tick", window.summary());
        for (int i = 101; i > 0; i--) assertFalse(window.record(i));
        assertEquals("ticks=101 MSPT P50=51.000 P95=96.000 P99=100.000 max=101.000 >50ms=51 >100ms=1",
                window.summary());
    }

    @Test
    void stopsAtCapacityAndPreservesFractionalMilliseconds() {
        var window = new TickWindow();
        for (int i = 0; i < 23_999; i++) assertFalse(window.record(1.2345));
        assertTrue(window.record(50.001));
        assertEquals("ticks=24000 MSPT P50=1.235 P95=1.235 P99=1.235 max=50.001 >50ms=1 >100ms=0",
                window.summary());
    }
}
