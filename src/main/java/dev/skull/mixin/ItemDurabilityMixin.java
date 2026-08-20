package dev.skull.mixin;

import dev.skull.SkullConfig;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Repairable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Gear wears out far faster, and the good gear worst of all.
 *
 * <p>Kit is the usual answer to a hostile world: get diamond, stop worrying. Making the
 * best material the one that evaporates fastest turns that on its head -- a diamond sword
 * becomes something you bring out for a fight you cannot avoid, not something you swing at
 * every zombie you meet.
 *
 * <p>Every other hurtAndBreak overload delegates to the one hooked here, so this single
 * point covers tools, weapons and armour alike.
 */
@Mixin(ItemStack.class)
public abstract class ItemDurabilityMixin {

    @ModifyVariable(method = "hurtAndBreak(ILnet/minecraft/server/level/ServerLevel;"
            + "Lnet/minecraft/server/level/ServerPlayer;Ljava/util/function/Consumer;)V",
            at = @At("HEAD"), index = 1, argsOnly = true)
    private int skull$wearFaster(int amount) {
        if (!SkullConfig.enabled || amount <= 0) {
            return amount;
        }
        int multiplier = skull$isPremium((ItemStack) (Object) this)
                ? SkullConfig.premiumDurabilityMultiplier
                : SkullConfig.durabilityMultiplier;
        return amount * multiplier;
    }

    /**
     * What an item is made of is read from what repairs it, which is data rather than a
     * hard-coded list, so modded diamond and netherite gear is caught too. The name check
     * is only a fallback for items that declare no repair material at all.
     */
    @Unique
    private static boolean skull$isPremium(ItemStack stack) {
        Repairable repairable = stack.get(DataComponents.REPAIRABLE);
        if (repairable != null) {
            if (repairable.isValidRepairItem(new ItemStack(Items.DIAMOND))
                    || repairable.isValidRepairItem(new ItemStack(Items.NETHERITE_INGOT))) {
                return true;
            }
        }
        String id = stack.getItem().toString();
        return id.contains("diamond") || id.contains("netherite");
    }
}
