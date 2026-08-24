package dev.skull.variant;

import dev.skull.SkullConfig;
import net.minecraft.world.entity.LivingEntity;

/**
 * How far one individual is willing to drop.
 *
 * <p>Vanilla charges a point of damage per block fallen past the safe distance, so the
 * health a zombie is prepared to spend converts directly into blocks of drop. A Runner only
 * pays a fifth of that, so the same spare health buys it five times the height -- and the
 * search has to know, or it refuses shortcuts the mob would take without a scratch.
 *
 * <p>Lives here because two entirely separate places need the same answer: the jump
 * evaluator, when it decides whether a landing is reachable, and {@code getMaxFallDistance},
 * which is what vanilla asks before it will hand out a descending edge at all. Those two
 * disagreeing is what left Runners able to plan a leap across a gap but not to walk off a
 * four block ledge.
 */
public final class FallNerve {

    private FallNerve() {
    }

    /** @return blocks this individual will accept dropping, safe distance included. */
    public static int maxDrop(LivingEntity entity) {
        int safe = SkullConfig.safeFallDistance;
        if (entity == null) {
            return safe;
        }
        if (entity instanceof net.minecraft.world.entity.monster.zombie.Zombie
                && SkullVariant.of(entity).climbs()) {
            return SkullConfig.climberMaxFallDistance;
        }
        float spare = Math.max(0.0F, entity.getHealth() - SkullConfig.fallHealthReserve);
        float scale = Math.max(0.05F, SkullConfig.runnerFallDamageScale);
        int extra = Math.round(Boldness.fall(entity) * spare / scale);
        return safe + Math.min(extra, SkullConfig.maxExtraFallBlocks);
    }
}
