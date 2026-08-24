package dev.skull.variant;

import dev.skull.SkullConfig;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;

/**
 * A breed of SKULL zombie. Which breed a zombie is comes from its UUID rather than a dice
 * roll, because the navigation has to be chosen in the constructor -- long before
 * finalizeSpawn runs -- and deriving it means both places always agree.
 */
public enum SkullVariant {

    /** Fast and fragile, and the only breed that does parkour. */
    RUNNER(
            7.5D,                           // spawn weight
            32.0D, 76.0D,                   // follow range, in blocks
            1.0D, 6.0D,                     // health, in half-hearts (0.5 - 3 hearts)
            SpeedBase.PLAYER_SPRINT, 0.8D, 1.2D,
            1.0D            // barehanded damage, in half-hearts
    ),

    /**
     * Climbs sheer walls like a spider and ignores fall damage, so indoors it can reach
     * almost anywhere. It does not jump gaps; it just keeps coming, from further away.
     */
    CLIMBER(
            2.8D,
            48.0D, 96.0D,                   // hunts across a much wider area than a Runner
            2.0D, 10.0D,                    // health, in half-hearts (1 - 5 hearts)
            SpeedBase.VANILLA_ZOMBIE, 0.8D, 1.1D,
            2.0D
    ),

    /**
     * Neither jumps gaps nor climbs walls. It thinks instead: it watches where the player
     * has been, works out where they are likely to go, and is waiting there. Rare enough
     * that meeting one should feel like being outsmarted rather than swarmed.
     */
    FLANKER(
            0.7D,
            64.0D, 120.0D,                  // has to track the player across a whole area
            4.0D, 10.0D,                    // health, in half-hearts (2 - 5 hearts)
            SpeedBase.VANILLA_ZOMBIE, 0.9D, 1.1D,
            4.0D
    ),

    /**
     * Carries a squid on its head and fishes with it. Everything about the body is
     * deliberately ordinary -- vanilla speed, vanilla pathing, no parkour, no climbing --
     * because the threat is not the zombie. It is the line: once the hook is in you, you
     * are being reeled towards it, and walking away is no longer a decision you get to make.
     *
     * <p>Rare on purpose, at a tenth of the Flanker's share.
     */
    DRAGGER(
            0.07D,
            32.0D, 64.0D,
            20.0D, 20.0D,                   // health, in half-hearts: a flat 10 hearts
            SpeedBase.VANILLA_ZOMBIE, 1.0D, 1.0D,
            1.0D                            // half a heart a hit
    );

    /** What a variant's speed fraction is measured against. */
    public enum SpeedBase {
        PLAYER_SPRINT,
        VANILLA_ZOMBIE;

        public double attribute() {
            return this == PLAYER_SPRINT
                    ? SkullConfig.playerSprintSpeedAttribute
                    : SkullConfig.vanillaZombieSpeedAttribute;
        }
    }

    private final double spawnWeight;
    private final double minFollowRange;
    private final double maxFollowRange;
    private final double minHealth;
    private final double maxHealth;
    private final SpeedBase speedBase;
    private final double minSpeedFraction;
    private final double maxSpeedFraction;
    private final double barehandedDamage;

    SkullVariant(double spawnWeight,
                 double minFollowRange, double maxFollowRange,
                 double minHealth, double maxHealth,
                 SpeedBase speedBase, double minSpeedFraction, double maxSpeedFraction,
                 double barehandedDamage) {
        this.spawnWeight = spawnWeight;
        this.minFollowRange = minFollowRange;
        this.maxFollowRange = maxFollowRange;
        this.minHealth = minHealth;
        this.maxHealth = maxHealth;
        this.speedBase = speedBase;
        this.minSpeedFraction = minSpeedFraction;
        this.maxSpeedFraction = maxSpeedFraction;
        this.barehandedDamage = barehandedDamage;
    }

    /**
     * Damage with nothing in hand. This is the ATTACK_DAMAGE base value, so anything the
     * zombie picks up adds its own attribute modifier on top automatically -- no weapon
     * needs to be special-cased, and an unknown item added later still works.
     */
    public double barehandedDamage() {
        return this.barehandedDamage;
    }

    public double rollFollowRange(RandomSource random) {
        return lerp(random, this.minFollowRange, this.maxFollowRange);
    }

    public double rollHealth(RandomSource random) {
        return lerp(random, this.minHealth, this.maxHealth);
    }

    /**
     * @return the MOVEMENT_SPEED attribute for one individual. A Runner's band comes from
     *         its jump tier, so the ones that clear the long gaps are the fast ones and a
     *         slightly slow individual is genuinely shut out of the four-block jump.
     */
    public double rollSpeedAttribute(Entity entity, RandomSource random) {
        double fraction = this == RUNNER
                ? JumpSkill.of(entity).rollSpeedFraction(random)
                : lerp(random, this.minSpeedFraction, this.maxSpeedFraction);
        return fraction * this.speedBase.attribute();
    }

    public boolean climbs() {
        return this == CLIMBER;
    }

    public boolean flanks() {
        return this == FLANKER;
    }

    public boolean drags() {
        return this == DRAGGER;
    }

    /**
     * The breed of a given zombie, stable for its whole life and available from the moment
     * the entity exists.
     */
    public static SkullVariant of(Entity entity) {
        double total = 0.0D;
        for (SkullVariant variant : values()) {
            total += variant.spawnWeight;
        }
        double pick = Boldness.variantRoll(entity) * total;
        for (SkullVariant variant : values()) {
            pick -= variant.spawnWeight;
            if (pick < 0.0D) {
                return variant;
            }
        }
        return RUNNER;
    }

    private static double lerp(RandomSource random, double min, double max) {
        return min + random.nextDouble() * (max - min);
    }
}
