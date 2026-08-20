package dev.skull.nav;

import dev.skull.SkullConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.WallClimberNavigation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.phys.Vec3;

/**
 * Navigation for Climbers.
 *
 * <p>Vanilla's wall-climbing navigation never plans a climb: it runs an ordinary ground
 * search and, only if that finds nothing, walks the mob straight at the target -- and even
 * then only once the target is within a body width. A spider therefore climbs what is
 * already in its face and nothing else, which reads as a mob milling about at the foot of
 * a wall. {@link SkullClimbNodeEvaluator} puts the climb into the search instead.
 *
 * <p>Planning it is only half the job. Climbing in Minecraft is driven by
 * {@code onClimbable()}, which for a Climber is true only while it is pressed against
 * something; that flag is what forces the upward velocity. A path node directly overhead
 * has no horizontal direction to walk in, so simply following it makes the mob stop
 * touching the wall and stop climbing. The executor below keeps it leaning on the wall for
 * the whole ascent.
 */
public class SkullClimberNavigation extends WallClimberNavigation {

    /** Height difference at which the next node counts as something to climb to. */
    private static final double CLIMB_RISE = 1.0D;

    /** How near the node has to be overhead; a normal step up is further out than this. */
    private static final double CLIMB_COLUMN_RADIUS_SQR = 0.81D;

    private boolean climbing;

    public SkullClimberNavigation(Mob mob, Level level) {
        super(mob, level);
    }

    @Override
    protected PathFinder createPathFinder(int maxVisitedNodes) {
        this.nodeEvaluator = new SkullClimbNodeEvaluator();
        // Doors are targets to break through, not obstacles to route around.
        this.nodeEvaluator.setCanPassDoors(true);
        this.nodeEvaluator.setCanOpenDoors(false);
        // Vanilla drags an airborne target down to the first solid block underneath it,
        // which is why a player standing on the lip of a block gets chased by a crowd
        // milling about on the ground below them. The target computed above is already
        // the right one, so the correction is pure harm here.
        setCanPathToTargetsBelowSurface(true);
        // The search budget is fixed when the navigation is built, which happens before
        // finalizeSpawn has widened the follow range, so it is sized off the default 35.
        // The extra jump and climb edges raise the branching factor sharply, and once the
        // budget runs out A* returns the closest node it reached instead of the goal --
        // a path that ends underneath the player, which is exactly what it looked like.
        int budget = Math.max(maxVisitedNodes, SkullConfig.minVisitedNodes);
        return new PathFinder(this.nodeEvaluator, budget);
    }

    /**
     * A player crouched on the lip of a block has most of their hitbox out over the drop,
     * so the block under their centre is air and the naive path target hangs in space.
     * Vanilla already tracks what is really holding them up, so aim at that instead.
     */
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

    @Override
    public void tick() {
        super.tick();
        this.climbing = false;
        if (SkullConfig.climberWallClimb) {
            driveClimb();
        }
    }

    /**
     * Stuck detection measures how far the mob has moved and throws the path away if the
     * answer is "hardly at all". Going straight up scores zero on that test, so without
     * this a climb cancels itself a second after it starts.
     */
    @Override
    protected void doStuckDetection(Vec3 position) {
        if (this.climbing) {
            return;
        }
        super.doStuckDetection(position);
    }

    private void driveClimb() {
        Path path = getPath();
        if (path == null || path.isDone()) {
            return;
        }
        Node next = path.getNextNode();
        if (next == null) {
            return;
        }

        double rise = next.y - this.mob.getY();
        if (rise < CLIMB_RISE) {
            return;
        }
        double dx = (next.x + 0.5D) - this.mob.getX();
        double dz = (next.z + 0.5D) - this.mob.getZ();
        if (dx * dx + dz * dz > CLIMB_COLUMN_RADIUS_SQR) {
            return;
        }

        Direction wall = findWall();
        if (wall == null) {
            return;
        }

        this.climbing = true;
        // Walk into the wall rather than at the node. The collision is the whole point:
        // it is what keeps onClimbable true, and onClimbable is what supplies the lift.
        this.mob.getMoveControl().setWantedPosition(
                this.mob.getX() + wall.getStepX() * 2.0D,
                next.y,
                this.mob.getZ() + wall.getStepZ() * 2.0D,
                this.speedModifier);
    }

    /** @return a horizontal direction with something climbable against it, or null. */
    private Direction findWall() {
        BlockPos base = this.mob.blockPosition();
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            BlockPos side = base.relative(direction);
            if (this.level.getBlockState(side).blocksMotion()
                    || this.level.getBlockState(side.above()).blocksMotion()) {
                return direction;
            }
        }
        return null;
    }
}
