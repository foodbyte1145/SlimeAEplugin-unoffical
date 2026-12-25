package me.ddggdd135.slimeae.utils;

import javax.annotation.Nonnull;
import me.ddggdd135.slimeae.SlimeAEPlugin;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Player;

/** 参考网络扩展 QuantumManager：从玩家视线向目标方块画粒子线并高亮方块，重复若干次。 */
public final class ParticleGuide {
    private static final double[] CUBE_X = {0, 1, 0, 0, 1, 1, 0, 1};
    private static final double[] CUBE_Y = {0, 0, 1, 0, 1, 0, 1, 1};
    private static final double[] CUBE_Z = {0, 0, 0, 1, 0, 1, 1, 1};

    private ParticleGuide() {}

    public static void show(@Nonnull Player player, @Nonnull Location target) {
        for (int i = 0; i < 10; i++) {
            Bukkit.getScheduler().runTaskLater(SlimeAEPlugin.getInstance(), () -> {
                if (!player.isOnline()) return;
                Location from = player.getEyeLocation().clone().add(0D, -0.5D, 0D);
                World world = from.getWorld();
                if (world == null || target.getWorld() != world) return;
                Location to = target.clone().add(0.5D, 0.5D, 0.5D);
                drawParticleLine(world, from, to);
                drawHighlightCube(world, target);
            }, 20L * i);
        }
    }

    private static void drawParticleLine(World world, Location from, Location to) {
        double distance = from.distance(to);
        int count = Math.max(1, (int) (distance * 4));
        for (int i = 0; i <= count; i++) {
            double t = i / (double) count;
            world.spawnParticle(
                    Particle.WAX_OFF,
                    from.getX() + (to.getX() - from.getX()) * t,
                    from.getY() + (to.getY() - from.getY()) * t,
                    from.getZ() + (to.getZ() - from.getZ()) * t,
                    1, 0, 0, 0, 0);
        }
    }

    private static void drawHighlightCube(World world, Location target) {
        int x = target.getBlockX();
        int y = target.getBlockY();
        int z = target.getBlockZ();
        for (int i = 0; i < CUBE_X.length; i++) {
            world.spawnParticle(Particle.WAX_ON, x + CUBE_X[i], y + CUBE_Y[i], z + CUBE_Z[i], 1, 0, 0, 0, 0);
        }
    }
}
