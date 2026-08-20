package dev.skull.mixin;

import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.GoalSelector;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Mob exposes its goal selector but not its target selector, and rebuilding a Hound means
 * stripping the wolf's own targeting as well as its behaviour.
 */
@Mixin(Mob.class)
public interface MobSelectorAccessor {

    @Accessor("targetSelector")
    GoalSelector skull$targetSelector();
}
