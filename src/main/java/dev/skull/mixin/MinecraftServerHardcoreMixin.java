package dev.skull.mixin;

import dev.skull.SkullConfig;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The mod is a hardcore experience whether or not the world was created as one.
 *
 * <p>Overriding the server's answer rather than the saved world flag also gets the client
 * the hardcore hearts, because that flag travels in the login packet and is read straight
 * from here.
 */
@Mixin(MinecraftServer.class)
public abstract class MinecraftServerHardcoreMixin {

    @Inject(method = "isHardcore", at = @At("HEAD"), cancellable = true)
    private void skull$alwaysHardcore(CallbackInfoReturnable<Boolean> cir) {
        if (SkullConfig.enabled && SkullConfig.forceHardcore) {
            cir.setReturnValue(true);
        }
    }
}
