package dev.skull.mixin;

import dev.skull.SkullConfig;
import net.minecraft.world.entity.monster.zombie.Zombie;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Every zombie grows up.
 *
 * <p>Baby zombies carry a large speed modifier, which throws off jump take-off timing and
 * makes them miss parkour the adults clear easily. Forcing the flag at the setter rather
 * than at spawn catches every route in: natural spawns, reinforcements, jockeys and
 * conversions all end up going through here.
 */
@Mixin(Zombie.class)
public abstract class ZombieBabyMixin {

    @ModifyVariable(method = "setBaby", at = @At("HEAD"), argsOnly = true, index = 1)
    private boolean skull$alwaysAdult(boolean baby) {
        return SkullConfig.enabled && SkullConfig.noBabies ? false : baby;
    }
}
