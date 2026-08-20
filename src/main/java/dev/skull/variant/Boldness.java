package dev.skull.variant;

import dev.skull.SkullConfig;
import net.minecraft.world.entity.Entity;

import java.util.UUID;

/**
 * Per-individual nerve, derived from the entity's UUID rather than stored.
 *
 * <p>Deriving instead of storing means a zombie keeps the same personality across saves
 * and reloads without any NBT of its own, and two zombies standing on the same cliff will
 * reliably disagree about whether to jump.
 */
public final class Boldness {

    private static final long FALL_SALT = 0x9E3779B97F4A7C15L;
    private static final long JUMP_SALT = 0x85EBCA6B0F1D3A77L;
    private static final long COMPOSURE_SALT = 0xC2B2AE3D27D4EB4FL;
    private static final long VARIANT_SALT = 0x165667B19E3779F9L;
    private static final long STRENGTH_SALT = 0x27D4EB2F165667C5L;

    private Boldness() {
    }

    /** 0 = never takes avoidable fall damage, 1 = will spend almost all its health on a shortcut. */
    public static float fall(Entity entity) {
        return unitHash(entity.getUUID(), FALL_SALT);
    }

    /** 0 = only makes jumps it cannot miss, 1 = attempts anything theoretically possible. */
    public static float jump(Entity entity) {
        return unitHash(entity.getUUID(), JUMP_SALT);
    }

    /**
     * 0 = charges in at full speed and jumps from the middle of the take-off block,
     * 1 = squares up to the gap, trims its speed, and leaves from the very edge.
     *
     * <p>This is the difference between a zombie that slides off a corner and one that
     * lands a four block jump, and it is deliberately not correlated with speed: a fast
     * careless one and a slow precise one are both common.
     */
    public static float composure(Entity entity) {
        return unitHash(entity.getUUID(), COMPOSURE_SALT);
    }

    /**
     * Composure as the navigation actually uses it: lifted off the floor so nobody is
     * hopeless at simple jumps, then raised further the longer this zombie has been
     * locked onto the same victim.
     *
     * @param focusTicks ticks of unbroken pursuit of the current target
     */
    public static float effective(Entity entity, int focusTicks) {
        float floor = SkullConfig.composureFloor;
        float lifted = floor + (1.0F - floor) * composure(entity);
        float focus = Math.min(1.0F, focusTicks / (float) Math.max(1, SkullConfig.focusFullTicks))
                * SkullConfig.focusComposureGain;
        return Math.min(1.0F, lifted + focus);
    }

    /** Uniform 0..1 used to pick the breed. Stable from the moment the entity exists. */
    public static float variantRoll(Entity entity) {
        return unitHash(entity.getUUID(), VARIANT_SALT);
    }

    /** Whether this individual carries the hidden Strength I. */
    public static boolean hasStrength(Entity entity) {
        return unitHash(entity.getUUID(), STRENGTH_SALT) < SkullConfig.strengthChance;
    }

    private static float unitHash(UUID id, long salt) {
        long h = id.getMostSignificantBits() ^ Long.rotateLeft(id.getLeastSignificantBits(), 32) ^ salt;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return (float) ((h >>> 40) / (double) (1 << 24));
    }
}
