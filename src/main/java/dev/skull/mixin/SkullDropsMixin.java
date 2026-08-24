package dev.skull.mixin;

import dev.skull.SkullConfig;
import dev.skull.spawn.SkullMob;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Killing the horde is not supposed to be a living.
 *
 * <p>Rotten flesh turns a night of being hunted into a food supply, which works directly
 * against food going off. Equipment and the rare vegetable drops are left alone: those are
 * finds, not income. Every spawnAtLocation overload funnels into this one, so a single
 * hook catches the lot.
 */
@Mixin(Entity.class)
public abstract class SkullDropsMixin {

    @Inject(method = "spawnAtLocation(Lnet/minecraft/server/level/ServerLevel;"
            + "Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/phys/Vec3;)"
            + "Lnet/minecraft/world/entity/item/ItemEntity;",
            at = @At("HEAD"), cancellable = true)
    private void skull$noFleshDrops(ServerLevel level, ItemStack stack, Vec3 offset,
                                    CallbackInfoReturnable<Object> cir) {
        if (!SkullConfig.enabled || !SkullConfig.suppressFleshDrops) {
            return;
        }
        if (!SkullMob.isOurs((Entity) (Object) this)) {
            return;
        }
        if (stack.is(Items.ROTTEN_FLESH)) {
            cir.setReturnValue(null);
        }
    }
}
