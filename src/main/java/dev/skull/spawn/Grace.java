package dev.skull.spawn;

import dev.skull.SkullConfig;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.level.LevelAccessor;

/**
 * The first twenty minutes of a world, in which none of this arrives yet.
 *
 * <p>A new world starts a player with nothing, in the open, in a mod where the ordinary
 * night is a siege and death is final. The opening minutes are not difficulty, they are a
 * coin toss, and losing them teaches nothing -- so nothing of ours spawns for the first day.
 * Twenty minutes is exactly one Minecraft day, which is long enough to have a hole in a hill
 * and a door on it and short enough that the first real night is still the first night.
 *
 * <p>What it holds back is <em>hostile arrivals</em>, and only unprompted ones. Nothing
 * hostile spawns on its own anywhere: not the mod's creatures, not the vanilla monsters the
 * mod would normally be replacing, not a Hound and not a Leech. Twenty minutes of quiet, not
 * twenty minutes of vanilla.
 *
 * <p>Everything the mod does <em>other</em> than spawning is untouched by it, deliberately.
 * The squid suppression, the removal of ordinary fish, the refusal of every non-zombie
 * hostile -- those are permanent rules and they go on applying through the window, so it
 * cannot be used as a way to see what the world looks like without them. Commands, spawn
 * eggs and spawners all still work, everything already in the world goes on behaving exactly
 * as it does, and the culling and despawning run untouched.
 *
 * <p>Measured in game time, which is the count of ticks the world has actually run, and
 * deliberately not in the day count the way {@link Moon} is. This window is about the player
 * having had twenty minutes, so {@code /time set} must not be able to skip it and a server
 * that spends the night switched off must not come back having served it.
 */
public final class Grace {

    private Grace() {
    }

    /** @return true while the world is still inside its opening window. */
    public static boolean active(LevelAccessor level) {
        if (!SkullConfig.enabled || SkullConfig.spawnGraceTicks <= 0 || level == null) {
            return false;
        }
        return level.getGameTime() < SkullConfig.spawnGraceTicks;
    }

    /** Ticks left of it, for the debug readout. */
    public static long remaining(LevelAccessor level) {
        return Math.max(0L, SkullConfig.spawnGraceTicks - level.getGameTime());
    }

    /**
     * @return true if this creature is something hostile turning up on its own during the
     *         window, and so should not be allowed to.
     */
    public static boolean refuses(Object mob, LevelAccessor level, EntitySpawnReason reason) {
        return active(level) && isUnprompted(reason) && isHostileArrival(mob);
    }

    /**
     * Anything that would come looking for the player.
     *
     * <p>Every hostile, which covers both the mod's own zombies and the vanilla monsters
     * that the rest of the policy would be refusing anyway -- asked here as well so the
     * window means the same thing in the Nether as it does at the spawn point, and so it
     * still means it if the hostiles-only rule is ever turned off.
     *
     * <p>And every wolf, which is not hostile and is not vanilla's problem: an untamed wolf
     * is a Hound the moment it loads, with no mark on it to undo that afterwards, so the
     * only place to stop a Hound is to stop the wolf.
     *
     * <p>The Leech is not here. It is made out of a fish rather than spawned, so it is held
     * back at the conversion in {@link dev.skull.leech.FishReplacement} instead.
     */
    private static boolean isHostileArrival(Object mob) {
        return mob instanceof Enemy || mob instanceof Zombie || mob instanceof Wolf;
    }

    private static boolean isUnprompted(EntitySpawnReason reason) {
        return reason == EntitySpawnReason.NATURAL
                || reason == EntitySpawnReason.CHUNK_GENERATION
                || reason == EntitySpawnReason.REINFORCEMENT;
    }
}
