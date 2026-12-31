package me.ddggdd135.slimeae.api.items;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.MEStorageCellFilterData;
import me.ddggdd135.slimeae.api.MEStorageCellStorageData;
import me.ddggdd135.slimeae.api.database.v3.V3FilterController;
import me.ddggdd135.slimeae.api.database.v3.V3StorageCellController;
import me.ddggdd135.slimeae.core.NetworkInfo;
import me.ddggdd135.slimeae.core.slimefun.MEItemStorageCell;
import me.ddggdd135.slimeae.utils.ColorService;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

class CellLoadTest {
    enum Scenario { LARGE, FILTER_SQL, TEMPLATE, INVALID_SIZE, MISSING_CLASS, DISABLED, INVALIDATED, READY, BATCH_ERROR }

    @ParameterizedTest
    @EnumSource(Scenario.class)
    void publishesOnlyCompleteResultsAndUpdatesOnlyTheStatusLine(Scenario scenario) {
        UUID uuid = UUID.randomUUID();
        var scheduler = mock(BukkitScheduler.class);
        var plugin = mock(SlimeAEPlugin.class);
        var logger = mock(Logger.class);
        when(plugin.getLogger()).thenReturn(logger);
        when(plugin.isEnabled()).thenReturn(scenario != Scenario.DISABLED);
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        var stack = mock(ItemStack.class);
        var meta = mock(ItemMeta.class);
        when(stack.getItemMeta()).thenReturn(meta);
        when(stack.setItemMeta(meta)).thenReturn(true);
        Component original = Component.text("原物品").hoverEvent(Component.text("保留样式"));
        Component legacy = ColorService.component(MEStorageCellCache.OVERSIZE_LORE);
        Component error = ColorService.component("&c元件状态异常，请联系管理。");
        when(meta.lore()).thenReturn(switch (scenario) {
            case LARGE, INVALID_SIZE -> List.of(legacy, original);
            case READY -> List.of(error, original);
            default -> List.of(original);
        });

        var storage = mock(V3StorageCellController.class);
        var filters = mock(V3FilterController.class);
        var inventory = new MEStorageCellStorageData();
        inventory.setUuid(uuid);
        var filter = new MEStorageCellFilterData();
        filter.setUuid(uuid);
        when(storage.countCustomTemplates(uuid.toString())).thenReturn(2049);
        var template = new V3StorageCellController.UnresolvableTemplateException(uuid, 123);
        var sql = new IllegalStateException("filter query", new SQLException("connection lost"));
        var load = mock(V3StorageCellController.CellLoad.class);
        when(storage.beginLoad(uuid, 1024)).thenReturn(load);
        var batchError = new AssertionError("invalid item");
        if (scenario == Scenario.TEMPLATE) when(load.advance(128, 8_000_000)).thenThrow(template);
        else if (scenario == Scenario.BATCH_ERROR) when(load.advance(128, 8_000_000)).thenThrow(batchError);
        else if (scenario == Scenario.LARGE) {
            when(load.advance(128, 8_000_000)).thenReturn(false, true);
            when(load.processedRows()).thenReturn(128);
            when(load.totalRows()).thenReturn(2049);
        } else when(load.advance(128, 8_000_000)).thenReturn(true);
        when(load.result()).thenReturn(inventory);
        if (scenario == Scenario.FILTER_SQL) when(filters.loadDataByUuid(uuid)).thenThrow(sql);
        else when(filters.loadDataByUuid(uuid)).thenReturn(filter);

        try (var bukkit = mockStatic(Bukkit.class);
                var instance = mockStatic(SlimeAEPlugin.class);
                var cells = mockStatic(MEItemStorageCell.class);
                // NBT-API 的完整方法签名依赖服务端 authlib，仅替代物品 UUID 的读取。
                var cache = mockStatic(MEStorageCellCache.class, call ->
                        call.getMethod().getName().equals("uuidOf") ? uuid : call.callRealMethod())) {
            instance.when(SlimeAEPlugin::getInstance).thenReturn(plugin);
            instance.when(SlimeAEPlugin::getStorageCellStorageDataController).thenReturn(storage);
            instance.when(SlimeAEPlugin::getStorageCellFilterDataController).thenReturn(filters);
            bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
            var sizeError = new NoClassDefFoundError("unknown cell");
            if (scenario == Scenario.MISSING_CLASS) cells.when(() -> MEItemStorageCell.getSize(stack)).thenThrow(sizeError);
            else cells.when(() -> MEItemStorageCell.getSize(stack)).thenReturn(scenario == Scenario.INVALID_SIZE ? 0L : 1024L);
            cells.when(() -> MEItemStorageCell.isStorageCell(stack)).thenReturn(true);
            cells.when(() -> MEItemStorageCell.isCurrentServer(stack)).thenReturn(true);
            try (var config = mockStatic(NetworkInfo.class)) {
                config.when(NetworkInfo::getStorageLoadBatchSize).thenReturn(128);
                assertNull(MEStorageCellCache.preloadAsync(stack));
                if (scenario == Scenario.INVALID_SIZE || scenario == Scenario.MISSING_CLASS || scenario == Scenario.DISABLED) {
                    verifyNoInteractions(scheduler, storage, filters);
                    assertFalse(MEStorageCellCache.isOversized(stack));
                    assertNull(MEStorageCellCache.getMEStorageCellCache(uuid));
                    assertTrue(MEStorageCellCache.describeLoad(uuid).contains("异步名额=0/2"));
                    if (scenario == Scenario.MISSING_CLASS) {
                        verify(logger).log(eq(Level.WARNING), contains("识别元件类型和容量 (NoClassDefFoundError)"), same(sizeError));
                        assertTrue(MEStorageCellCache.syncLoadLore(stack, false));
                    } else if (scenario == Scenario.INVALID_SIZE) {
                        assertTrue(MEStorageCellCache.syncLoadLore(stack, false));
                        verify(meta).lore(List.of(error, original));
                        verify(logger).log(eq(Level.WARNING), contains("容量无效，容量=0"), isNull(Throwable.class));
                        assertTrue(MEStorageCellCache.describeLoad(uuid).contains("容量无效"));
                    } else {
                        assertFalse(MEStorageCellCache.syncLoadLore(stack, false));
                        verifyNoInteractions(logger);
                    }
                    return;
                }
                var task = ArgumentCaptor.forClass(Runnable.class);
                verify(scheduler).runTaskAsynchronously(same(plugin), task.capture());
                verifyNoInteractions(storage, filters);
                if (scenario == Scenario.LARGE) {
                    assertTrue(MEStorageCellCache.syncLoadLore(stack, false));
                    verify(meta).lore(List.of(original));
                    when(meta.lore()).thenReturn(List.of(original));
                }
                assertFalse(MEStorageCellCache.syncLoadLore(stack, false));
                task.getValue().run();
                if (scenario == Scenario.LARGE) {
                    verify(scheduler, never()).runTask(same(plugin), any(Runnable.class));
                    verify(filters).loadDataByUuid(uuid);
                    verify(load, never()).result();
                    assertNull(MEStorageCellCache.getMEStorageCellCache(uuid));
                    assertTrue(MEStorageCellCache.describeLoad(uuid).contains("进度=128/2049"));
                    assertFalse(MEStorageCellCache.syncLoadLore(stack, false));
                    verify(scheduler, times(2)).runTaskAsynchronously(same(plugin), task.capture());
                    task.getValue().run();
                    verify(storage).beginLoad(uuid, 1024);
                    verify(load, times(2)).advance(128, 8_000_000);
                }
                verify(filters).loadDataByUuid(uuid);
                verify(scheduler).runTask(same(plugin), task.capture());
                assertTrue(MEStorageCellCache.describeLoad(uuid).contains("等待主线程发布"));
                assertFalse(MEStorageCellCache.syncLoadLore(stack, false));
                verify(stack, times(scenario == Scenario.LARGE ? 1 : 0)).setItemMeta(any());
                if (scenario == Scenario.INVALIDATED) MEStorageCellCache.clearCache(uuid);
                task.getValue().run();
                assertFalse(MEStorageCellCache.isLoadPending(uuid));
                assertTrue(MEStorageCellCache.describeLoad(uuid).contains("异步名额=0/2"));

                if (scenario == Scenario.INVALIDATED) {
                    assertFalse(MEStorageCellCache.syncLoadLore(stack, false));
                    assertFalse(MEStorageCellCache.isOversized(stack));
                    verifyNoInteractions(logger);
                    return;
                }
                if (scenario == Scenario.READY || scenario == Scenario.LARGE) {
                    assertSame(inventory, MEStorageCellCache.getMEStorageCellCache(uuid).getStorageData());
                    assertSame(filter, MEStorageCellCache.getMEStorageCellCache(uuid).getFilterData());
                    assertFalse(MEStorageCellCache.isOversized(stack));
                    verify(storage, never()).countCustomTemplates(anyString());
                    verifyNoInteractions(logger);
                } else {
                    assertNull(MEStorageCellCache.getMEStorageCellCache(uuid));
                    assertTrue(MEStorageCellCache.syncLoadLore(stack, false));
                    verify(meta).lore(List.of(error, original));
                    when(meta.lore()).thenReturn(List.of(error, original));
                    assertFalse(MEStorageCellCache.syncLoadLore(stack, false));
                    if (scenario == Scenario.TEMPLATE) {
                        verify(load, never()).result();
                        verify(logger).log(eq(Level.SEVERE), contains("tpl_id=123"), same(template));
                        MEStorageCellCache.logViewFailure(uuid, 53);
                        MEStorageCellCache.logViewFailure(uuid, 58);
                        verify(logger).warning(argThat((String line) -> line.contains(uuid.toString())
                                && line.contains("等待=53ms") && line.contains("CUSTOM=2049")));
                        verifyNoMoreInteractions(logger);
                    } else if (scenario == Scenario.BATCH_ERROR) {
                        verify(load, never()).result();
                        verify(logger).log(eq(Level.WARNING), contains("分批解析模板 (AssertionError)"), same(batchError));
                    } else {
                        verifyNoInteractions(storage, load);
                        verify(logger).log(eq(Level.WARNING), contains("读取过滤器 (SQLException)"), same(sql));
                    }
                }
                assertEquals(scenario != Scenario.LARGE, MEStorageCellCache.syncLoadLore(stack, true));
                verify(meta).lore(List.of(original));
                when(meta.lore()).thenReturn(List.of(original));
                assertFalse(MEStorageCellCache.syncLoadLore(stack, true));
            }
        } finally {
            MEStorageCellCache.clearCache(uuid);
        }
    }
}
