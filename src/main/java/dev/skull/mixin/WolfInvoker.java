package dev.skull.mixin;

import net.minecraft.core.Holder;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.entity.animal.wolf.WolfVariant;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Wolf keeps its coat setter private; a Hound needs to pick its own. */
@Mixin(Wolf.class)
public interface WolfInvoker {

    @Invoker("setVariant")
    void skull$setVariant(Holder<WolfVariant> variant);
}
