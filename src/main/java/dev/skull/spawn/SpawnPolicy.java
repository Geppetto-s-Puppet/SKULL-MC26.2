package dev.skull.spawn;

import dev.skull.SkullConfig;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.ServerLevelAccessor;

/**
 * The overworld belongs to the zombies: nothing else hostile turns up there on its own.
 *
 * <p>The decision lives here rather than in a mixin because it has to be asked at two
 * different points in the hierarchy. {@code PathfinderMob} overrides
 * {@code checkSpawnRules} and does not call super, so an injection on {@code Mob} alone is
 * never reached by skeletons, creepers, spiders or witches -- every hostile that walks.
 * The {@code Mob} hook still matters for the ones that do not, such as slimes and ghasts.
 *
 * <p>Two deliberate limits: the Nether and the End are untouched, and only unprompted
 * spawning is refused. Commands, spawn eggs and placed spawners all still work.
 */
public final class SpawnPolicy {

    private SpawnPolicy() {
    }

    public static boolean shouldRefuse(Object mob, LevelAccessor level, EntitySpawnReason reason) {
        if (!SkullConfig.enabled || !SkullConfig.hostileZombiesOnly) {
            return false;
        }
        // Squid are the exception among harmless things: a Dragger comes with one already
        // fitted, and every loose one in the world is a second squid the player has to tell
        // apart from that at a glance. So none of them arrive on their own.
        if (mob instanceof net.minecraft.world.entity.animal.squid.Squid) {
            return SkullConfig.suppressSquidSpawns && isOverworld(level)
                    && (reason == EntitySpawnReason.NATURAL
                        || reason == EntitySpawnReason.CHUNK_GENERATION);
        }
        if (!(mob instanceof Enemy) || mob instanceof Zombie) {
            return false;
        }
        if (!isOverworld(level)) {
            return false;
        }
        return reason == EntitySpawnReason.NATURAL
                || reason == EntitySpawnReason.CHUNK_GENERATION
                || reason == EntitySpawnReason.PATROL
                || reason == EntitySpawnReason.REINFORCEMENT;
    }

    private static boolean isOverworld(LevelAccessor level) {
        if (level instanceof ServerLevelAccessor accessor) {
            return accessor.getLevel().dimension() == Level.OVERWORLD;
        }
        return level instanceof Level plain && plain.dimension() == Level.OVERWORLD;
    }
}
