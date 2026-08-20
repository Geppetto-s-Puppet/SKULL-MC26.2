package dev.skull.mixin;

import dev.skull.SkullConfig;
import dev.skull.nav.SkullClimberNavigation;
import dev.skull.nav.SkullFlankerNavigation;
import dev.skull.nav.SkullGroundNavigation;
import dev.skull.variant.SkullVariant;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Zombie does not override {@code createNavigation}, so the swap has to happen on Mob and
 * be filtered down to zombies here.
 *
 * <p>This runs from the constructor, well before finalizeSpawn, which is exactly why the
 * breed is derived from the UUID instead of rolled: it has to be knowable this early.
 */
@Mixin(Mob.class)
public abstract class MobNavigationMixin {

    @Inject(method = "createNavigation", at = @At("RETURN"), cancellable = true)
    private void skull$useSkullNavigation(Level level, CallbackInfoReturnable<PathNavigation> cir) {
        if (!SkullConfig.enabled) {
            return;
        }
        if (!((Object) this instanceof Zombie zombie)) {
            return;
        }
        PathNavigation navigation = switch (SkullVariant.of(zombie)) {
            case CLIMBER -> new SkullClimberNavigation(zombie, level);
            case FLANKER -> new SkullFlankerNavigation(zombie, level);
            default -> new SkullGroundNavigation(zombie, level);
        };
        cir.setReturnValue(navigation);
    }

    /**
     * The walk evaluator asks the mob how far it can drop before it will hand out a
     * descending edge. A Climber takes no fall damage, so telling the truth here is what
     * turns "there is no way down from this roof" into a route.
     */
    @Inject(method = "getMaxFallDistance", at = @At("HEAD"), cancellable = true)
    private void skull$climberFallReach(CallbackInfoReturnable<Integer> cir) {
        if (!SkullConfig.enabled || !SkullConfig.climberFallImmunity) {
            return;
        }
        if ((Object) this instanceof Zombie zombie && SkullVariant.of(zombie).climbs()) {
            cir.setReturnValue(SkullConfig.climberMaxFallDistance);
        }
    }
}
