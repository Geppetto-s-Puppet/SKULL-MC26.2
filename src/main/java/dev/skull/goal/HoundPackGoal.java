package dev.skull.goal;

import dev.skull.SkullConfig;
import dev.skull.hunt.Census;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

/**
 * Pack hunting, after the way real wolves do it.
 *
 * <p>Wolves do not mob their prey head on -- that is how a wolf gets hurt. What they do
 * depends entirely on whether the prey is running.
 *
 * <p>While it runs, they hunt it: one animal sits on its heels keeping the pressure on,
 * while others run wide and cut the corner, aiming not at the prey but at where it is
 * about to be. Once it stops and turns to face them, the hunt becomes a siege. The pack
 * spreads into a loose ring and keeps it turning, so there is no direction to face. One
 * darts in, one or two more follow up on it while the prey is committed, and the rest stay
 * out at a distance covering the ways out -- so bolting only means being run down again.
 *
 * <p>None of that needs any communication. Each Hound counts the pack it can see, sorts by
 * id and takes the slot its own index points at; whose turn it is to go in is read off the
 * world clock. Every member does the same arithmetic and reaches a different answer, so
 * the formation assembles itself, and closes up again when one of them dies.
 */
public class HoundPackGoal extends Goal {

    /** What this Hound is doing about the prey right now. */
    private enum Role {
        /** Straight at it, keeping the pressure on from behind. */
        PRESS,
        /** Running wide at where the prey is going, not where it is. */
        CUT_OFF,
        /** Holding a slot on the ring around stationary prey. */
        RING,
        /** Going in. */
        LUNGE,
        /** Sitting out wide, covering the escape. */
        MARK
    }

    private final Wolf mob;
    private Role role = Role.PRESS;
    private int repathCooldown;
    private int biteCooldown;

    public HoundPackGoal(Wolf mob) {
        this.mob = mob;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        if (!SkullConfig.enabled || !SkullConfig.houndPack) {
            return false;
        }
        LivingEntity target = this.mob.getTarget();
        return target != null && target.isAlive();
    }

    @Override
    public boolean canContinueToUse() {
        return canUse();
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void stop() {
        this.mob.getNavigation().stop();
    }

    @Override
    public void tick() {
        LivingEntity prey = this.mob.getTarget();
        if (prey == null) {
            return;
        }
        if (this.repathCooldown > 0) {
            this.repathCooldown--;
        }
        if (this.biteCooldown > 0) {
            this.biteCooldown--;
        }
        this.mob.getLookControl().setLookAt(prey, 30.0F, 30.0F);

        List<Wolf> pack = pack();
        int size = Math.max(1, pack.size());
        int index = slotOf(Math.max(0, pack.indexOf(this.mob)), size);

        this.role = chooseRole(prey, index, size);
        moveFor(this.role, prey, index, size);
        biteIfInReach(prey);
    }

    /**
     * The pack's whole posture turns on one question: is the prey still running? Everything
     * else is a matter of which slot this individual happens to hold.
     */
    private Role chooseRole(LivingEntity prey, int index, int size) {
        // A lone Hound has no formation to hold, so it simply hunts.
        if (size == 1) {
            return Role.LUNGE;
        }
        boolean fleeing = preySpeed(prey) > SkullConfig.houndFleeingSpeed;
        if (fleeing) {
            // One stays on its heels; the rest swing wide to cut the corner. Chasing in a
            // line just means everyone arrives behind it at once, which is what a pack
            // spends its whole life avoiding.
            return index == 0 ? Role.PRESS : Role.CUT_OFF;
        }

        // Standing its ground. Turn taking: one goes in, the next along backs it up while
        // the prey is committed to the first, and the tail of the pack holds off wide.
        long turn = (this.mob.level().getGameTime() / SkullConfig.houndLungeTicks) % size;
        int offset = Math.floorMod(index - (int) turn, size);
        if (offset < SkullConfig.houndCommittedCount) {
            return Role.LUNGE;
        }
        int markers = Math.min(size - SkullConfig.houndCommittedCount,
                Math.max(0, (int) Math.round(size * SkullConfig.houndMarkerShare)));
        return offset >= size - markers ? Role.MARK : Role.RING;
    }

    private void moveFor(Role current, LivingEntity prey, int index, int size) {
        switch (current) {
            case PRESS, LUNGE -> moveTo(prey.position(), SkullConfig.houndLungeSpeed);
            case CUT_OFF -> moveTo(interceptPoint(prey, index), SkullConfig.houndChargeSpeed);
            case RING -> moveTo(ringSlot(prey, index, size, SkullConfig.houndRingRadius),
                    SkullConfig.houndCircleSpeed);
            case MARK -> moveTo(ringSlot(prey, index, size, SkullConfig.houndMarkRadius),
                    SkullConfig.houndCircleSpeed);
        }
    }

    /**
     * Where the prey will be, offset to one side. Alternating the side by index is what
     * puts one Hound on each flank instead of both on the same one.
     */
    private Vec3 interceptPoint(LivingEntity prey, int index) {
        Vec3 travel = preyTravel(prey);
        Vec3 ahead = prey.position().add(travel.scale(SkullConfig.houndLeadDistance));
        if (travel.lengthSqr() < 1.0E-4D) {
            return ahead;
        }
        Vec3 side = new Vec3(-travel.z, 0.0D, travel.x).normalize();
        double sign = (index % 2 == 0) ? 1.0D : -1.0D;
        double spread = SkullConfig.houndFlankSpread * (1 + index / 2) * sign;
        return ahead.add(side.scale(spread));
    }

    /** A slot on a ring that is itself slowly turning, so the prey cannot settle a facing. */
    private Vec3 ringSlot(LivingEntity prey, int index, int size, double radius) {
        double drift = this.mob.level().getGameTime() * SkullConfig.houndOrbitSpeed;
        double angle = (Math.PI * 2.0D * index / size) + drift;
        return prey.position().add(Math.cos(angle) * radius, 0.0D, Math.sin(angle) * radius);
    }

    /**
     * The goal drives the attack itself rather than leaving it to a melee goal. A melee
     * goal at any usable priority simply takes movement control away and walks the Hound
     * straight at the prey, which undoes the entire formation.
     */
    private void biteIfInReach(LivingEntity prey) {
        if (this.biteCooldown > 0 || !(this.mob.level() instanceof ServerLevel level)) {
            return;
        }
        double reach = this.mob.getBbWidth() * 2.0F * this.mob.getBbWidth() * 2.0F
                + prey.getBbWidth();
        if (this.mob.distanceToSqr(prey.getX(), prey.getY(), prey.getZ()) > reach) {
            return;
        }
        this.mob.swing(InteractionHand.MAIN_HAND);
        this.mob.doHurtTarget(level, prey);
        this.biteCooldown = SkullConfig.houndBiteCooldown;
    }

    /**
     * Sorting by id gives every member a distinct slot but always the same one, so one
     * unlucky animal would spend its whole life on the prey's heels. Rotating the whole
     * list on a shared clock keeps the slots distinct while passing the jobs round.
     */
    private int slotOf(int index, int size) {
        if (size <= 1) {
            return 0;
        }
        long epoch = this.mob.level().getGameTime() / SkullConfig.houndShuffleTicks;
        long mixed = epoch * 0x9E3779B97F4A7C15L;
        mixed ^= mixed >>> 29;
        return Math.floorMod(index + (int) Math.floorMod(mixed, size), size);
    }

    /**
     * The pack, which is everything hunting the same victim from close enough to be part of
     * the same hunt.
     *
     * <p>This was a box sweep and a sort, per Hound, every tick. A pack of ten therefore did
     * ten sweeps and ten sorts a tick, each of which walked every entity in a forty-eight
     * block box -- which, in a pack, is mostly the pack. Ten animals cost a hundred lookups
     * to agree on an ordering that all ten computed identically.
     *
     * <p>The census groups them once, for the whole level, already sorted. What is left here
     * is the one genuinely per-Hound question: which of them are near enough to me. That is
     * a distance test over a list that is usually single figures.
     */
    private List<Wolf> pack() {
        LivingEntity prey = this.mob.getTarget();
        if (!(this.mob.level() instanceof ServerLevel level) || prey == null) {
            return List.of();
        }
        List<Wolf> hunting = Census.of(level).packFor(prey);
        if (hunting.size() <= 1) {
            return hunting;
        }
        double awareness = SkullConfig.houndPackAwareness * SkullConfig.houndPackAwareness;
        List<Wolf> near = new ArrayList<>(hunting.size());
        for (Wolf other : hunting) {
            // Already in the order the census sorted them into, so the slots still agree
            // across the pack without anyone sorting anything.
            if (other.isAlive() && this.mob.distanceToSqr(other) <= awareness) {
                near.add(other);
            }
        }
        return near;
    }

    private Vec3 preyTravel(LivingEntity prey) {
        Vec3 travel = new Vec3(prey.getX() - prey.xo, 0.0D, prey.getZ() - prey.zo);
        return travel.lengthSqr() < 1.0E-6D ? Vec3.ZERO : travel.normalize();
    }

    private double preySpeed(LivingEntity prey) {
        double dx = prey.getX() - prey.xo;
        double dz = prey.getZ() - prey.zo;
        return Math.sqrt(dx * dx + dz * dz);
    }

    private void moveTo(Vec3 destination, double speed) {
        if (this.repathCooldown > 0) {
            return;
        }
        this.mob.getNavigation().moveTo(destination.x, destination.y, destination.z, speed);
        this.repathCooldown = SkullConfig.houndRepathTicks;
    }

    /** @return what this Hound is doing, for the debug command. */
    public String describe() {
        return this.role.name();
    }
}
