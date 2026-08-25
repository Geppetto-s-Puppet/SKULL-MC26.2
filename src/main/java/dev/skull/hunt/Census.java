package dev.skull.hunt;

import dev.skull.SkullConfig;
import dev.skull.spawn.SkullMob;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.golem.AbstractGolem;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityTypeTest;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * One sweep of the level, shared by everything that used to sweep for itself.
 *
 * <p>This is the single largest thing standing between this mod and a horde. Four separate
 * systems each wanted to know what was nearby, and each asked the world directly, per mob,
 * inside its own tick: a Hound swept a forty-eight block box every tick to find its pack, a
 * zombie with no player in range swept a fifty-six block box for livestock, the spawner
 * swept for wolves, the field builder swept for victims. Every one of those is a query whose
 * cost rises with the number of entities in the box -- and in a horde, the things in the box
 * are mostly the other members of the horde. The whole arrangement was quietly quadratic,
 * and it got quadratic at exactly the population where it mattered.
 *
 * <p>So it is done once. A single pass over the level's living entities, bucketed into a
 * coarse grid, and every caller reads out of it. The pass is O(n) and it happens on a timer
 * rather than per mob, so a thousand zombies cost one sweep between them rather than a
 * thousand sweeps. Nothing here is clever; it is just paid for once instead of n times.
 *
 * <p>The data is up to {@link SkullConfig#censusInterval} ticks stale, which is fine for
 * every question asked of it -- who is worth hunting, how crowded is it here, which Hounds
 * are in this pack. All of those tolerate half a second. What they do not tolerate is being
 * asked a thousand times. Callers still read live positions off the entities they get back,
 * and still have to check {@link LivingEntity#isAlive()}, because an entry can outlive the
 * entity by up to one interval.
 */
public final class Census {

    /** Bucket size as a bit shift. Sixteen blocks, so a bucket is a chunk column. */
    private static final int CELL_SHIFT = 4;

    private static final Map<ResourceKey<Level>, Census> BY_LEVEL = new ConcurrentHashMap<>();

    /** SKULL mobs, bucketed. Used for crowding questions and the spawn caps. */
    private final Long2ObjectMap<List<Mob>> ours = new Long2ObjectOpenHashMap<>();

    /** Everything else worth eating, bucketed. Players are not in here -- see {@link #forEachPreyNear}. */
    private final Long2ObjectMap<List<LivingEntity>> prey = new Long2ObjectOpenHashMap<>();

    /** Hounds by the id of what they are hunting, in a stable order the whole pack agrees on. */
    private final Map<Integer, List<Wolf>> packs = new java.util.HashMap<>();

    /** Who is being hunted, for deciding where a flow field is worth solving. */
    private final Map<Integer, Hunted> hunted = new java.util.HashMap<>();

    private int ourCount;

    /**
     * When it was last built. A long, and seeded well inside the range rather than at the
     * minimum: as an int at {@code Integer.MIN_VALUE}, the very first {@code now - builtAtTick}
     * overflows to a negative number, the staleness test never passes, and the census is
     * never built at all -- silently, with every caller quietly reading an empty index.
     */
    private long builtAtTick = Long.MIN_VALUE / 4;

    private Census() {
    }

    public static Census of(ServerLevel level) {
        return BY_LEVEL.computeIfAbsent(level.dimension(), key -> new Census());
    }

    /**
     * Rebuilds any level whose census has gone stale. Called once per tick from the mod's
     * own tick hook, before anything that reads it.
     */
    public static void tick(MinecraftServer server) {
        if (!SkullConfig.enabled) {
            return;
        }
        int now = server.getTickCount();
        for (ServerLevel level : server.getAllLevels()) {
            Census census = of(level);
            if (now - census.builtAtTick >= SkullConfig.censusInterval) {
                census.rebuild(level, now);
            }
        }
    }

    public static void forget() {
        BY_LEVEL.clear();
    }

    private void clear() {
        this.ours.clear();
        this.prey.clear();
        this.packs.clear();
        this.hunted.clear();
        this.ourCount = 0;
    }

    /**
     * The one pass. Everything any caller wants is decided here, from the same look at each
     * entity, because looking at an entity twice is the cost this class exists to remove.
     */
    private void rebuild(ServerLevel level, long now) {
        clear();
        // An idle dimension costs nothing to sweep: the entity lookup only walks sections
        // that are loaded, and with nobody there almost none are. So there is deliberately
        // no "skip empty levels" test -- a force-loaded arena with no player standing in it
        // still ticks its mobs, and they still need to know what is around them.
        this.builtAtTick = now;

        for (LivingEntity entity : level.getEntities(EntityTypeTest.forClass(LivingEntity.class),
                LivingEntity::isAlive)) {
            if (entity instanceof Player) {
                // Players are found through the level's own nearest-player query, which is
                // already a walk over a handful of entries and always current.
                continue;
            }
            if (entity instanceof Mob mob && SkullMob.isOurs(mob)) {
                this.ourCount++;
                bucket(this.ours, mob.getX(), mob.getZ()).add(mob);
                LivingEntity target = mob.getTarget();
                if (target != null && target.isAlive() && !skipAsQuarry(target)) {
                    this.hunted.merge(target.getId(), new Hunted(target, target.blockPosition(), 1),
                            Hunted::merge);
                    if (mob instanceof Wolf hound) {
                        this.packs.computeIfAbsent(target.getId(), key -> new ArrayList<>())
                                .add(hound);
                    }
                }
                continue;
            }
            if (rankOf(entity) != RANK_NONE) {
                bucket(this.prey, entity.getX(), entity.getZ()).add(entity);
            }
        }

        // A pack has to agree on the order without talking, and every member sorting the
        // same list the same way is how. Doing it here means it is sorted once for the pack
        // rather than once per member per tick.
        for (List<Wolf> pack : this.packs.values()) {
            pack.sort(Comparator.comparingInt(Wolf::getId));
        }
    }

    private static boolean skipAsQuarry(LivingEntity target) {
        return target instanceof Player player && (player.isSpectator() || player.isCreative());
    }

    // --- reading ---------------------------------------------------------------------

    /** How many SKULL mobs are within this radius. The spawn caps are built on this. */
    public int oursWithin(double x, double y, double z, double radius) {
        int count = 0;
        double squared = radius * radius;
        int reach = bucketReach(radius);
        int cx = cell(x);
        int cz = cell(z);
        for (int dx = -reach; dx <= reach; dx++) {
            for (int dz = -reach; dz <= reach; dz++) {
                List<Mob> bucket = this.ours.get(key(cx + dx, cz + dz));
                if (bucket == null) {
                    continue;
                }
                for (Mob mob : bucket) {
                    if (!mob.isAlive()) {
                        continue;
                    }
                    if (mob.distanceToSqr(x, y, z) <= squared) {
                        count++;
                    }
                }
            }
        }
        return count;
    }

    /** Every non-player candidate victim within range, live entities only. */
    public void forEachPreyNear(double x, double y, double z, double radius,
                                Consumer<LivingEntity> action) {
        double squared = radius * radius;
        int reach = bucketReach(radius);
        int cx = cell(x);
        int cz = cell(z);
        for (int dx = -reach; dx <= reach; dx++) {
            for (int dz = -reach; dz <= reach; dz++) {
                List<LivingEntity> bucket = this.prey.get(key(cx + dx, cz + dz));
                if (bucket == null) {
                    continue;
                }
                for (LivingEntity candidate : bucket) {
                    if (candidate.isAlive() && candidate.distanceToSqr(x, y, z) <= squared) {
                        action.accept(candidate);
                    }
                }
            }
        }
    }

    /**
     * The Hounds hunting this victim, in the order every one of them will compute. Empty
     * rather than null, and never modified by callers.
     */
    public List<Wolf> packFor(LivingEntity quarry) {
        List<Wolf> pack = quarry == null ? null : this.packs.get(quarry.getId());
        return pack == null ? List.of() : pack;
    }

    /**
     * One victim being hunted: who, where they were when the census ran, and how many are
     * after them.
     *
     * <p>Carrying the entity and not just the position is what lets a flow field be matched
     * back to the thing it was solved for. Matching on position alone quietly fails for
     * anything that moves: by the time a field is scanned and solved the victim has walked
     * several blocks, the seed no longer looks like the goal, and every mob falls back to A*
     * -- which is exactly the failure that made the field look useless in the first load test.
     */
    public record Hunted(LivingEntity entity, BlockPos at, int hunters) {

        Hunted merge(Hunted other) {
            // Keep the fresher position, add the counts.
            return new Hunted(other.entity(), other.at(), this.hunters + other.hunters());
        }
    }

    /** Every victim currently being hunted, keyed by entity id. */
    public Map<Integer, Hunted> hunted() {
        return this.hunted;
    }

    public int ourCount() {
        return this.ourCount;
    }

    // --- ranking ---------------------------------------------------------------------

    public static final int RANK_PLAYER = 0;
    public static final int RANK_VILLAGER = 1;
    /** Iron and snow golems: the village's answer to us, and the thing that hits back. */
    public static final int RANK_GUARD = 2;
    public static final int RANK_FRIENDLY = 3;
    public static final int RANK_NONE = Integer.MAX_VALUE;

    /**
     * The preference order, in one place because two callers need to agree on it: the
     * census, deciding what is worth indexing, and the retarget goal, deciding between what
     * it finds.
     */
    public static int rankOf(LivingEntity candidate) {
        if (candidate instanceof Player player) {
            return player.isSpectator() || player.isCreative() ? RANK_NONE : RANK_PLAYER;
        }
        if (candidate instanceof AbstractVillager) {
            return SkullConfig.targetVillagers ? RANK_VILLAGER : RANK_NONE;
        }
        // Never a squid. A Dragger wears one, and a horde that mobs its own tackle is both
        // absurd to watch and a way for a Dragger to be killed by its own side.
        if (candidate instanceof net.minecraft.world.entity.animal.squid.Squid) {
            return RANK_NONE;
        }
        // A golem is not livestock and must not be ranked with it. Every target goal that
        // would have made a creature answer a blow was removed on purpose -- ranked
        // preference has to be decided in one place -- which means a zombie being beaten to
        // death by an iron golem will not turn round unless the ranking tells it to. This is
        // where it is told: above the animals, below the villagers it is guarding, so a
        // horde in a village goes for the people and deals with the golem in its way.
        if (candidate instanceof AbstractGolem) {
            return SkullConfig.targetFriendlyMobs ? RANK_GUARD : RANK_NONE;
        }
        // Friendly means everything else that is not hostile and not one of ours.
        if (candidate instanceof Mob && !(candidate instanceof Enemy) && !SkullMob.isOurs(candidate)) {
            return SkullConfig.targetFriendlyMobs ? RANK_FRIENDLY : RANK_NONE;
        }
        return RANK_NONE;
    }

    /**
     * How much further away a player may be than this kind of victim before the victim is
     * taken instead, squared -- because the distances it is applied to are squared too.
     *
     * <p>Rank on its own is an absolute order, and an absolute order is what made every
     * creature in the mod ignore the villager it was standing next to because a player was
     * eighty blocks away through a hill. Reluctance turns the order into a price: a player
     * is still preferred, but only up to a point, and past that point the horde takes what
     * is in front of it. One is the player's own, which is what makes everything else a
     * multiple of it.
     */
    public static double reluctanceOf(int rank) {
        double factor = switch (rank) {
            case RANK_PLAYER -> 1.0D;
            case RANK_VILLAGER -> SkullConfig.villagerPreference;
            case RANK_GUARD -> SkullConfig.guardPreference;
            case RANK_FRIENDLY -> SkullConfig.friendlyPreference;
            default -> Double.POSITIVE_INFINITY;
        };
        return factor * factor;
    }

    // --- buckets ---------------------------------------------------------------------

    private static <T> List<T> bucket(Long2ObjectMap<List<T>> map, double x, double z) {
        return map.computeIfAbsent(key(cell(x), cell(z)), unused -> new ArrayList<>(4));
    }

    /**
     * How many buckets either side a query of this radius has to look at.
     *
     * <p>Rounded up, in buckets. Rounding the radius up in <em>blocks</em> and then shifting
     * -- which is a floor -- is not the same thing and is wrong for every radius that is not
     * a multiple of the bucket size: a five block query came out as zero buckets, so it only
     * ever looked in the asker's own bucket and missed anything a step over the line. A
     * twenty-eight block one came out as one bucket instead of two, which quietly cost the
     * targeting a slice of its range in every direction.
     *
     * <p>One is enough for anything up to a whole bucket because the asker can sit at most
     * fifteen blocks into its own: {@code floor((15 + r) / 16)} never exceeds
     * {@code ceil(r / 16)}.
     */
    private static int bucketReach(double radius) {
        return (int) Math.ceil(radius / (double) (1 << CELL_SHIFT));
    }

    private static int cell(double coordinate) {
        return (int) Math.floor(coordinate) >> CELL_SHIFT;
    }

    private static long key(int cx, int cz) {
        return ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
    }
}
