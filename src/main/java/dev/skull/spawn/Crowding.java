package dev.skull.spawn;

import dev.skull.SkullConfig;
import dev.skull.hunt.Census;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ServerLevelAccessor;

/**
 * How many of ours are allowed to be in one place.
 *
 * <p>Vanilla limits hostile spawning with a global cap that scales with the number of loaded
 * chunks, which is a sound rule for vanilla and the wrong one here for two reasons. The
 * mod's companion draws spawn as {@code MOB_SUMMONED} and so are not counted against that
 * cap at all -- deliberately, or the first zombie of the night would recurse -- which means
 * the real population is a multiple of it. And the cap is global while the cost is local:
 * four players in four places have four times the chunk allowance, but the tick spends its
 * time wherever they actually are.
 *
 * <p>So the limit that matters is a local one, and it is asked of the shared census rather
 * than of the world, which makes it a handful of bucket lookups rather than a sweep. A place
 * that is already full simply stops accepting arrivals, and everywhere else is unaffected --
 * so a busy siege at one player does not starve the other three of anything.
 *
 * <p>This is a population limit, not a difficulty setting. It does not make the horde
 * smaller anywhere it is not already at the ceiling; it puts a ceiling on how bad the worst
 * place is allowed to get, which is the number that decides whether four people can play.
 *
 * <p>The ceiling itself is not a constant any more: it is the configured number scaled by
 * how full the moon is, a quarter at a time, so the fourth night carries four times the
 * population of the first. {@link Moon} owns that arithmetic; everything here simply asks
 * it what tonight's number is rather than reading the config directly.
 */
public final class Crowding {

    private Crowding() {
    }

    /**
     * @return true if there is already a full horde around this spot and nothing more should
     *         be added to it.
     */
    public static boolean full(ServerLevelAccessor access, Entity at) {
        if (!SkullConfig.enabled || SkullConfig.localCrowdCap <= 0 || access == null) {
            return false;
        }
        ServerLevel level = access.getLevel();
        if (level == null) {
            return false;
        }
        int nearby = Census.of(level).oursWithin(at.getX(), at.getY(), at.getZ(),
                SkullConfig.localCrowdRadius);
        return nearby >= Moon.crowdCap(level);
    }

    /**
     * How much of the companion draw is still affordable here, as a share.
     *
     * <p>Cutting off sharply at the cap makes a horde arrive at full strength and then stop
     * dead, which reads as the spawner breaking. Tapering the draws as the area fills means
     * the last arrivals thin out on their own, and the number settles rather than slamming
     * into a wall.
     */
    public static double headroom(ServerLevelAccessor access, Entity at) {
        if (!SkullConfig.enabled || SkullConfig.localCrowdCap <= 0 || access == null) {
            return 1.0D;
        }
        ServerLevel level = access.getLevel();
        if (level == null) {
            return 1.0D;
        }
        int nearby = Census.of(level).oursWithin(at.getX(), at.getY(), at.getZ(),
                SkullConfig.localCrowdRadius);
        int cap = Moon.crowdCap(level);
        double taper = cap * SkullConfig.localCrowdTaper;
        if (nearby <= taper) {
            return 1.0D;
        }
        double span = Math.max(1.0D, cap - taper);
        return Math.max(0.0D, 1.0D - (nearby - taper) / span);
    }
}
