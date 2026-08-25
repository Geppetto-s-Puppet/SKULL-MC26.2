package dev.skull.leech;

import dev.skull.SkullConfig;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.fish.Cod;
import net.minecraft.world.entity.animal.fish.Salmon;
import net.minecraft.world.entity.monster.zombie.Drowned;

/**
 * Salmon and cod are Leeches now. The ones that are not are nothing at all.
 *
 * <p>Turning every fish into a Leech sounded right and was not: fish shoal, they are among
 * the most numerous things in the game, and open water came out solid with faces. So a
 * share of them convert, and only while the area is not already full of Leeches.
 *
 * <p>The rest are removed rather than left swimming. Leaving them was the obvious reading
 * of "not every fish is a Leech" and the wrong one -- what the water is supposed to hold is
 * Leeches and nothing else, so an ordinary salmon in it is a survivor of a roll the player
 * never sees and reads as the replacement having failed.
 */
public final class FishReplacement {

    private FishReplacement() {
    }

    /** @return true if the entity was a fish and was dealt with, whichever way it went. */
    public static boolean convert(Entity entity, ServerLevel level) {
        if (!SkullConfig.enabled || !SkullConfig.leechEnabled) {
            return false;
        }
        if (!(entity instanceof Salmon) && !(entity instanceof Cod)) {
            return false;
        }
        // The removal is a permanent rule and goes on applying through the opening window;
        // it is only the Leech that is held back, because a Leech is a thing that hunts.
        if (!wanted(entity, level) || dev.skull.spawn.Grace.active(level)) {
            if (SkullConfig.removeVanillaFish) {
                entity.discard();
            }
            return true;
        }
        Drowned leech = EntityTypes.DROWNED.create(level, EntitySpawnReason.NATURAL);
        if (leech == null) {
            return true;
        }
        leech.snapTo(entity.getX(), entity.getY(), entity.getZ(), entity.getYRot(), 0.0F);
        LeechSetup.applyStats(leech);
        entity.discard();
        level.addFreshEntity(leech);
        return true;
    }

    private static boolean wanted(Entity fish, ServerLevel level) {
        if (fish.getRandom().nextDouble() >= SkullConfig.leechFromFishChance) {
            return false;
        }
        int nearby = level.getEntitiesOfClass(Drowned.class,
                fish.getBoundingBox().inflate(SkullConfig.leechCapRadius),
                LeechSetup::isLeech).size();
        return nearby < SkullConfig.leechAreaCap;
    }
}
