package dev.skull.goal;

import dev.skull.SkullConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.monster.zombie.Drowned;

import java.util.EnumSet;

/**
 * Runs down anything on the water and will not follow it out.
 *
 * <p>The point of the creature is that open water stops being an escape. It is faster than
 * a swimmer, faster than a boat, and it does not lose interest -- but it also never sets
 * foot on land, so the shore is a real answer. That boundary is what makes it a threat
 * worth respecting rather than another thing that chases you everywhere.
 *
 * <p>Pursuit and the bite are both handled here rather than by a melee goal, because a
 * melee goal takes movement control and will happily walk the Leech up a beach. It is also
 * why this goal has to be reinstalled every time the entity loads: left to the vanilla
 * drowned goals it does exactly that.
 */
public class LeechGoal extends Goal {

    /**
     * Scales movement speed down while out of water. A flat attribute change would slow the
     * swim as well, and the swim is the entire creature.
     */
    private static final Identifier BEACHED_ID =
            Identifier.fromNamespaceAndPath("skull", "leech_beached");

    private final Drowned mob;
    private int biteCooldown;
    private int repathCooldown;

    public LeechGoal(Drowned mob) {
        this.mob = mob;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        return SkullConfig.enabled && SkullConfig.leechEnabled;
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
        if (this.biteCooldown > 0) {
            this.biteCooldown--;
        }
        if (this.repathCooldown > 0) {
            this.repathCooldown--;
        }

        // Beached: nothing else matters until it is back in the water. Thrashing after
        // something it can never catch on land is how it ends up stranded further inland,
        // and a Leech that can bite from the sand is not a Leech.
        if (!this.mob.isInWater()) {
            setBeached(true);
            this.mob.setTarget(null);
            returnToWater();
            return;
        }
        setBeached(false);

        LivingEntity prey = this.mob.getTarget();
        if (prey == null || !prey.isAlive()) {
            return;
        }
        this.mob.getLookControl().setLookAt(prey, 30.0F, 30.0F);

        // Chasing someone who has reached dry land only strands the Leech, so it holds the
        // water and waits for them to come back.
        if (!isOverWater(prey)) {
            return;
        }

        if (this.repathCooldown <= 0) {
            this.mob.getNavigation().moveTo(prey, SkullConfig.leechChaseSpeed);
            this.repathCooldown = SkullConfig.leechRepathTicks;
        }
        bite(prey);
    }

    private void setBeached(boolean beached) {
        AttributeInstance speed = this.mob.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed == null) {
            return;
        }
        boolean applied = speed.getModifier(BEACHED_ID) != null;
        if (beached && !applied) {
            speed.addTransientModifier(new AttributeModifier(BEACHED_ID,
                    SkullConfig.leechLandSpeedScale - 1.0D,
                    AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        } else if (!beached && applied) {
            speed.removeModifier(BEACHED_ID);
        }
    }

    /**
     * Someone in a boat is not in the water themselves, so asking whether they are wet is
     * the wrong question; what matters is whether there is water beneath them.
     */
    private boolean isOverWater(LivingEntity prey) {
        if (prey.isInWater()) {
            return true;
        }
        BlockPos below = BlockPos.containing(prey.getX(), prey.getY() - 0.4D, prey.getZ());
        return this.mob.level().getFluidState(below).is(FluidTags.WATER)
                || this.mob.level().getFluidState(below.below()).is(FluidTags.WATER);
    }

    private void bite(LivingEntity prey) {
        if (this.biteCooldown > 0 || !(this.mob.level() instanceof ServerLevel level)) {
            return;
        }
        // Belt and braces: the caller has already established the Leech is swimming, but
        // the one thing this creature must never do is land a blow from dry ground.
        if (!this.mob.isInWater()) {
            return;
        }
        double reach = this.mob.getBbWidth() * 2.0F * this.mob.getBbWidth() * 2.0F
                + prey.getBbWidth();
        if (this.mob.distanceToSqr(prey.getX(), prey.getY(), prey.getZ()) > reach) {
            return;
        }
        this.mob.swing(InteractionHand.MAIN_HAND);
        this.mob.doHurtTarget(level, prey);
        this.biteCooldown = SkullConfig.leechBiteCooldown;
    }

    /** Head for the nearest water rather than wandering inland. */
    private void returnToWater() {
        if (this.repathCooldown > 0) {
            return;
        }
        BlockPos here = this.mob.blockPosition();
        BlockPos best = null;
        double nearest = Double.MAX_VALUE;
        int reach = SkullConfig.leechWaterSearchRadius;
        for (int dx = -reach; dx <= reach; dx += 2) {
            for (int dz = -reach; dz <= reach; dz += 2) {
                for (int dy = -4; dy <= 2; dy++) {
                    BlockPos candidate = here.offset(dx, dy, dz);
                    if (!this.mob.level().getFluidState(candidate).is(FluidTags.WATER)) {
                        continue;
                    }
                    double distance = candidate.distSqr(here);
                    if (distance < nearest) {
                        nearest = distance;
                        best = candidate;
                    }
                }
            }
        }
        // Searching a volume is not cheap and a stranded Leech has nowhere urgent to be, so
        // it looks again far less often than it swims -- but the cooldown is set either way,
        // or a Leech with no water in range would sweep the whole box every single tick.
        this.repathCooldown = SkullConfig.leechBeachedRepathTicks;
        if (best != null) {
            this.mob.getNavigation().moveTo(best.getX() + 0.5D, best.getY(), best.getZ() + 0.5D,
                    SkullConfig.leechBeachedSpeed);
        }
    }
}
