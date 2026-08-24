package dev.skull.mixin;

import dev.skull.SkullConfig;
import dev.skull.food.Freshness;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.Consumable;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Eating something that has gone off fills you up and then takes it straight back, the way
 * rotten flesh does. The portion is not refused: going hungry or risking it is the choice.
 */
@Mixin(Consumable.class)
public abstract class ConsumableMixin {

    @Inject(method = "onConsume", at = @At("HEAD"))
    private void skull$spoiledFoodBites(Level level, LivingEntity entity, ItemStack stack,
                                        CallbackInfoReturnable<ItemStack> cir) {
        if (!SkullConfig.enabled || !SkullConfig.foodExpiry || level.isClientSide()) {
            return;
        }
        if (!(entity instanceof Player) || !Freshness.isFood(stack)) {
            return;
        }
        if (Freshness.stageOf(stack, level).isSpoiled()) {
            entity.addEffect(new MobEffectInstance(MobEffects.HUNGER,
                    SkullConfig.spoiledHungerTicks, 0, false, false, false));
            // A full day of it. Rotten food should be a decision, not a shrug.
            entity.addEffect(new MobEffectInstance(MobEffects.POISON,
                    SkullConfig.afflictionTicks, 0, false, false, false));
        }
    }
}
