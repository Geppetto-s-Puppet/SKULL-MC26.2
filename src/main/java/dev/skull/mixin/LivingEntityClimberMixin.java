package dev.skull.mixin;

import dev.skull.SkullConfig;
import dev.skull.nav.SkullClimberNavigation;
import dev.skull.variant.SkullVariant;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * How each breed deals with walls and with the ground rushing up at it.
 *
 * <p>A Climber goes up sheer faces the way a spider does and ignores falls entirely. A
 * Runner is merely hard to hurt that way: it still takes fall damage, at a fifth of the
 * usual rate, which keeps a long drop meaningful without making a two-storey shortcut
 * suicidal.
 *
 * <p>Both methods live on LivingEntity rather than Zombie, so the filtering happens here.
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityClimberMixin {

    /**
     * Whether the mob counts as being on a ladder.
     *
     * <p>A planned climb no longer relies on this for movement -- see
     * {@code skull$climbTravel} -- but plenty of other vanilla code asks the question, and
     * a Climber holding a wall should answer yes. What it must not do is answer yes
     * everywhere: {@code handleOnClimbable} clamps horizontal speed to a third of walking
     * pace and replaces gravity with a slow slide for as long as this holds, and in a cave
     * there is a wall within reach of nearly every cell. Judging it from the blocks nearby
     * is what left Climbers wading around underground and drifting down the walls they
     * meant to climb.
     *
     * <p>So: yes while following a climb, and otherwise only in the honest spider case --
     * pressed into something hard enough to have collided with it, which is also what keeps
     * the vanilla "walk at the wall and go up it" fallback working when the search has
     * nothing to offer.
     */
    @Inject(method = "onClimbable", at = @At("HEAD"), cancellable = true)
    private void skull$climbAnyWall(CallbackInfoReturnable<Boolean> cir) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (!SkullConfig.enabled || !SkullConfig.climberWallClimb) {
            return;
        }
        if (!(self instanceof Zombie) || !SkullVariant.of(self).climbs()) {
            return;
        }
        if (isClinging(self) || self.horizontalCollision) {
            cir.setReturnValue(true);
        }
    }

    /**
     * Hands movement to the navigation for as long as the Climber is holding on.
     *
     * <p>Vanilla movement cannot do what a climber does. {@code handleOnClimbable} clamps
     * horizontal speed to 0.15 a tick, airborne steering supplies 0.02 a tick of
     * acceleration, and the only vertical control on offer is a fixed 0.2 upwards. Nothing
     * in that set expresses moving out from under an overhang, which is the move that gets
     * a climber round a lip -- so under vanilla rules the Climber had no way out and either
     * hung there or slid off with whatever momentum it had left.
     *
     * <p>{@code travel} is a three-line dispatcher between the fluid, elytra and air cases,
     * so standing in for it costs nothing but the air case, and the Climber is not in a
     * fluid while clinging.
     */
    @Inject(method = "travel", at = @At("HEAD"), cancellable = true)
    private void skull$climbTravel(Vec3 input, CallbackInfo ci) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (!SkullConfig.enabled || !SkullConfig.climberWallClimb) {
            return;
        }
        if (self instanceof Mob mob
                && mob.getNavigation() instanceof SkullClimberNavigation nav
                && nav.applyClingTravel()) {
            ci.cancel();
        }
    }

    private static boolean isClinging(LivingEntity self) {
        return self instanceof Mob mob
                && mob.getNavigation() instanceof SkullClimberNavigation nav
                && nav.isClinging();
    }

    @Inject(method = "causeFallDamage", at = @At("HEAD"), cancellable = true)
    private void skull$climberIgnoresFalls(double distance, float multiplier, DamageSource source,
                                           CallbackInfoReturnable<Boolean> cir) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (!SkullConfig.enabled || !SkullConfig.climberFallImmunity) {
            return;
        }
        if (self instanceof Zombie && SkullVariant.of(self).climbs()) {
            cir.setReturnValue(false);
        }
    }

    /**
     * Scales the damage multiplier rather than cancelling, so a Runner still dies to a
     * genuinely enormous drop; it just shrugs off the ones it takes on purpose.
     */
    @ModifyVariable(method = "causeFallDamage", at = @At("HEAD"), index = 3, argsOnly = true)
    private float skull$runnerSoftLanding(float multiplier) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (!SkullConfig.enabled || !dev.skull.spawn.SkullMob.isOurs(self)) {
            return multiplier;
        }
        if (self instanceof Zombie && SkullVariant.of(self).climbs()) {
            return multiplier;
        }
        return multiplier * SkullConfig.runnerFallDamageScale;
    }
}
