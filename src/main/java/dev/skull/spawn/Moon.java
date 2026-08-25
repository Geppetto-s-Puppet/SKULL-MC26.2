package dev.skull.spawn;

import dev.skull.SkullConfig;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.MoonPhase;

/**
 * The calendar the horde keeps.
 *
 * <p>Vanilla's moon is eight days from one full moon to the next and means almost nothing:
 * a slightly higher spawn cap in a slime chunk and a better chance of a skeleton with a
 * bow. Here it is the whole shape of a week. The moon fills a quarter every night, the
 * population it will carry fills with it, and on the fourth night -- the full one -- the
 * horde is allowed to take a building apart. Every other night it can only come at what is
 * already open.
 *
 * <p>Four days rather than eight because a week of build-up is a week of nothing happening.
 * Three quiet nights to prepare and one that answers for them is a rhythm a player can
 * actually plan around, and short enough that the first one arrives while they still care.
 *
 * <p>The cycle is read off the overworld clock rather than the game time, deliberately, and
 * the other way round from {@link Grace}. This is the sky: it is what the day count says it
 * is, so {@code /time set} moves it exactly as it moves sunrise, and every dimension shares
 * the one overworld clock rather than keeping a private moon.
 *
 * <p><b>The sky itself is not moved by any of this.</b> This is a server-side mod, and the
 * moon a client draws is computed on the client from its own copy of the time -- so what
 * hangs over the player still follows vanilla's eight-day phases. {@code /skull moon} is
 * the honest answer to which night it actually is.
 */
public final class Moon {

    private Moon() {
    }

    /** Days since the world began, on the overworld clock. */
    public static long day(Level level) {
        return Math.floorDiv(level.getOverworldClockTime(), MoonPhase.PHASE_LENGTH);
    }

    /** Nights from one full moon to the next. */
    public static int cycle() {
        return Math.max(1, SkullConfig.moonCycleDays);
    }

    /**
     * Where today falls in the cycle: zero is the thinnest moon and {@link #cycle()} minus
     * one is the full one.
     *
     * <p>The full moon sits at the end rather than the start so that a new world begins at
     * the bottom of the ramp and works its way up. Day one being the worst night of the
     * cycle would put it inside the settling-in window nobody is spawning during anyway.
     */
    public static int position(Level level) {
        return (int) Math.floorMod(day(level), cycle());
    }

    /**
     * Tonight's share of the full moon's population.
     *
     * <p>Not a straight ramp, and not the moon's actual brightness either. The nights up to
     * the last are an equal division of <em>half</em> the ceiling -- so on a four night cycle
     * they run a sixth, a third, a half -- and then the full moon doubles the night before
     * it. The last step is the whole point: a curve that climbs evenly makes the full moon
     * the top of a ramp everybody saw coming, where doubling it makes it an event. Three
     * nights of watching the numbers creep up and then one that is worth twice the last.
     *
     * <p>On an eight night cycle the same rule gives sevenths of the half, so the first night
     * is a fourteenth of the ceiling and the seventh is half of it -- a longer, shallower
     * climb to the same cliff.
     */
    public static double share(Level level) {
        if (!SkullConfig.moonCycle) {
            return 1.0D;
        }
        int cycle = cycle();
        int position = position(level);
        if (cycle == 1 || position == cycle - 1) {
            return 1.0D;
        }
        return 0.5D * (position + 1) / (cycle - 1);
    }

    /** Whether tonight is the full moon. True always if the cycle is switched off. */
    public static boolean isFull(Level level) {
        return !SkullConfig.moonCycle || position(level) == cycle() - 1;
    }

    /** The one night in four the ordinary horde goes through walls rather than round. */
    public static boolean siegeNight(Level level) {
        return isFull(level) && isDark(level);
    }

    /**
     * How many of ours this level will carry right now.
     *
     * <p>The configured cap is the full-moon ceiling and every other night is a share of it,
     * rounded down -- a cycle that does not divide evenly should lose the fraction rather
     * than round a night up into the next one.
     */
    public static int crowdCap(Level level) {
        int ceiling = SkullConfig.localCrowdCap;
        if (!SkullConfig.moonScalesCrowdCap || ceiling <= 0 || level == null) {
            return ceiling;
        }
        return Math.max(1, (int) Math.floor(ceiling * share(level)));
    }

    /**
     * Night, and in a dimension that has one.
     *
     * <p>The Nether and the End have a fixed time, so they have no night of their own and
     * {@code isDarkOutside} is false in them forever -- which on its own would mean a zombie
     * carried through a portal could never break anything again. They borrow the overworld's
     * night instead, which is the same clock the moon is already read from.
     */
    private static boolean isDark(Level level) {
        if (!level.dimensionType().hasFixedTime()) {
            return level.isDarkOutside();
        }
        MinecraftServer server = level.getServer();
        if (server == null) {
            return false;
        }
        ServerLevel overworld = server.overworld();
        return overworld != null && overworld.isDarkOutside();
    }

    /**
     * Says which night it is, once, when the server comes up.
     *
     * <p>Because the sky cannot be made to say it. A four-night moon that only exists on
     * the server is a rule the player has no way of reading, and an operator restarting a
     * server should not have to type a command to find out whether tonight is the night the
     * walls stop working.
     */
    public static void announce(MinecraftServer server) {
        ServerLevel overworld = server.overworld();
        if (overworld == null) {
            return;
        }
        dev.skull.SkullMod.LOG.info("[SKULL] moon: {}", describe(overworld));
        dev.skull.SkullMod.LOG.info("[SKULL] tonight: crowd cap {}, ordinary horde breaks blocks {}",
                crowdCap(overworld),
                dev.skull.siege.Breakables.breachingTonight(overworld) ? "yes" : "no");
        long grace = Grace.remaining(overworld);
        if (grace > 0L) {
            dev.skull.SkullMod.LOG.info(
                    "[SKULL] new world: nothing of ours spawns for another {} minutes",
                    grace / 1200L);
        }
    }

    /**
     * What the client is drawing in the sky right now.
     *
     * <p>The server cannot ask a client anything, but it does not have to: the moon a client
     * draws is worked out from the same clock the server sends it, through the same
     * data-driven attribute this reads. So this is not an estimate of what the player sees,
     * it is the same number their machine computed -- and it is vanilla's eight night
     * calendar, which is exactly why it is worth printing next to ours.
     */
    public static MoonPhase skyPhase(Level level) {
        return level.environmentAttributes().getValue(
                EnvironmentAttributes.MOON_PHASE, level.getRespawnData().pos());
    }

    /** One line of plain English, for {@code /skull moon}. */
    public static String describe(Level level) {
        int position = position(level);
        return "day " + day(level)
                + ", night " + (position + 1) + " of " + cycle()
                + ", horde at " + (int) Math.round(share(level) * 100.0D) + "% of full moon"
                + (isFull(level) ? " (FULL MOON)" : "")
                + " -- sky shows " + skyPhase(level).getSerializedName()
                + " (vanilla's own eight night cycle, which the client draws and we cannot move)";
    }
}
