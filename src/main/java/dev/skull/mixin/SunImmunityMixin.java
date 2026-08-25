package dev.skull.mixin;

import dev.skull.SkullConfig;
import dev.skull.spawn.SkullMob;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * SKULL creatures do not burn in daylight, and this is the hook that actually decides it.
 *
 * <p>The mod had a hook for this already, on {@code Zombie.isSunSensitive}, and it had never
 * once worked. In 26.2 the burning moved up to {@code Mob.burnUndead}, which asks
 * {@code isSunBurnTick} -- a new environment-attribute check -- and then looks at whether
 * the head slot is occupied. It does not consult {@code isSunSensitive} at all any more.
 *
 * <p>Nobody noticed because every SKULL zombie wears a breed head, and a worn head is
 * exactly what {@code burnUndead} accepts as protection. The immunity was being provided by
 * the hat the whole time. That held right up until the Stalker, which takes its hat off to
 * hide, and promptly caught fire in the open at noon -- correctly, by the game's rules,
 * while the mod believed it had switched those rules off years ago.
 */
@Mixin(Mob.class)
public abstract class SunImmunityMixin {

    @Inject(method = "burnUndead", at = @At("HEAD"), cancellable = true)
    private void skull$neverBurn(CallbackInfo ci) {
        if (SkullConfig.enabled && SkullConfig.sunImmune
                && SkullMob.isOurs((Entity) (Object) this)) {
            ci.cancel();
        }
    }
}
