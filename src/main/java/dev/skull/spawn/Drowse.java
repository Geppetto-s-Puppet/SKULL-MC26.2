package dev.skull.spawn;

import dev.skull.SkullConfig;
import dev.skull.hunt.Census;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;

/**
 * How often a creature is worth thinking about, by how close it is to the action.
 *
 * <p>The population caps decide how many arrive and the cull decides when they leave. This
 * is the large middle they both miss: a few hundred creatures thirty to a hundred blocks
 * out, converging on a player through a row of buildings. Too close to remove -- taking away
 * something a player can walk over to is worse than carrying it -- and far too many to keep
 * paying full price for.
 *
 * <p>They are ticked less often rather than less well. A creature on a stride of four runs
 * its whole ordinary brain, unchanged, one tick in four: the same goals, the same targeting,
 * the same navigation, at a quarter of the resolution. Nothing about its behaviour is
 * different, only how finely it is sampled -- which matters, because the alternative of
 * swapping in a simpler brain for distant creatures means two behaviours that have to agree
 * at the boundary, and every disagreement is a creature that acts differently depending on
 * where you happen to be standing.
 *
 * <p>It also costs less than it sounds like it should. Skipping the brain does not stop the
 * creature: movement is applied from inputs the move control set last time it ran, so a
 * throttled mob coasts in the direction it was already going and simply steers less often.
 * At four ticks and four blocks a second that is six-tenths of a block of drift between
 * decisions.
 *
 * <p>The first version of this only throttled creatures with <em>nothing to hunt</em>, which
 * sounded careful and was nearly useless: it saved nine per cent, because a zombie's follow
 * range runs to ninety-six blocks and so almost every one of those hundreds already had the
 * player as a target. The expensive creatures were exactly the ones being excluded. Distance
 * from the action is the honest measure, and a victim is the action wherever it is standing.
 */
public final class Drowse {

    private Drowse() {
    }

    /**
     * How many ticks apart this creature's decisions should be: 1 for everything near the
     * fighting, more the further out it is.
     */
    public static int strideFor(Mob mob) {
        if (!SkullConfig.enabled || !SkullConfig.drowseEnabled || !SkullMob.isOurs(mob)) {
            return 1;
        }
        double away = distanceSqrToAction(mob);
        double near = SkullConfig.drowseNearDistance;
        if (away <= near * near) {
            return 1;
        }
        double far = SkullConfig.drowseFarDistance;
        return away <= far * far
                ? Math.max(1, SkullConfig.drowseMidStride)
                : Math.max(1, SkullConfig.drowseFarStride);
    }

    /** @return true when this creature should skip the expensive half of this particular tick. */
    public static boolean skipThisTick(Mob mob) {
        int stride = strideFor(mob);
        if (stride <= 1) {
            return false;
        }
        // Phased by entity id, so a hundred throttled creatures do not all wake on the same
        // tick and hand back the spike this exists to remove.
        return (mob.level().getGameTime() + mob.getId()) % stride != 0L;
    }

    /**
     * Distance to the nearest thing worth being sharp for.
     *
     * <p>Three sources, and all three earn their place.
     *
     * <p><b>Its own victim</b>, first and cheapest. Anything at grips with something is doing
     * the interesting thing, wherever it happens to be, and this is the only source that is
     * exactly current. Leaving it out was a real bug and not a subtle one: a Dragger casts
     * its line from within thirty-two blocks, the line flies a fixed number of <em>goal
     * ticks</em>, and a Dragger throttled to one tick in sixteen fired a hook that crawled
     * across the gap in slow motion. Anything that counts its own ticks breaks the same way,
     * and being near what you are fighting is the condition that stops it.
     *
     * <p><b>Players</b>, because that is where someone is watching and where a stutter would
     * be seen. <b>Everything being hunted</b>, because that is where the fighting is even if
     * no individual creature has noticed yet -- and on a test server with nobody logged in it
     * is the only source there is.
     */
    private static double distanceSqrToAction(Mob mob) {
        double best = Double.MAX_VALUE;
        if (mob.getTarget() != null && mob.getTarget().isAlive()) {
            best = mob.distanceToSqr(mob.getTarget());
        }
        for (Player player : mob.level().players()) {
            if (!player.isSpectator()) {
                best = Math.min(best, player.distanceToSqr(mob));
            }
        }
        if (mob.level() instanceof ServerLevel level) {
            for (Census.Hunted hunted : Census.of(level).hunted().values()) {
                best = Math.min(best, hunted.entity().distanceToSqr(mob));
            }
        }
        return best;
    }
}
