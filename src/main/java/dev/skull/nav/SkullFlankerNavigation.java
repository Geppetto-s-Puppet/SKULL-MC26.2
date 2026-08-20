package dev.skull.nav;

import dev.skull.SkullConfig;
import dev.skull.hunt.HuntBlackboard;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.Vec3;

/**
 * Navigation for Flankers: no jumps, no climbing, but it hates being looked at.
 *
 * <p>Keeping out of sight does not need avoidance logic of its own. Making cells inside the
 * player's view cone expensive is enough, and then the ordinary search does the work --
 * the route that hugs the wall, slips behind the building and comes out of the doorway is
 * simply the cheapest one. Which is also why it looks deliberate rather than scripted.
 */
public class SkullFlankerNavigation extends GroundPathNavigation {

    public SkullFlankerNavigation(Mob mob, Level level) {
        super(mob, level);
    }

    @Override
    protected PathFinder createPathFinder(int maxVisitedNodes) {
        this.nodeEvaluator = new UnseenEvaluator();
        this.nodeEvaluator.setCanPassDoors(true);
        this.nodeEvaluator.setCanOpenDoors(false);
        setCanPathToTargetsBelowSurface(true);
        return new PathFinder(this.nodeEvaluator, Math.max(maxVisitedNodes, SkullConfig.minVisitedNodes));
    }

    @Override
    public Path createPath(Entity entity, int accuracy) {
        if (SkullConfig.supportBlockTargeting) {
            BlockPos support = entity.mainSupportingBlockPos.orElse(null);
            if (support != null) {
                BlockPos standOn = support.above();
                if (!standOn.equals(entity.blockPosition())) {
                    return super.createPath(standOn, accuracy);
                }
            }
        }
        return super.createPath(entity, accuracy);
    }

    /** Charges extra for anywhere the quarry can currently see. */
    private static final class UnseenEvaluator extends WalkNodeEvaluator {

        private RouteJitter jitter;
        private Vec3 eye = Vec3.ZERO;
        private Vec3 look = Vec3.ZERO;
        private boolean watched;

        @Override
        public void prepare(PathNavigationRegion region, Mob mob) {
            super.prepare(region, mob);
            if (this.jitter == null) {
                this.jitter = new RouteJitter(mob);
            }
            this.jitter.reset();

            // Snapshot the player's gaze once per search rather than per node.
            this.watched = false;
            if (mob != null && mob.getTarget() instanceof ServerPlayer player) {
                HuntBlackboard board = HuntBlackboard.existing(player.getUUID());
                if (board != null) {
                    this.eye = board.eyePosition();
                    this.look = board.look();
                    this.watched = this.look.lengthSqr() > 1.0E-4D;
                }
            }
        }

        @Override
        public int getNeighbors(Node[] out, Node node) {
            int count = super.getNeighbors(out, node);
            if (this.watched && SkullConfig.flankerViewCost > 0.0D) {
                for (int i = 0; i < count; i++) {
                    Node neighbor = out[i];
                    if (neighbor != null && inViewCone(neighbor)) {
                        neighbor.costMalus += (float) SkullConfig.flankerViewCost;
                    }
                }
            }
            if (this.jitter != null) {
                this.jitter.applyTo(out, 0, count);
            }
            return count;
        }

        /**
         * Cone test only. A line of sight check per node would be exact and far too
         * expensive; the cone alone already pushes routes round the back of things.
         */
        private boolean inViewCone(Node node) {
            Vec3 toNode = new Vec3(node.x + 0.5D - this.eye.x,
                    node.y + 0.5D - this.eye.y,
                    node.z + 0.5D - this.eye.z);
            double distance = toNode.length();
            if (distance < 1.0E-3D || distance > SkullConfig.playerSightRange) {
                return false;
            }
            return toNode.scale(1.0D / distance).dot(this.look) >= SkullConfig.viewConeCosine;
        }
    }
}
