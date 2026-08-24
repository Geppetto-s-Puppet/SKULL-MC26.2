package dev.skull.mixin;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * The box vanilla measures a melee blow against. It is not simply the bounding box -- a
 * passenger's is clipped to where it is really sitting -- and it is protected, so reusing
 * vanilla's own answer needs this rather than a reimplementation that would drift.
 */
@Mixin(LivingEntity.class)
public interface LivingEntityHitboxInvoker {

    @Invoker("getHitbox")
    AABB skull$hitbox();
}
