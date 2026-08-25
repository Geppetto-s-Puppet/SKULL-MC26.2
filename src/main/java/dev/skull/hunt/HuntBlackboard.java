package dev.skull.hunt;

import dev.skull.SkullConfig;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What the Flankers collectively know about one player.
 *
 * <p>Individual cleverness does not produce a pincer. If every Flanker reasons on its own
 * it reasons identically, picks the same best spot, and they end up queueing. So the
 * thinking lives here, once per victim, and the Flankers bid against a shared board: the
 * moment one takes the best post, the next one is pushed onto the second-best, which is a
 * different job. Division of labour falls out of the claim, not out of any code that
 * assigns roles.
 *
 * <p>None of this is privileged information. The trail is where the player has actually
 * been, the heat map is which places they keep coming back to, and the bearing is where
 * the other zombies already are. A patient observer would have all of it.
 */
public final class HuntBlackboard {

    private static final Map<UUID, HuntBlackboard> BOARDS = new ConcurrentHashMap<>();

    /** Coarse cell size for the heat map, as a bit shift. Four blocks is plenty. */
    private static final int CELL_SHIFT = 2;

    private final UUID playerId;
    private final Deque<Vec3> trail = new ArrayDeque<>();
    private final Map<Long, Float> revisits = new HashMap<>();
    private final Map<Long, UUID> claims = new HashMap<>();
    private final Map<Long, Integer> claimExpiry = new HashMap<>();

    /**
     * The shortlist of places worth waiting, surveyed once for this victim rather than once
     * per Flanker. See {@link PostScout}.
     */
    private List<PostScout.Post> posts = List.of();

    /**
     * When it was last surveyed. A long, because as an int seeded to the minimum the first
     * subtraction overflows negative and the survey then never runs at all -- silently, with
     * every Flanker falling back to having no post.
     */
    private long surveyedAt = Long.MIN_VALUE / 4;

    private Vec3 position = Vec3.ZERO;
    private Vec3 eyePosition = Vec3.ZERO;
    private Vec3 look = new Vec3(0.0D, 0.0D, 1.0D);
    private Vec3 heading = Vec3.ZERO;
    private Vec3 pressureBearing = Vec3.ZERO;
    private int pressureCount;

    private HuntBlackboard(UUID playerId) {
        this.playerId = playerId;
    }

    public static HuntBlackboard of(ServerPlayer player) {
        return BOARDS.computeIfAbsent(player.getUUID(), HuntBlackboard::new);
    }

    /** @return the board for this player if one exists, without creating one. */
    public static HuntBlackboard existing(UUID playerId) {
        return BOARDS.get(playerId);
    }

    public static void tickAll(MinecraftServer server) {
        long now = server.getTickCount();
        // At most one survey anywhere per pass. A survey is the single most expensive thing
        // this mod does on the server thread, and four players coming due together would put
        // four of them in one tick; spreading them costs a few seconds of freshness on a
        // number that is already a hundred ticks old.
        boolean surveyed = false;
        for (ServerLevel level : server.getAllLevels()) {
            for (ServerPlayer player : level.players()) {
                HuntBlackboard board = of(player);
                board.update(level, player);
                if (!surveyed && board.wanted() && board.surveyDue(now)) {
                    board.survey(level, now);
                    surveyed = true;
                }
            }
        }
        BOARDS.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
    }

    private boolean surveyDue(long now) {
        return now - this.surveyedAt >= SkullConfig.postSurveyInterval;
    }

    /**
     * Whether anything is scheming about this player at all.
     *
     * <p>Flankers are the rarest breed in the mod by more than an order of magnitude, so on
     * most boards, most of the time, this is what stops the survey -- and the pressure
     * sweep it depends on -- from running at all. Nobody pays for the clever behaviour on a
     * night when nothing clever turned up.
     */
    private boolean wanted() {
        return this.flankersInterested > 0;
    }

    /**
     * Flankers announce themselves rather than being counted. They are rare, they already
     * ask for a post on their own timer, and sweeping the level to find them would cost more
     * than the survey it was meant to avoid.
     */
    public void noticeFlanker() {
        this.flankersInterested = SkullConfig.postSurveyInterval * 2;
    }

    private int flankersInterested;

    private void survey(ServerLevel level, long now) {
        this.surveyedAt = now;
        this.posts = PostScout.survey(level, this);
    }

    /** The shortlist as it stands, possibly empty if nothing has been surveyed yet. */
    public List<PostScout.Post> posts() {
        return this.posts;
    }

    /** Forces a fresh survey on the next pass, for when a Flanker needs one now. */
    public void invalidatePosts() {
        this.surveyedAt = Long.MIN_VALUE / 4;
    }

    /**
     * The entity a sight test should ignore, which is the player whose eyes it is: excluding
     * the Flanker instead let it see through itself, and needing a Flanker at all was part of
     * why this was per-Flanker work in the first place.
     */
    public net.minecraft.world.entity.Entity viewer(ServerLevel level) {
        return level.getPlayerByUUID(this.playerId);
    }

    private void update(ServerLevel level, ServerPlayer player) {
        if (this.flankersInterested > 0) {
            this.flankersInterested -= SkullConfig.blackboardInterval;
        }
        this.position = player.position();
        this.eyePosition = player.getEyePosition();
        this.look = player.getLookAngle();

        this.trail.addLast(this.position);
        while (this.trail.size() > SkullConfig.trailLength) {
            this.trail.removeFirst();
        }
        this.heading = this.trail.size() < 2
                ? Vec3.ZERO
                : this.position.subtract(this.trail.peekFirst());
        if (this.heading.lengthSqr() > 1.0E-4D) {
            this.heading = this.heading.normalize();
        }

        // Somewhere the player keeps returning to is somewhere worth waiting.
        long cell = cellOf(this.position);
        this.revisits.merge(cell, 1.0F, Float::sum);
        this.revisits.replaceAll((key, value) -> value * SkullConfig.revisitDecay);
        this.revisits.values().removeIf(value -> value < 0.05F);

        // Only the survey reads the pressure bearing, and only a Flanker reads the survey.
        // Without this gate every player paid for a sixty-four block sweep of the horde,
        // several times a second, to compute a number nothing was going to look at.
        if (wanted()) {
            updatePressure(level, player);
        }
        expireClaims();
    }

    /** Mean direction the ordinary zombies are pressing from, seen from the player. */
    private void updatePressure(ServerLevel level, ServerPlayer player) {
        AABB box = player.getBoundingBox().inflate(SkullConfig.pressureRadius);
        List<Zombie> nearby = level.getEntitiesOfClass(Zombie.class, box, Zombie::isAlive);
        Vec3 sum = Vec3.ZERO;
        int count = 0;
        for (Zombie zombie : nearby) {
            Vec3 offset = zombie.position().subtract(this.position);
            if (offset.lengthSqr() < 1.0E-4D) {
                continue;
            }
            sum = sum.add(offset.normalize());
            count++;
        }
        this.pressureCount = count;
        this.pressureBearing = count == 0 ? Vec3.ZERO : sum.scale(1.0D / count);
    }

    private void expireClaims() {
        this.claimExpiry.replaceAll((cell, ticks) -> ticks - 1);
        this.claimExpiry.entrySet().removeIf(entry -> {
            if (entry.getValue() <= 0) {
                this.claims.remove(entry.getKey());
                return true;
            }
            return false;
        });
    }

    // --- claims ---------------------------------------------------------------

    /** @return true if somebody other than this Flanker already holds the post. */
    public boolean isTaken(long cell, UUID flanker) {
        UUID holder = this.claims.get(cell);
        return holder != null && !holder.equals(flanker);
    }

    public void claim(long cell, UUID flanker) {
        this.claims.put(cell, flanker);
        this.claimExpiry.put(cell, SkullConfig.claimTicks);
    }

    public void release(UUID flanker) {
        this.claims.entrySet().removeIf(entry -> entry.getValue().equals(flanker));
    }

    // --- readings -------------------------------------------------------------

    public Vec3 position() {
        return this.position;
    }

    public Vec3 eyePosition() {
        return this.eyePosition;
    }

    public Vec3 look() {
        return this.look;
    }

    /** Unit vector along the player's recent travel, or zero when they are loitering. */
    public Vec3 heading() {
        return this.heading;
    }

    public Vec3 pressureBearing() {
        return this.pressureBearing;
    }

    public int pressureCount() {
        return this.pressureCount;
    }

    /** How strongly the player keeps returning to the cell containing this point. */
    public float revisitWeight(Vec3 point) {
        return this.revisits.getOrDefault(cellOf(point), 0.0F);
    }

    public UUID playerId() {
        return this.playerId;
    }

    public static long cellOf(Vec3 point) {
        long x = (long) Math.floor(point.x) >> CELL_SHIFT;
        long y = (long) Math.floor(point.y) >> CELL_SHIFT;
        long z = (long) Math.floor(point.z) >> CELL_SHIFT;
        return (x & 0x1FFFFF) | ((y & 0x1FFFFF) << 21) | ((z & 0x1FFFFF) << 42);
    }
}
