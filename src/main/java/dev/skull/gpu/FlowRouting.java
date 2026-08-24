package dev.skull.gpu;

import dev.skull.SkullConfig;
import dev.skull.spawn.SkullMob;
import dev.skull.variant.SkullVariant;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.level.pathfinder.Path;

import java.util.Set;

/**
 * The one decision: does this particular request go to the field, or to A*?
 *
 * <p>Not every search should. The field is a chase field -- it is solved towards the
 * players and nothing else -- so a mob heading for a chest, a post or a patch of water is
 * asking a question the field cannot answer, and gets the CPU. Two more cases stay on the
 * CPU on purpose:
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
 *       ground field would quietly delete the behaviour they exist for, so unless
 *       {@code gpuIncludeSpecialists} says otherwise they keep their own searches.</li>
 * </ul>
 */
public final class FlowRouting {

    private FlowRouting() {
    }

    public static Path route(Mob mob, Set<BlockPos> goals, int accuracy) {
        if (!SkullConfig.enabled || !SkullConfig.gpu || goals.isEmpty()) {
            return null;
        }
        if (!(mob.level() instanceof ServerLevel level) || !SkullMob.isOurs(mob)) {
            return null;
        }
        if (!specialistAllowed(mob)) {
            return null;
        }

        // The field is a chase field and nothing else. A mob with no victim is going
        // somewhere of its own -- a post, a chest, water, a stroll -- and the only honest
        // answer the field has for that is none.
        LivingEntity quarry = mob.getTarget();
        if (quarry == null || !quarry.isAlive()) {
            return null;
        }

        BlockPos at = mob.blockPosition();
        double near = SkullConfig.gpuNearRange * SkullConfig.gpuNearRange;
        for (BlockPos goal : goals) {
            if (at.distSqr(goal) < near) {
                return null;
            }
            // ...and the goal has to be that victim. A Hound circling to its ring position
            // is asking about a spot near the player, not about the player.
            if (goal.distSqr(quarry.blockPosition()) > 4.0D) {
                return null;
            }
        }

        FlowField field = SwarmFields.fieldFor(level, at);
        if (field == null) {
            return null;
        }
        BlockPos goal = SwarmFields.matchingSeed(field, goals);
        if (goal == null) {
            return null;
        }
        Path path = GpuPath.build(mob, field, goal);
        if (path != null) {
            SwarmFields.served();
        }
        return path;
    }

    private static boolean specialistAllowed(Mob mob) {
        if (SkullConfig.gpuIncludeSpecialists || !(mob instanceof Zombie zombie)) {
            return true;
        }
        SkullVariant variant = SkullVariant.of(zombie);
        return !variant.climbs() && !variant.flanks();
    }
}
