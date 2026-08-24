package dev.skull.nav;

import dev.skull.SkullConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.navigation.WallClimberNavigation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.phys.Vec3;

/**
 * Navigation for Climbers, and the executor that moves them along what the search found.
 *
 * <p>Vanilla has one mechanism for climbing and it is a ladder mechanism: while
 * {@code onClimbable()} holds, vertical speed is pinned to a fixed 0.2, and
 * {@code handleOnClimbable} clamps sideways movement to 0.15 a tick and the fall to the
 * same. Airborne steering supplies 0.02 a tick of acceleration on top of that. A ladder
 * needs none of what a climber needs, and the missing piece is not speed: it is that a
 * climber has to be able to move <em>away</em> from the only surface it is holding --
 * outwards from under a shelf, around the lip, back in on top. Under those rules that move
 * is not slow, it is unavailable; and whatever momentum the mob did pick up carried it off
 * somewhere nobody asked for.
 *
 * <p>So a clinging Climber is flown instead. {@link #applyClingTravel()} stands in for
 * {@code LivingEntity.travel} outright while the hold lasts: velocity comes from the path
 * every tick, gravity and friction do not apply, and nothing carries over between ticks, so
 * letting go begins from a standstill rather than a drift. Moves are made up-then-over
 * rather than diagonally, which keeps the body inside the two cells the search checked.
 *
 * <p>Three vanilla assumptions still have to be turned off around it, and each had its own
 * way of ending a climb early:
 *
 * <ul>
 *   <li>Vanilla refuses to advance along a path while the mob is off the ground, so a climb
 *       could reach a waypoint and never notice. {@link #canUpdatePath()} says otherwise
 *       while clinging.</li>
 *   <li>Stuck detection throws a path away when the mob has not moved far horizontally.
 *       Going straight up scores zero on that test.</li>
 *   <li>Waypoints count as reached within a block vertically, which on a wall is a whole
 *       rung of slack.</li>
 * </ul>
 */
public class SkullClimberNavigation extends WallClimberNavigation {

    /** How near a waypoint has to be, on every axis, before the Climber moves on. */
    private static final double ARRIVE = 0.15D;

    private boolean clinging;
    private Direction face;

    /** Cell centre the climb is currently moving towards, in world coordinates. */
    private double aimX;
    private double aimY;
    private double aimZ;

    /** Last place the climb made real progress, and how long ago that was. */
    private Vec3 lastProgress;
    private int stallTicks;

    public SkullClimberNavigation(Mob mob, Level level) {
        super(mob, level);
    }

    /** Whether the Climber is currently holding on, and so should be treated as climbing. */
    public boolean isClinging() {
        return this.clinging;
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
        // A wall is a two dimensional grid of cells rather than a line of them, so the
        // search fans out much faster than vanilla assumes; run out of budget and A*
        // returns the nearest node it reached, which is a path that stops at the wall.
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

    /**
     * Vanilla only follows a path while the mob is on the ground, in a liquid or riding
     * something -- everything else is falling, and a falling mob has no say in where it
     * goes. A Climber on a wall is the exception, and without this its waypoints are never
     * reached, so the ascent runs on until the path times out.
     */
    @Override
    protected boolean canUpdatePath() {
        return this.clinging || super.canUpdatePath();
    }

    /**
     * Advances along the path only once the Climber is genuinely on the waypoint.
     *
     * <p>Vanilla's version is built for walking and is loose in every way that matters
     * here: it counts a waypoint reached from nearly half a block out horizontally and a
     * full block out vertically, and it will skip a waypoint entirely when the one after it
     * looks reachable in a straight line -- which, in mid-air, it usually does. Every one of
     * those liberties turns a route made of single steps along a surface into a diagonal
     * through open space, and a weightless mob follows that diagonal exactly.
     *
     * <p>So the route is walked strictly: one cell at a time, no skipping, and not moving on
     * until the body is actually in the cell. Climbing is slow enough that the window is
     * never stepped over in a single tick.
     */
    @Override
    protected void followThePath() {
        if (!this.clinging) {
            super.followThePath();
            return;
        }
        Path path = getPath();
        if (path == null || path.isDone()) {
            return;
        }
        Node next = path.getNextNode();
        if (next != null && onWaypoint(next)) {
            path.advance();
        }
    }

    private boolean onWaypoint(Node node) {
        return Math.abs(this.mob.getX() - (node.x + 0.5D)) <= ARRIVE
                && Math.abs(this.mob.getZ() - (node.z + 0.5D)) <= ARRIVE
                && Math.abs(this.mob.getY() - node.y) <= ARRIVE;
    }

    /**
     * Stuck detection measures how far the mob has moved and throws the path away if the
     * answer is "hardly at all". Going straight up scores zero on that test, so without
     * this a climb cancels itself a second after it starts.
     */
    @Override
    protected void doStuckDetection(Vec3 position) {
        if (this.clinging) {
            return;
        }
        super.doStuckDetection(position);
    }

    @Override
    public void tick() {
        // super.tick() reads the flag from last tick, which is what should decide whether
        // the mob was mid-climb when it got here. driveCling then sets it for this tick,
        // in time for the move control and for onClimbable, both of which run afterwards.
        super.tick();
        if (SkullConfig.enabled && SkullConfig.climberWallClimb) {
            driveCling();
        } else {
            release();
        }
    }

    private void driveCling() {
        // Clinging replaces travel wholesale, and travel is also where swimming lives.
        // A Climber in water is a swimmer, not a climber.
        if (this.mob.isInWater() || this.mob.isInLava()) {
            release();
            return;
        }
        Path path = getPath();
        if (path == null || path.isDone()) {
            release();
            return;
        }
        Node next = path.getNextNode();
        if (next == null) {
            release();
            return;
        }

        // Nothing else will notice a Climber that has stopped getting anywhere: the stuck
        // check that would normally catch it is switched off for the whole climb, and it is
        // weightless while it holds on, so it hangs there indefinitely rather than falling
        // off like anything else would.
        //
        // Measured against distance actually covered rather than against waypoints. An
        // attack goal re-plans every few ticks, and a fresh path restarts the waypoint
        // count -- so counting waypoints meant the timer reset before it could ever fire,
        // which is the hovering.
        if (this.clinging) {
            Vec3 here = this.mob.position();
            if (this.lastProgress == null || here.distanceToSqr(this.lastProgress) > 0.25D) {
                this.lastProgress = here;
                this.stallTicks = 0;
            } else if (++this.stallTicks > SkullConfig.clingStallTicks) {
                release();
                recomputePath();
                return;
            }
        }

        double nodeY = next.y;
        double rise = nodeY - this.mob.getY();

        // The route goes down a long way. A Climber takes no fall damage, so the fastest
        // way down is to stop holding on.
        if (rise < -SkullConfig.clingReleaseDrop) {
            release();
            return;
        }

        // A climb is a move onto somewhere there is nothing to stand on -- that, and not
        // how far up the waypoint is, is the whole test. Height cannot tell them apart: the
        // first rung of an ascent and the kerb the Climber should simply walk over are both
        // one block, and a sideways step under a ceiling is neither, yet it is as much a
        // climb as either of them.
        //
        // Once off the ground it keeps holding until something puts it back on a floor. The
        // middle of a traverse is level, and letting go there is the fall the whole climb
        // was trying to avoid.
        boolean floorless = !this.level.getBlockState(
                new BlockPos(next.x, next.y - 1, next.z)).blocksMotion();
        boolean wants = floorless || (!this.mob.onGround() && this.clinging);
        if (!wants) {
            release();
            return;
        }
        // Deliberately does not ask whether there is anything to hold on to right here.
        // Every cell on the route has a hold -- the search will not emit one that does not
        // -- but the moves between them routinely pass through cells that have none: rising
        // past a lip, or reaching out from under a shelf, or stepping round the corner of a
        // pillar. Checking every tick lets go in exactly those places, which are exactly
        // the manoeuvres worth having. The stall detector above is the safety net instead.

        this.clinging = true;
        this.aimX = next.x + 0.5D;
        this.aimY = nodeY;
        this.aimZ = next.z + 0.5D;
        // The move control is deliberately left alone. It steers by yaw and forward speed,
        // neither of which can describe going straight up, and applyClingTravel discards
        // its output anyway.
    }

    /**
     * Moves the Climber for this tick, in place of everything {@code travel} would do.
     *
     * <p>One axis at a time, always. Every move in the climbing graph is a step to a cell
     * touching this one, so travelling along a single axis reaches all of them, and
     * travelling along two at once reaches none of them any better -- it just cuts the
     * corner. Cutting the corner is what a weightless mob cannot afford: the diagonal
     * between two cells passes outside both, and with nothing pulling it back the Climber
     * carries straight on into open air. That is the wall climb that drifts off its own
     * pillar, and the traverse that ends in a fall.
     *
     * <p>Which axis goes first is decided from the room actually available, because the two
     * orders are the two halves of an overhang: normally rise and then reach across, but
     * with a shelf directly overhead the only way out is across first and up afterwards.
     *
     * @return true if the Climber was flown and vanilla movement should be skipped.
     */
    public boolean applyClingTravel() {
        if (!this.clinging) {
            return false;
        }
        double dx = this.aimX - this.mob.getX();
        double dy = this.aimY - this.mob.getY();
        double dz = this.aimZ - this.mob.getZ();
        double speed = SkullConfig.climbSpeed * Mth.clamp(this.speedModifier, 0.6D, 1.6D);

        double vx = 0.0D;
        double vy = 0.0D;
        double vz = 0.0D;
        switch (leadingAxis(dx, dy, dz)) {
            case Y -> vy = toward(dy, speed);
            case X -> vx = toward(dx, speed);
            case Z -> vz = toward(dz, speed);
        }
        // A trickle on the other two, so the small error left from the previous step does
        // not accumulate down the route. Far below travel speed, so it can never add up to
        // a diagonal of its own.
        double trim = speed * 0.2D;
        if (vy == 0.0D) {
            vy = toward(dy, trim);
        }
        if (vx == 0.0D) {
            vx = toward(dx, trim);
        }
        if (vz == 0.0D) {
            vz = toward(dz, trim);
        }

        faceTravel(vx, vz);

        Vec3 motion = new Vec3(vx, vy, vz);
        this.mob.setDeltaMovement(motion);
        this.mob.move(MoverType.SELF, motion);
        // Nothing is carried into the next tick. Leftover momentum is what sent a Climber
        // sliding away across the room the instant it stopped holding on.
        this.mob.setDeltaMovement(Vec3.ZERO);
        this.mob.resetFallDistance();
        return true;
    }

    private enum Axis { X, Y, Z }

    /** The one axis to travel along this tick. */
    private Axis leadingAxis(double dx, double dy, double dz) {
        boolean acrossX = Math.abs(dx) > ARRIVE;
        boolean acrossZ = Math.abs(dz) > ARRIVE;
        if (!acrossX && !acrossZ) {
            return Axis.Y;
        }
        Axis across = horizontalAxis(dx, dz);
        if (Math.abs(dy) <= ARRIVE) {
            return across;
        }
        if (dy > 0.0D) {
            // Rising. Up first if there is anywhere to rise into; if there is not, what is
            // overhead is the lip being climbed, and the way past a lip is outwards.
            return canRise() ? Axis.Y : across;
        }
        // Descending. Across first while there is room beside, so the body comes out over
        // the drop rather than down into whatever is underneath it.
        return canSlide(across, dx, dz) ? across : Axis.Y;
    }

    /**
     * Of the two horizontal axes, the one to move on. Distance decides it, except where the
     * nearer one is walled off -- which is the whole of rounding a corner: the step to the
     * cell diagonally across is only available through whichever of its two corners is not
     * the pillar itself.
     */
    private Axis horizontalAxis(double dx, double dz) {
        boolean acrossX = Math.abs(dx) > ARRIVE;
        boolean acrossZ = Math.abs(dz) > ARRIVE;
        if (acrossX && !acrossZ) {
            return Axis.X;
        }
        if (acrossZ && !acrossX) {
            return Axis.Z;
        }
        Axis first = Math.abs(dx) >= Math.abs(dz) ? Axis.X : Axis.Z;
        if (canSlide(first, dx, dz)) {
            return first;
        }
        return first == Axis.X ? Axis.Z : Axis.X;
    }

    private static double toward(double distance, double step) {
        if (Math.abs(distance) < 1.0E-4D) {
            return 0.0D;
        }
        return Math.copySign(Math.min(Math.abs(distance), step), distance);
    }

    /** Whether there is room directly overhead to take the vertical leg first. */
    private boolean canRise() {
        return this.level.noCollision(this.mob, this.mob.getBoundingBox().move(0.0D, 0.6D, 0.0D));
    }

    /** Whether there is room along this axis to take the horizontal leg first. */
    private boolean canSlide(Axis axis, double dx, double dz) {
        double ox = axis == Axis.X ? Math.copySign(0.7D, dx) : 0.0D;
        double oz = axis == Axis.Z ? Math.copySign(0.7D, dz) : 0.0D;
        return this.level.noCollision(this.mob, this.mob.getBoundingBox().move(ox, 0.0D, oz));
    }

    /**
     * Turns the body to face where it is going, or the wall when it is going straight up.
     *
     * <p>This runs from travel rather than from the navigation tick because the move
     * control sits between the two, and it would otherwise overwrite the heading with one
     * derived from a waypoint directly overhead -- which is no heading at all, and reads as
     * the mob spinning on the spot.
     */
    private void faceTravel(double vx, double vz) {
        float wanted;
        if (Math.hypot(vx, vz) > 1.0E-3D) {
            wanted = (float) (Mth.atan2(vz, vx) * (180.0D / Math.PI)) - 90.0F;
        } else {
            Direction wall = clingFace();
            if (wall == null) {
                return;
            }
            wanted = wall.toYRot();
        }
        float turn = Mth.clamp(Mth.wrapDegrees(wanted - this.mob.getYRot()),
                -SkullConfig.climbTurnRate, SkullConfig.climbTurnRate);
        float heading = this.mob.getYRot() + turn;
        this.mob.setYRot(heading);
        this.mob.yBodyRot = heading;
    }

    private void release() {
        this.clinging = false;
        this.face = null;
        this.lastProgress = null;
        this.stallTicks = 0;
    }

    /**
     * The wall being held. Kept from tick to tick while it is still there: re-picking every
     * tick is what had a Climber turn round in the middle of an ascent and lean on whatever
     * happened to be behind it instead.
     */
    private Direction clingFace() {
        if (this.face != null && isWall(this.face)) {
            return this.face;
        }
        this.face = null;
        // Whichever wall the mob is already facing. Taking the first one in compass order
        // instead is how a Climber in a corner ends up leaning on the face behind it and
        // walking itself backwards off the climb.
        double yaw = Math.toRadians(this.mob.getYRot());
        double headingX = -Math.sin(yaw);
        double headingZ = Math.cos(yaw);
        double best = -Double.MAX_VALUE;
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            if (!isWall(direction)) {
                continue;
            }
            double score = headingX * direction.getStepX() + headingZ * direction.getStepZ();
            if (score > best) {
                best = score;
                this.face = direction;
            }
        }
        return this.face;
    }

    private boolean isWall(Direction direction) {
        BlockPos side = this.mob.blockPosition().relative(direction);
        return this.level.getBlockState(side).blocksMotion()
                || this.level.getBlockState(side.above()).blocksMotion();
    }

}
