package dev.skull.gpu;

import dev.skull.SkullConfig;
import dev.skull.spawn.SkullMob;
import dev.skull.variant.SkullVariant;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.zombie.Drowned;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.level.pathfinder.Path;

import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The one decision: does this particular request go to the field, or to A*?
 *
 * <p>Not every search should. The field is a chase field -- it is solved towards whatever is
 * being hunted and nothing else -- so a mob heading for a chest, a post or a patch of water
 * is asking a question the field cannot answer, and gets the CPU. Four more cases stay on
 * the CPU on purpose:
 *
 * <ul>
 *   <li><b>Close in.</b> Inside a dozen blocks the search is small and cheap, and it is
 *       also where the field's age shows: it is at most a second old, and a second is a
 *       long time when the player is dodging round a pillar. The GPU wins the long searches,
 *       which are the expensive ones and the ones a horde is mostly doing; the CPU keeps the
 *       short ones, which are the accurate ones.</li>
 *   <li><b>Climbers and Flankers.</b> A Climber navigates a graph with walls and ceilings in
 *       it, and a Flanker deliberately wants a different cost function -- cells the player
 *       can see are expensive to it and free to everything else. Feeding either of them the
 *       ground field would quietly delete the behaviour they exist for.</li>
 *   <li><b>Leeches.</b> A Drowned navigates in three dimensions through water. A ground
 *       field has no notion of swimming at all, so handing one to a Leech in a lake is not a
 *       worse route, it is a wrong one.</li>
 *   <li><b>Anything the individual cannot walk.</b> Handled a step later, in
 *       {@link GpuPath}, which checks every step of the route against the creature about to
 *       take it and refuses the whole thing rather than hand out a route that ends at a
 *       ledge.</li>
 * </ul>
 */
public final class FlowRouting {

    /**
     * Why a request did not get a field route.
     *
     * <p>Counted rather than reasoned about, because reasoning about it was wrong twice: the
     * field spent two load tests serving almost nothing while every explanation offered for
     * it was plausible and none was correct. A tally of first causes says which guard is
     * actually eating the requests, and it costs one array increment.
     */
    public enum Outcome {
        SERVED,
        /** A breed that keeps its own search: Climber, Flanker, Leech. */
        WRONG_BREED,
        /** Nothing to chase, so nothing the chase field can answer. */
        NO_QUARRY,
        /** Close enough that A* is both cheap and more accurate. */
        TOO_CLOSE,
        /** The request is for somewhere other than the victim -- a post, a ring slot. */
        NOT_THE_QUARRY,
        /** No field covers where this mob is standing, or the nearest has gone stale. */
        NO_FIELD,
        /** A field covers it, but was not solved towards what this mob is chasing. */
        WRONG_FIELD,
        /** The field had a route, but this individual cannot make one of its steps. */
        UNWALKABLE;

        static final Outcome[] ALL = values();
    }

    private static final AtomicLong[] TALLY = new AtomicLong[Outcome.ALL.length];

    static {
        for (int i = 0; i < TALLY.length; i++) {
            TALLY[i] = new AtomicLong();
        }
    }

    private FlowRouting() {
    }

    private static Path tally(Outcome outcome, Path path) {
        TALLY[outcome.ordinal()].incrementAndGet();
        return path;
    }

    public static Path route(Mob mob, Set<BlockPos> goals, int accuracy) {
        if (!SkullConfig.enabled || !SkullConfig.gpu || goals.isEmpty()) {
            return null;
        }
        if (!(mob.level() instanceof ServerLevel level) || !SkullMob.isOurs(mob)) {
            return null;
        }
        FlowField.Gait gait = gaitOf(mob);
        if (gait == null) {
            return tally(Outcome.WRONG_BREED, null);
        }

        // The field is a chase field and nothing else. A mob with no victim is going
        // somewhere of its own -- a post, a chest, water, a stroll -- and the only honest
        // answer the field has for that is none.
        LivingEntity quarry = mob.getTarget();
        if (quarry == null || !quarry.isAlive()) {
            return tally(Outcome.NO_QUARRY, null);
        }

        BlockPos at = mob.blockPosition();
        double near = SkullConfig.gpuNearRange * SkullConfig.gpuNearRange;
        BlockPos quarryAt = quarry.blockPosition();
        BlockPos goal = null;
        for (BlockPos candidate : goals) {
            if (at.distSqr(candidate) < near) {
                return tally(Outcome.TOO_CLOSE, null);
            }
            // ...and the goal has to be that victim. A Hound circling to its ring position
            // is asking about a spot near the player, not about the player.
            if (candidate.distSqr(quarryAt) > 4.0D) {
                return tally(Outcome.NOT_THE_QUARRY, null);
            }
            goal = candidate;
        }

        FlowField field = SwarmFields.fieldFor(level, at);
        if (field == null || goal == null) {
            return tally(Outcome.NO_FIELD, null);
        }
        if (!SwarmFields.solvedFor(field, quarry)) {
            return tally(Outcome.WRONG_FIELD, null);
        }
        Path path = GpuPath.build(mob, field, gait, goal);
        if (path == null) {
            return tally(Outcome.UNWALKABLE, null);
        }
        return tally(Outcome.SERVED, path);
    }

    /** The tally, most common first, for {@code /skull gpu} and the load probe. */
    public static String tallyLine() {
        StringBuilder out = new StringBuilder("routing:");
        for (Outcome outcome : Outcome.ALL) {
            long count = TALLY[outcome.ordinal()].get();
            if (count > 0) {
                out.append(' ').append(outcome.name().toLowerCase(java.util.Locale.ROOT))
                        .append('=').append(count);
            }
        }
        return out.toString();
    }

    public static void resetTally() {
        for (AtomicLong counter : TALLY) {
            counter.set(0L);
        }
    }

    /**
     * Which solution this creature should read, or null if it should not read one at all.
     *
     * <p>Only Runners get the leaping field, because only Runners have the jump edges on the
     * CPU: giving a Hound or a Dragger a four-block gap to cross would be a route it has
     * never been able to take, and the mob would stand at the edge failing to cross it.
     */
    private static FlowField.Gait gaitOf(Mob mob) {
        if (mob instanceof Drowned) {
            return null;
        }
        if (!(mob instanceof Zombie zombie)) {
            // A Hound. Vanilla-footed, walks and drops, does not clear gaps.
            return FlowField.Gait.WALK;
        }
        SkullVariant variant = SkullVariant.of(zombie);
        if (!SkullConfig.gpuIncludeSpecialists && (variant.climbs() || variant.flanks())) {
            return null;
        }
        // The Runner is the only breed that carries jump edges on the CPU: a Climber goes up
        // rather than across and explicitly does not clear gaps, a Dragger keeps vanilla
        // navigation so that the body stays ordinary, and a Flanker has neither. The field
        // has to make exactly the same promise, or a mob is handed a gap it has never been
        // able to cross and stands at the edge of it.
        return variant == SkullVariant.RUNNER && SkullConfig.jumpEdges
                ? FlowField.Gait.LEAP
                : FlowField.Gait.WALK;
    }

    public static long served() {
        return TALLY[Outcome.SERVED.ordinal()].get();
    }

    /** Routes the field had but the individual could not walk, so A* was asked instead. */
    public static long declined() {
        return TALLY[Outcome.UNWALKABLE.ordinal()].get();
    }
}
