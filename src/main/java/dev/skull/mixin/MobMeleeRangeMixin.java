package dev.skull.mixin;

import dev.skull.SkullConfig;
import dev.skull.variant.SkullVariant;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Drowned;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Makes ENTITY_INTERACTION_RANGE mean something on the breeds that reach further.
 *
 * <p>It reads like the obvious way to give a mob a longer reach, and it is what the
 * attribute is called, but a mob never consults it: {@code Mob.isWithinMeleeAttackRange}
 * takes the reach from whatever is in its hand, and bare-handed falls back to a constant
 * {@code DEFAULT_ATTACK_REACH} of about 0.83 blocks. Only players go through
 * {@code AttackRange.defaultFor}, which is the one place the attribute is read. Setting it
 * on a Flanker was writing a number nothing ever looked at.
 *
 * <p>Every living thing carries this attribute at a default of 3.0, so the breed is checked
 * rather than the value -- otherwise every SKULL creature would silently gain the reach.
 * The attribute is still what is read, so it remains tunable in place.
 *
 * <p>The reach is applied the way vanilla applies its own: inflate the attacker box and
 * intersect. The extra distance is therefore measured off the hitbox rather than the eyes,
 * which is what makes a Flanker land the blow from where it looks like it should.
 */
@Mixin(Mob.class)
public abstract class MobMeleeRangeMixin {

    @Shadow
    protected abstract AABB getAttackBoundingBox(double reach);

    @Inject(method = "isWithinMeleeAttackRange", at = @At("HEAD"), cancellable = true)
    private void skull$attributeReach(LivingEntity target, CallbackInfoReturnable<Boolean> cir) {
        if (!SkullConfig.enabled || !SkullConfig.attributeMeleeRange) {
            return;
        }
        double reach = skull$reachOf((Mob) (Object) this);
        if (reach <= 0.0D) {
            return;
        }
        AABB hitbox = ((LivingEntityHitboxInvoker) target).skull$hitbox();
        cir.setReturnValue(getAttackBoundingBox(reach).intersects(hitbox));
    }

    /** @return the widened reach for this creature, or a non-positive number for none. */
    private static double skull$reachOf(Mob self) {
        if (!(self instanceof Zombie zombie) || zombie instanceof Drowned) {
            return -1.0D;
        }
        if (!SkullVariant.of(zombie).longReach()) {
            return -1.0D;
        }
        AttributeInstance instance = zombie.getAttribute(Attributes.ENTITY_INTERACTION_RANGE);
        return instance == null ? SkullConfig.flankerInteractionRange : instance.getValue();
    }
}
