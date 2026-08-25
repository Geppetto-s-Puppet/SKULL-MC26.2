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
        // Vanilla's own reinforcement spawns do not go through checkSpawnRules, so the
        // opening window is asked again here rather than trusted to have been asked already.
        if (Grace.active(level)) {
            return false;
        }
        if (zombie.getRandom().nextDouble() >= SkullConfig.houndInsteadOfZombieChance) {
            return false;
        }
        ServerLevel server = level.getLevel();
        RandomSource random = zombie.getRandom();

        if (Crowding.full(level, zombie)) {
            return false;
        }

        // Wolves count in a different mob category from monsters, so the vanilla cap does
        // nothing to hold them back. Packs have to be limited here, or a few nights of
        // spawning fills the area with them and takes the tick budget with it. The count
        // comes off the shared census: this used to sweep a hundred-and-twenty-eight block
        // box, on the server thread, every time a zombie rolled the hound chance.
        int existing = dev.skull.hunt.Census.of(server).oursWithin(
                zombie.getX(), zombie.getY(), zombie.getZ(), SkullConfig.houndCapRadius);
        int room = SkullConfig.houndAreaCap - existing;
        if (room <= 0) {
            return false;
        }

        int wanted = SkullConfig.houndMinPack
                + random.nextInt(SkullConfig.houndMaxPack - SkullConfig.houndMinPack + 1);
        int size = Math.min(wanted, room);

        int spawned = 0;
        for (int i = 0; i < size; i++) {
            Wolf hound = EntityTypes.WOLF.create(server, EntitySpawnReason.NATURAL);
            if (hound == null) {
                break;
            }
            double spread = SkullConfig.houndPackSpread;
            hound.snapTo(zombie.getX() + (random.nextDouble() - 0.5D) * spread,
                    zombie.getY(),
                    zombie.getZ() + (random.nextDouble() - 0.5D) * spread,
                    random.nextFloat() * 360.0F, 0.0F);
            hound.finalizeSpawn(level, server.getCurrentDifficultyAt(hound.blockPosition()),
                    EntitySpawnReason.NATURAL, null);
            HoundSetup.applyStats(hound, level);
            server.addFreshEntity(hound);
            spawned++;
        }
        return spawned > 0;
    }

    public static void drawCompanions(Zombie origin, ServerLevelAccessor level,
                                      EntitySpawnReason reason) {
        if (!SkullConfig.enabled || !isUnprompted(reason) || Grace.active(level)) {
            return;
        }
        RandomSource random = origin.getRandom();
        ServerLevel server = level.getLevel();
        // Companions are summoned rather than spawned, which is what keeps them from
        // recursing -- and also what keeps them off the vanilla mob cap entirely. Something
        // has to hold the population down instead, and the local one is the number that
        // decides whether the server is playable.
        double headroom = Crowding.headroom(level, origin);
        if (headroom <= 0.0D) {
            return;
        }
        for (int draw = 0; draw < SkullConfig.companionDraws; draw++) {
            if (random.nextDouble() >= SkullConfig.companionChance * headroom) {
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
