package me.ddggdd135.slimeae.utils;

import io.github.thebusybiscuit.slimefun4.libraries.paperlib.PaperLib;
import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import me.ddggdd135.slimeae.api.interfaces.IMEObject;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.AnaloguePowerable;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;

public class BlockUtils {
    public static void scheduleRedstoneUpdate(@Nonnull Block block, int power) {
        Bukkit.getScheduler().runTask(SlimeAEPlugin.getInstance(), () -> {
            BlockState blockState = PaperLib.getBlockState(block, false).getState();
            AnaloguePowerable analoguePowerable = (AnaloguePowerable) blockState.getBlockData();
            analoguePowerable.setPower(power);
            blockState.setBlockData(analoguePowerable);
            blockState.update(true);

            for (BlockFace blockFace : IMEObject.Valid_Faces) {
                Block target = block.getRelative(blockFace);
                PaperLib.getBlockState(target, false).getState().update(true);
            }
        });
    }

    public static void breakBlock(@Nonnull Block block, @Nonnull Player player) {
        BlockBreakEvent breakEvent = new BlockBreakEvent(block, player);
        Bukkit.getPluginManager().callEvent(breakEvent);
        if (!breakEvent.isCancelled()) {
            block.setType(Material.AIR);
        }
    }
}
