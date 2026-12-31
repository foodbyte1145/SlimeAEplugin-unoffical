package me.ddggdd135.slimeae.core.slimefun;

import static org.mockito.Mockito.*;

import com.xzavier0722.mc.plugin.slimefun4.storage.controller.SlimefunBlockData;
import com.xzavier0722.mc.plugin.slimefun4.storage.util.StorageCacheUtils;
import io.github.thebusybiscuit.slimefun4.libraries.paperlib.PaperLib;
import io.github.thebusybiscuit.slimefun4.libraries.paperlib.features.blockstatesnapshot.BlockStateSnapshotResult;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.core.NetworkData;
import me.ddggdd135.slimeae.core.slimefun.cards.RedstoneCard;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.AnaloguePowerable;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

class RedstoneUpdateTest {
    @ParameterizedTest
    @ValueSource(ints = {0, 15})
    void schedulesPowerChangeThenRefreshesSelfAndSixNeighbors(int power) {
        BukkitScheduler scheduler = mock(BukkitScheduler.class);
        Block block = mock(Block.class);
        Block neighbor = mock(Block.class);
        Location location = new Location(null, 0, 0, 0);
        when(block.getLocation()).thenReturn(location);
        when(block.getRelative(any(BlockFace.class))).thenReturn(neighbor);
        when(block.getRelative(BlockFace.SELF)).thenReturn(block);
        BlockState state = mock(BlockState.class);
        BlockState adjacent = mock(BlockState.class);
        AnaloguePowerable signal = mock(AnaloguePowerable.class);
        when(state.getBlockData()).thenReturn(signal);

        try (var bukkit = mockStatic(Bukkit.class);
                var plugin = mockStatic(SlimeAEPlugin.class);
                var cache = mockStatic(StorageCacheUtils.class)) {
            bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
            bukkit.when(Bukkit::getVersion).thenReturn("Paper (MC: 1.20.1)");
            SlimeAEPlugin instance = mock(SlimeAEPlugin.class);
            plugin.when(SlimeAEPlugin::getInstance).thenReturn(instance);
            if (power == 0) {
                plugin.when(SlimeAEPlugin::getNetworkData).thenReturn(mock(NetworkData.class));
                cache.when(() -> StorageCacheUtils.getMenu(location)).thenReturn(mock(BlockMenu.class));
                MELevelEmitter emitter = mock(MELevelEmitter.class, CALLS_REAL_METHODS);
                emitter.tickOnMainThread(block, emitter, mock(SlimefunBlockData.class));
            } else {
                MEInterface holder = mock(MEInterface.class);
                when(holder.getItemSlots()).thenReturn(new int[0]);
                mock(RedstoneCard.class, CALLS_REAL_METHODS).onTick(block, holder, mock(SlimefunBlockData.class));
            }
            var task = ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).runTask(same(instance), task.capture());
            verify(block, never()).getRelative(any(BlockFace.class));
            try (var paper = mockStatic(PaperLib.class)) {
                paper.when(() -> PaperLib.getBlockState(block, false))
                        .thenReturn(new BlockStateSnapshotResult(false, state));
                paper.when(() -> PaperLib.getBlockState(neighbor, false))
                        .thenReturn(new BlockStateSnapshotResult(false, adjacent));
                task.getValue().run();
            }
            var order = inOrder(signal, state);
            order.verify(signal).setPower(power);
            order.verify(state).setBlockData(signal);
            verify(state, times(2)).update(true);
            verify(adjacent, times(6)).update(true);
            for (BlockFace face : new BlockFace[] {BlockFace.SELF, BlockFace.NORTH, BlockFace.SOUTH,
                    BlockFace.WEST, BlockFace.EAST, BlockFace.UP, BlockFace.DOWN}) {
                verify(block).getRelative(face);
            }
        }
    }
}
