package dev.skull.dragger;

import dev.skull.SkullConfig;
import dev.skull.variant.SkullVariant;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.squid.Squid;
import net.minecraft.world.entity.monster.zombie.Drowned;
import net.minecraft.world.entity.monster.zombie.Zombie;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The Dragger and the squid it wears, treated as one creature.
 *
 * <p>They are two entities because nothing else would do: a squid renders as a squid only
 * by being one, and a vanilla client has no idea what a Dragger is. So the squid rides on
 * the zombie's head and the pair is welded together here -- it cannot be dismounted, it
 * cannot be pulled off, and neither half can outlive the other. Health is not shared,
 * which means either half can be killed to end it, and that is deliberate: the squid is the
 * part doing the fishing and it should be worth shooting.
 */
public final class Dragger {

    /** Scoreboard tags: they save with the entity and cost no registry entry. */
    public static final String BODY = "skull_dragger";
    public static final String TACKLE = "skull_dragger_squid";

    /**
     * Who is currently being dragged, and by whom.
     *
     * <p>Two lines in one victim is a mess to watch and worse to reason about -- the pulls
     * fight, the victim jitters between them, and neither Dragger can tell whether its own
     * hook still means anything. One at a time, and the rest wait.
     */
    private static final Map<UUID, UUID> CLAIMS = new ConcurrentHashMap<>();

    /** How long a squid is allowed to be riding nothing before it counts as litter. */
    private static final int ORPHAN_GRACE_TICKS = 100;

    /**
     * Whether this thread is already in the middle of ending a pair.
     *
     * <p>Every route into ending one calls the other half's removal, and that removal calls
     * straight back: killing the body discards the tackle, discarding the tackle looks up its
     * body and would discard that in turn. Without a guard the two halves take it in turns
     * forever, and the first thing anyone would notice is the server thread gone. So the
     * outermost call owns the whole cascade and every nested one steps aside -- the entities
     * are still removed either way, by the call that started it.
     */
    private static final ThreadLocal<Boolean> ENDING = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private Dragger() {
    }

    public static boolean isBody(Entity entity) {
        return SkullConfig.enabled && SkullConfig.draggerEnabled
                && entity instanceof Zombie && !(entity instanceof Drowned)
                && entity.entityTags().contains(BODY);
    }

    public static boolean isTackle(Entity entity) {
        return entity instanceof Squid && entity.entityTags().contains(TACKLE);
    }

    /** The squid on this Dragger's head, or null if it has somehow lost it. */
    public static Squid tackleOf(Zombie body) {
        for (Entity passenger : body.getPassengers()) {
            if (passenger instanceof Squid squid) {
                return squid;
            }
        }
        return null;
    }

    /** The Dragger under this squid, or null. */
    public static Zombie bodyOf(Squid tackle) {
        return tackle.getVehicle() instanceof Zombie zombie ? zombie : null;
    }

    /**
     * Fits a squid, if there is not one already. Called on load as well as on spawn, so a
     * Dragger that somehow arrives without its tackle grows a new one rather than becoming
     * an ordinary zombie with a strange head.
     */
    public static void fitTackle(Zombie body, ServerLevel level) {
        if (!SkullConfig.enabled || !SkullConfig.draggerEnabled) {
            return;
        }
        body.addTag(BODY);
        if (tackleOf(body) != null) {
            return;
        }
        Squid squid = EntityTypes.SQUID.create(level, EntitySpawnReason.MOB_SUMMONED);
        if (squid == null) {
            return;
        }
        squid.addTag(TACKLE);
        squid.setPersistenceRequired();
        // It has no business of its own. Left with its goals it swims against the mount all
        // day, which costs a tick budget and achieves nothing but jitter.
        squid.setNoAi(true);
        squid.snapTo(body.getX(), body.getEyeY(), body.getZ(), body.getYRot(), 0.0F);
        level.addFreshEntity(squid);
        // Forced, and without the usual "can this thing carry passengers" question:
        // a zombie is not built to be ridden, which is exactly why it has to be told.
        squid.startRiding(body, true, true);
    }

    /**
     * Ends the pair because one half has been removed rather than killed -- despawned,
     * discarded, {@code /kill}ed, culled by anything at all.
     *
     * <p>This is the leak that left squid standing about in fields. Natural despawn does
     * not go through {@code die}: {@code checkDespawn} calls {@code discard} straight
     * through {@code remove}, and vanilla's own removal code then ejects every passenger.
     * The Dragger vanished, the squid was left behind sitting on the ground, and because
     * the tackle is deliberately persistence-required it could never despawn on its own --
     * so it stayed there forever.
     *
     * <p>Removals that save the entity are not deaths and are ignored: a chunk unloading or
     * a dimension change writes both halves to disk together and they come back paired.
     */
    public static void partRemoved(Entity half, Entity.RemovalReason reason) {
        // shouldDestroy() is the KILLED/DISCARDED half of the enum; UNLOADED_* and
        // CHANGED_DIMENSION save instead, and must not be treated as the creature ending.
        if (!reason.shouldDestroy() || ENDING.get()) {
            return;
        }
        ENDING.set(Boolean.TRUE);
        try {
            if (half instanceof Zombie body && isBody(body)) {
                release(body.getUUID());
                // At the head of remove() the passengers are still attached, which is the
                // only reason this can still find the squid at all.
                Squid tackle = tackleOf(body);
                if (tackle != null && !tackle.isRemoved()) {
                    tackle.discard();
                }
                return;
            }
            if (half instanceof Squid tackle && isTackle(tackle)) {
                Zombie body = bodyOf(tackle);
                if (body != null && !body.isRemoved()) {
                    release(body.getUUID());
                    // Discarded, not killed. Damage-driven deaths already come through
                    // breakPair, which kills the other half properly and drops what it
                    // should; arriving here means something removed the squid outright, and
                    // answering that with loot would be a free reward for /kill.
                    body.discard();
                }
            }
        } finally {
            ENDING.set(Boolean.FALSE);
        }
    }

    /**
     * Sweeps up tackle that has come loose from any Dragger at all.
     *
     * <p>Removal hooks catch the paths this mod knows about. This catches the rest: worlds
     * saved before the leak was fixed, another mod tearing a passenger off, a squid whose
     * vehicle failed to load. A tackle squid with nothing under it is not a creature, it is
     * litter, and the only correct amount of it is none.
     *
     * <p>The age test is what stops this eating good squid: on chunk load a passenger can
     * exist for a tick or two before it is reattached to its vehicle, and a fresh tackle is
     * mounted the tick after it is added to the world.
     */
    public static void sweepOrphans(ServerLevel level) {
        for (Squid squid : level.getEntities(EntityTypes.SQUID,
                candidate -> isTackle(candidate)
                        && candidate.tickCount > ORPHAN_GRACE_TICKS
                        && !(candidate.getVehicle() instanceof Zombie))) {
            squid.discard();
        }
    }

    /**
     * Ends the pair. Called from whichever half died, and kills the other -- a Dragger with
     * no squid has nothing to fish with, and a squid with no Dragger is a squid sitting on
     * dry land.
     */
    public static void breakPair(LivingEntity half) {
        if (ENDING.get()) {
            return;
        }
        ENDING.set(Boolean.TRUE);
        try {
            if (half instanceof Zombie body && isBody(body)) {
                release(body.getUUID());
                Squid tackle = tackleOf(body);
                if (tackle != null && tackle.isAlive()) {
                    tackle.discard();
                }
                return;
            }
            if (half instanceof Squid tackle && isTackle(tackle)) {
                Zombie body = bodyOf(tackle);
                if (body != null && body.isAlive() && body.level() instanceof ServerLevel level) {
                    release(body.getUUID());
                    body.hurtServer(level, body.damageSources().generic(), Float.MAX_VALUE);
                }
            }
        } finally {
            ENDING.set(Boolean.FALSE);
        }
    }

    /** @return true if this victim is free to be hooked by the given Dragger. */
    public static boolean claim(LivingEntity prey, Zombie body) {
        UUID holder = CLAIMS.putIfAbsent(prey.getUUID(), body.getUUID());
        return holder == null || holder.equals(body.getUUID());
    }

    public static void releaseClaimOn(LivingEntity prey, Zombie body) {
        CLAIMS.remove(prey.getUUID(), body.getUUID());
    }

    /** Drops every claim this Dragger holds, wherever it was holding them. */
    public static void release(UUID body) {
        CLAIMS.values().removeIf(body::equals);
    }

    /** Whether a freshly spawned zombie should have come up a Dragger at all. */
    public static boolean wanted(Zombie zombie) {
        return SkullConfig.enabled && SkullConfig.draggerEnabled
                && SkullVariant.of(zombie).drags();
    }
}
