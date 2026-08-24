package dev.skull.variant;

import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;

/**
 * How good an individual Runner actually is at parkour.
 *
 * <p>This is skill, not nerve. In Minecraft a two-block gap is trivial, a three-block gap
 * is something any competent player clears with a sprint jump and essentially never
 * misses, and a four-block gap is an expert move -- as is a three-block gap onto a block
 * one higher, which costs about the same. Five blocks, and four blocks onto a rise, are
 * beyond anyone without a speed potion, so nothing here ever attempts them.
 *
 * <p>Speed follows from the tier rather than the other way round. A Runner does not jump
 * further because it was handed extra speed; the ones that can make the long jumps are the
 * quick ones, and an individual a shade slower than a sprinting player finds the four-block
 * gap permanently just out of reach.
 */
public enum JumpSkill {

    /** Clears a two-block gap. The slowest of them still matches a sprinting player. */
    BASIC(0.20D, 3.05D, 3.05D, 1.00D, 1.08D),

    /** Clears a three-block gap, the everyday sprint jump. */
    COMPETENT(0.60D, 4.05D, 3.05D, 1.05D, 1.15D),

    /** Clears a four-block gap, and a three-block gap onto a rise. */
    EXPERT(1.00D, 5.05D, 4.05D, 1.12D, 1.25D);

    private final double cumulativeShare;
    private final double maxFlatSpan;
    private final double maxRisingSpan;
    private final double minSpeedFraction;
    private final double maxSpeedFraction;

    JumpSkill(double cumulativeShare, double maxFlatSpan, double maxRisingSpan,
              double minSpeedFraction, double maxSpeedFraction) {
        this.cumulativeShare = cumulativeShare;
        this.maxFlatSpan = maxFlatSpan;
        this.maxRisingSpan = maxRisingSpan;
        this.minSpeedFraction = minSpeedFraction;
        this.maxSpeedFraction = maxSpeedFraction;
    }

    /** Longest level jump, centre to centre. A gap of N empty blocks is a span of N+1. */
    public double maxFlatSpan() {
        return this.maxFlatSpan;
    }

    /** Longest jump that may also land a block higher. */
    public double maxRisingSpan() {
        return this.maxRisingSpan;
    }

    public double rollSpeedFraction(RandomSource random) {
        return this.minSpeedFraction + random.nextDouble() * (this.maxSpeedFraction - this.minSpeedFraction);
    }

    /**
     * Shares work out to every Runner clearing a two-block gap, four in five clearing
     * three blocks, and two in five clearing four.
     */
    public static JumpSkill of(Entity entity) {
        double roll = Boldness.jump(entity);
        for (JumpSkill skill : values()) {
            if (roll < skill.cumulativeShare) {
                return skill;
            }
        }
        return EXPERT;
    }
}
