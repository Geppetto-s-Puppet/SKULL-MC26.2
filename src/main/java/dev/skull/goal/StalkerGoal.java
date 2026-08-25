package dev.skull.goal;

import dev.skull.SkullConfig;
import dev.skull.hunt.Census;
import dev.skull.variant.SkullVariant;
import dev.skull.variant.VariantHead;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.player.Player;

import java.util.EnumSet;

/**
 * The Stalker is only ever visible on purpose.
 *
 * <p>It has two states and no middle. Most of its life it is in the dark: invisible, and
 * with its head taken off, because an invisible creature still renders whatever it is
 * wearing -- a Stalker that kept its head on would be a head, floating, coming towards you,
 * which is a worse and much sillier thing than what is intended. The invisibility is the
 * kind that gives off swirls, so it is not literally nothing: someone paying attention has
 * a shimmer to notice, and someone who is not, does not.
 *
 * <p>It shows itself for three reasons. It has nothing to hunt, so there is nobody to hide
 * from. Something has hurt it -- so it is found, and there is nothing left to gain. Or it is
 * close enough to reach you, at which point being seen costs it nothing and being seen is
 * much the more frightening of the two.
 *
 * <p>Everything about how it gets to that point is the Climber's, unchanged. The Stalker is
 * not a new way of reaching a player; it is the same way, arriving without warning.
 *
 * <p>Carries no goal flags, so it runs alongside whatever the body is doing rather than
 * competing for control of it. All it does is decide what the creature looks like.
 */
public class StalkerGoal extends Goal {

    private final Zombie mob;

    /** The state actually applied to the entity, and whether anything has been applied yet. */
    private boolean assault;
    private boolean applied;

    /**
     * Game time of the last hit taken. Game time and not {@code tickCount}, because tickCount
     * restarts at zero every time the chunk reloads -- which would read as "hurt just now"
     * and reveal every Stalker in the world for five seconds after every chunk load.
     */
    private long hurtAt = Long.MIN_VALUE / 4;

    public StalkerGoal(Zombie mob) {
        this.mob = mob;
        setFlags(EnumSet.noneOf(Flag.class));
    }

    @Override
    public boolean canUse() {
        return SkullConfig.enabled && SkullConfig.stalkerCloaks;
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
        // Switched off mid-life, whether by the config or by the goal being replaced. Leaving
        // a creature permanently invisible and permanently bare-headed would outlast the
        // decision that made it so.
        if (this.applied && !this.assault) {
            reveal();
            this.applied = false;
        }
    }

    @Override
    public void tick() {
        long now = this.mob.level().getGameTime();
        // hurtTime is set to ten on every hit and counts down, so polling it every tick
        // cannot miss one, and it needs no hook into the damage path to find out.
        if (this.mob.hurtTime > 0) {
            this.hurtAt = now;
        }

        // Hiding is something it does while hunting. With nothing to hunt there is nothing
        // to hide from, so it walks about visible like anything else -- which also means an
        // idle Stalker is wearing its head, and a Stalker wearing its head is a Stalker the
        // player gets to see before it ever starts working.
        boolean wanted = this.mob.getTarget() == null
                || now - this.hurtAt <= SkullConfig.stalkerAssaultAfterHurt
                || preyWithinReach();
        if (this.applied && wanted == this.assault) {
            return;
        }
        this.assault = wanted;
        this.applied = true;
        if (wanted) {
            reveal();
        } else {
            hide();
        }
    }

    /**
     * Whether anything worth showing itself for is close enough to be worth showing to.
     *
     * <p>Prey, not "the thing it is currently chasing". A Stalker that only revealed itself
     * for its own target would be brushed past unnoticed by anyone it had not got round to
     * noticing yet, which is the one thing this creature must never do.
     *
     * <p>Three sources, cheapest first. Its target, which is free. Then the nearest player,
     * which walks a list of a handful and is always exactly current -- and players are the
     * case that has to be exact, because a player walking into a Stalker is the whole scene.
     * Then everything else alive and edible, out of the shared census, which is up to half a
     * second stale in where it thinks things are.
     */
    private boolean preyWithinReach() {
        double range = SkullConfig.stalkerAssaultRange;
        LivingEntity quarry = this.mob.getTarget();
        if (quarry != null && quarry.isAlive() && this.mob.distanceToSqr(quarry) <= range * range) {
            return true;
        }
        Player nearby = this.mob.level().getNearestPlayer(this.mob, range);
        if (nearby != null && !nearby.isSpectator() && !nearby.isCreative()) {
            return true;
        }
        if (!(this.mob.level() instanceof ServerLevel level)) {
            return false;
        }
        this.sawPrey = false;
        Census.of(level).forEachPreyNear(this.mob.getX(), this.mob.getY(), this.mob.getZ(),
                range, candidate -> this.sawPrey = true);
        return this.sawPrey;
    }

    /** Set by the census callback. A field rather than an array, to allocate nothing per tick. */
    private boolean sawPrey;

    private void hide() {
        VariantHead.unequip(this.mob);
        this.mob.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY,
                MobEffectInstance.INFINITE_DURATION, 0, false, true, false));
    }

    private void reveal() {
        this.mob.removeEffect(MobEffects.INVISIBILITY);
        VariantHead.equip(this.mob, SkullVariant.STALKER);
    }

    /** @return what this Stalker is doing, for the debug command. */
    public String describe() {
        return this.assault ? "ASSAULT" : "STEALTH";
    }
}
