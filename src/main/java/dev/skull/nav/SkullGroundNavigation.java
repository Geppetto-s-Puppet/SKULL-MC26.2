package dev.skull.nav;

import dev.skull.SkullConfig;
import dev.skull.variant.Boldness;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.phys.Vec3;

/**
 * Ground navigation backed by {@link SkullNodeEvaluator}, able to actually jump, and able
 * to slow down first.
 *
 * <p>Landing a jump is mostly decided before the leap. Three things matter: leaving from
 * the lip of the take-off block rather than its middle, pointing at the landing before
 * committing, and not arriving so fast that the mob skates past the corner. How much of
 * that discipline an individual has is its composure.
 */
public class SkullGroundNavigation extends GroundPathNavigation {

    /** Cardinal edges span 1 and diagonals about 1.41, so anything longer is a jump. */
    private static final double JUMP_EDGE_SPAN = 1.5D;

    /** Throttle used while pivoting to face a jump the mob is not lined up with. */
    private static final double LINING_UP_THROTTLE = 0.35D;

    /** Cosine of about 45 degrees; a sharper path corner than this is worth braking for. */
    private static final double CORNER_COSINE = 0.71D;

    /** Ticks spent waiting at the take-off for the heading to come round. */
    private int takeoffWait;

    /** Ticks left before another jump signal is allowed. */
    private int jumpCooldown;

    /** Ticks left during which jumping is off the table entirely. */
    private int jumpBan;

    /** The take-off currently being attempted, packed, and how many tries it has taken. */
    private long attemptedTakeoff = Long.MIN_VALUE;
    private int attempts;

    /** The victim this zombie is currently fixated on, and for how long. */
    private LivingEntity focusTarget;
    private int focusTicks;

    public SkullGroundNavigation(Mob mob, Level level) {
        super(mob, level);
    }

    @Override
    protected PathFinder createPathFinder(int maxVisitedNodes) {
        this.nodeEvaluator = new SkullNodeEvaluator();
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
        trackFocus();

        double requested = this.speedModifier;
        if (SkullConfig.speedRegulation) {
            this.speedModifier = requested * approachFactor();
        }
        super.tick();
        this.speedModifier = requested;

        if (SkullConfig.jumpExecutor) {
            driveJump();
        }
    }

    /**
     * How much of the requested speed to actually use for what is immediately ahead. A
     * long jump wants everything; a short hop, a step up, or a tight corner all want less,
     * because vanilla movement otherwise carries the mob straight off the edge.
     */
    private double approachFactor() {
        Path path = getPath();
        if (path == null || path.isDone()) {
            return 1.0D;
        }
        int index = path.getNextNodeIndex();
        if (index <= 0 || index >= path.getNodeCount()) {
            return 1.0D;
        }

        Node from = path.getNode(index - 1);
        Node to = path.getNode(index);
        double dx = to.x - from.x;
        double dz = to.z - from.z;
        double span = Math.hypot(dx, dz);

        double raw = 1.0D;
        if (span >= JUMP_EDGE_SPAN) {
            // Long jumps need the speed; short ones overshoot the landing with it.
            raw = span >= SkullConfig.sprintJumpMinSpan ? 1.0D : SkullConfig.shortJumpApproach;
            if (!alignedWith(dx / span, dz / span, composure())) {
                // Not pointed at the gap yet. Braking here is what turns a diagonal
                // scramble into a squared-up jump instead of a fall.
                raw = Math.min(raw, LINING_UP_THROTTLE);
            }
        } else if (to.y > from.y) {
            raw = SkullConfig.stepUpApproach;
        } else if (turnsSharplyAfter(path, index)) {
            raw = SkullConfig.cornerApproach;
        }
        return blendWithComposure(raw);
    }

    /** A careless zombie barely trims at all; a composed one applies the full reduction. */
    private double blendWithComposure(double factor) {
        return 1.0D - composure() * (1.0D - factor);
    }

    /**
     * Composure grows while a zombie keeps the same victim in its sights, so a route that
     * shook it off the first time stops working if it never loses track of you.
     */
    private void trackFocus() {
        LivingEntity target = this.mob.getTarget();
        if (target == null || target != this.focusTarget) {
            this.focusTarget = target;
            this.focusTicks = 0;
        } else if (this.focusTicks < SkullConfig.focusFullTicks) {
            this.focusTicks++;
        }
    }

    private float composure() {
        return Boldness.effective(this.mob, this.focusTicks);
    }

    private boolean turnsSharplyAfter(Path path, int index) {
        if (index + 1 >= path.getNodeCount()) {
            return false;
        }
        Node a = path.getNode(index - 1);
        Node b = path.getNode(index);
        Node c = path.getNode(index + 1);
        double ax = b.x - a.x;
        double az = b.z - a.z;
        double bx = c.x - b.x;
        double bz = c.z - b.z;
        double la = Math.hypot(ax, az);
        double lb = Math.hypot(bx, bz);
        if (la < 1.0E-4D || lb < 1.0E-4D) {
            return false;
        }
        return (ax * bx + az * bz) / (la * lb) < CORNER_COSINE;
    }

    /**
     * Vanilla only nudges a mob upwards when it walks into a step. Crossing a real gap
     * needs a deliberate take-off, so the sprint flag and the jump signal are driven from
     * the path itself. Nothing here writes velocity: sprinting makes vanilla apply its own
     * jump impulse, which keeps the arc looking like the one a player would get.
     */
    private void driveJump() {
        if (this.jumpCooldown > 0) {
            this.jumpCooldown--;
        }
        if (this.jumpBan > 0) {
            this.jumpBan--;
            this.mob.setSprinting(false);
            return;
        }

        Path path = getPath();
        if (path == null || path.isDone()) {
            clearTakeoff();
            return;
        }
        int index = path.getNextNodeIndex();
        if (index <= 0 || index >= path.getNodeCount()) {
            clearTakeoff();
            return;
        }

        Node from = path.getNode(index - 1);
        Node to = path.getNode(index);
        double dx = to.x - from.x;
        double dz = to.z - from.z;
        double span = Math.hypot(dx, dz);
        if (span < JUMP_EDGE_SPAN) {
            clearTakeoff();
            return;
        }

        // Sprint is what makes a jump long, so it is matched to the gap rather than
        // switched on for every jump.
        this.mob.setSprinting(span >= SkullConfig.sprintJumpMinSpan);
        if (!this.mob.onGround()) {
            return;
        }

        double ux = dx / span;
        double uz = dz / span;
        // Distance travelled past the take-off block centre, measured along the jump line.
        // The block edge sits at 0.5, so jumping at 0 throws away half a block of range.
        double progress = (this.mob.getX() - (from.x + 0.5D)) * ux
                + (this.mob.getZ() - (from.z + 0.5D)) * uz;

        float composure = composure();
        if (progress < 0.5D * composure) {
            return;
        }

        this.takeoffWait++;
        if (!alignedWith(ux, uz, composure) && this.takeoffWait < SkullConfig.takeoffPatience) {
            return;
        }
        if (this.jumpCooldown > 0) {
            return;
        }

        // A jump that keeps failing from the same block will keep failing. Count the tries
        // and, once it is clearly not working, stop and let the search find another way --
        // otherwise the zombie stands there hopping at a wall forever.
        long takeoff = packed(from);
        if (takeoff != this.attemptedTakeoff) {
            this.attemptedTakeoff = takeoff;
            this.attempts = 0;
        }
        this.attempts++;
        if (this.attempts > SkullConfig.jumpAttemptLimit) {
            giveUpOnJump();
            return;
        }

        this.mob.getJumpControl().jump();
        this.jumpCooldown = SkullConfig.jumpCooldownTicks;
        this.takeoffWait = 0;
    }

    private void giveUpOnJump() {
        this.jumpBan = SkullConfig.jumpBanTicks;
        this.attempts = 0;
        this.attemptedTakeoff = Long.MIN_VALUE;
        this.mob.setSprinting(false);
        recomputePath();
    }

    private static long packed(Node node) {
        return ((long) node.x << 40) ^ ((long) node.y << 20) ^ node.z;
    }

    /**
     * @param strictness scales how square the mob has to be before it commits. At zero it
     *                   will take off sideways, which is exactly what that looks like.
     */
    private boolean alignedWith(double ux, double uz, float strictness) {
        Vec3 velocity = this.mob.getDeltaMovement();
        double speed = Math.hypot(velocity.x, velocity.z);
        if (speed < 1.0E-3D) {
            return false;
        }
        double cosine = (velocity.x * ux + velocity.z * uz) / speed;
        return cosine >= SkullConfig.takeoffAlignment * strictness;
    }

    private void clearTakeoff() {
        this.mob.setSprinting(false);
        this.takeoffWait = 0;
    }
}
