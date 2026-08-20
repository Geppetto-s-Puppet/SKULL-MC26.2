package dev.skull.spawn;

import dev.skull.SkullConfig;
import dev.skull.hound.HoundSetup;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.level.ServerLevelAccessor;

/**
 * Thickens the population, and turns a share of it into Hounds.
 *
 * <p>Both jobs hang off a zombie finishing its spawn, and both are careful about the
 * reason they came in on. A companion is spawned as MOB_SUMMONED rather than NATURAL, so
 * when its own spawn completes it does not qualify to draw companions in turn -- otherwise
 * the very first zombie of the night would spawn until the server gave up.
 */
public final class Reinforcements {

    private Reinforcements() {
    }

    /** @return true if the zombie was replaced and should be discarded by the caller. */
    public static boolean replaceWithHound(Zombie zombie, ServerLevelAccessor level,
                                           EntitySpawnReason reason) {
        if (!SkullConfig.enabled || !SkullConfig.houndsReplaceWolves || !isUnprompted(reason)) {
            return false;
        }
        if (zombie.getRandom().nextDouble() >= SkullConfig.houndInsteadOfZombieChance) {
            return false;
        }
        Wolf hound = EntityTypes.WOLF.create(zombie.level(), EntitySpawnReason.NATURAL);
        if (hound == null) {
            return false;
        }
        hound.snapTo(zombie.getX(), zombie.getY(), zombie.getZ(), zombie.getYRot(), 0.0F);
        hound.finalizeSpawn(level, level.getLevel().getCurrentDifficultyAt(hound.blockPosition()),
                EntitySpawnReason.NATURAL, null);
        HoundSetup.apply(hound, level);
        level.addFreshEntity(hound);
        return true;
    }

    public static void drawCompanions(Zombie origin, ServerLevelAccessor level,
                                      EntitySpawnReason reason) {
        if (!SkullConfig.enabled || !isUnprompted(reason)) {
            return;
        }
        RandomSource random = origin.getRandom();
        ServerLevel server = level.getLevel();
        for (int draw = 0; draw < SkullConfig.companionDraws; draw++) {
            if (random.nextDouble() >= SkullConfig.companionChance) {
                continue;
            }
            Zombie companion = EntityTypes.ZOMBIE.create(server, EntitySpawnReason.MOB_SUMMONED);
            if (companion == null) {
                return;
            }
            BlockPos at = origin.blockPosition().offset(
                    random.nextInt(3) - 1, 0, random.nextInt(3) - 1);
            companion.snapTo(at.getX() + 0.5D, at.getY(), at.getZ() + 0.5D,
                    random.nextFloat() * 360.0F, 0.0F);
            // MOB_SUMMONED, so this one is not eligible to draw companions of its own.
            companion.finalizeSpawn(level, server.getCurrentDifficultyAt(at),
                    EntitySpawnReason.MOB_SUMMONED, null);
            server.addFreshEntity(companion);
        }
    }

    private static boolean isUnprompted(EntitySpawnReason reason) {
        return reason == EntitySpawnReason.NATURAL || reason == EntitySpawnReason.CHUNK_GENERATION;
    }
}
