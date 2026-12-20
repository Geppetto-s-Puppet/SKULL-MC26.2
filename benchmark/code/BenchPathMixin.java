package dev.skull.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.skull.debug.BenchClock;
import dev.skull.gpu.FlowRouting;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.pathfinder.Path;
import org.spongepowered.asm.mixin.Mixin;

import java.util.Set;

@Mixin(value = PathNavigation.class, priority = 2000)
public abstract class BenchPathMixin {
    @WrapMethod(method = "createPath(Ljava/util/Set;IZIF)Lnet/minecraft/world/level/pathfinder/Path;")
    private Path bench$time(Set<BlockPos> goals, int regionOffset, boolean offsetUpward, int accuracy,
                            float followRange, Operation<Path> original) {
        if (!BenchClock.on) {
            return original.call(goals, regionOffset, offsetUpward, accuracy, followRange);
        }
        long served = FlowRouting.served();
        long began = System.nanoTime();
        Path path = original.call(goals, regionOffset, offsetUpward, accuracy, followRange);
        BenchClock.path(System.nanoTime() - began, FlowRouting.served() != served);
        return path;
    }
}
