package dev.skull.debug;

import dev.skull.SkullMod;
import dev.skull.spawn.SkullMob;
import dev.skull.variant.SkullVariant;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;

/**
 * The bits every probe needs: somewhere flat and loaded to run in, a clean slate to run on,
 * and creatures of a known breed to run with.
 *
 * <p>Three probes had grown their own copies of all of this, which is how the flow probe came
 * to be tested against a world still full of the load probe's leftovers -- and to fail for
 * that reason while looking like a pathfinding fault.
 */
public final class ProbeArena {

    /** Blocks of clear air above the floor of every arena. */
    public static final int HEADROOM = 6;

    /**
     * How far from the world spawn every arena is built.
     *
     * <p>Far enough to be somewhere nobody has ever been. A probe lays down a slab of stone
     * and force-loads the chunks under it, which is fine in empty terrain and considerably
     * less fine through the middle of somebody's city -- and running these against a real
     * save is exactly what they are for. It also keeps the local wildlife out of the
     * experiment: the Dragger probe once hooked a pig that simply lived there.
     */
    private static final int AWAY = 8192;

    private ProbeArena() {
    }

    /** Marks the bait, so that the next run can tell it from anything that lives here. */
    public static final String BAIT_TAG = "skull_probe_bait";

    /**
     * Clears out every SKULL mob and every piece of probe bait in the level.
     *
     * <p>A dev server with no player on it never despawns anything: vanilla culls by distance
     * from a player, and with nobody there the check does nothing at all. So the population of
     * every previous run is still standing about, and a probe that does not clear it is
     * measuring, or colliding with, work it did not ask for.
     *
     * <p>The bait matters as much as the horde and is easier to forget, because it is not one
     * of ours and does not look like litter. Every run leaves its victims standing exactly
     * where the next run will put its own, persistence-required so they never leave -- and the
     * Dragger probe duly hooked a pig from three runs ago, at the right place, of the right
     * type, and failed on the identity check with every other sign saying the hook worked.
     */
    public static int purgeOurs(ServerLevel level) {
        List<Entity> doomed = new ArrayList<>();
        for (Entity entity : level.getAllEntities()) {
            if (entity instanceof Mob mob && SkullMob.isOurs(mob)) {
                doomed.add(entity);
            } else if (entity.entityTags().contains(BAIT_TAG)) {
                doomed.add(entity);
            } else if (entity instanceof Mob mob && mob.isNoAi()) {
                // Bait from before the tag existed, and from any probe that forgot it. A
                // creature standing perfectly still with its brain switched off is not
                // something the world produces on its own; it is always something a probe
                // put there.
                doomed.add(entity);
            }
        }
        for (Entity entity : doomed) {
            entity.discard();
        }
        if (!doomed.isEmpty()) {
            SkullMod.LOG.info("[SKULL] probe: cleared {} mobs left over from earlier runs",
                    doomed.size());
        }
        return doomed.size();
    }

    /**
     * A flat, force-loaded platform, well above the terrain so nothing can walk round
     * underneath it.
     *
     * @param sealed walls it in, so a route cannot leave the arena and come back round.
     *               Whatever terrain happens to sit beside the arena at this height is not
     *               what any of these probes is testing, and a field big enough to see it
     *               will happily route through it.
     * @return the centre of the floor; creatures stand one block above this.
     */
    public static BlockPos platform(ServerLevel level, BlockPos near, int lift, int half,
                                    boolean sealed) {
        BlockPos origin = platform(level, near, lift, half);
        if (sealed) {
            for (int step = -half; step <= half; step++) {
                for (int dy = 1; dy <= HEADROOM; dy++) {
                    level.setBlockAndUpdate(origin.offset(step, dy, -half),
                            Blocks.STONE.defaultBlockState());
                    level.setBlockAndUpdate(origin.offset(step, dy, half),
                            Blocks.STONE.defaultBlockState());
                    level.setBlockAndUpdate(origin.offset(-half, dy, step),
                            Blocks.STONE.defaultBlockState());
                    level.setBlockAndUpdate(origin.offset(half, dy, step),
                            Blocks.STONE.defaultBlockState());
                }
            }
        }
        return origin;
    }

    public static BlockPos platform(ServerLevel level, BlockPos near, int lift, int half) {
        BlockPos origin = new BlockPos(near.getX() + AWAY,
                Math.min(level.getMaxY() - 30, near.getY() + lift), near.getZ() + AWAY);
        for (int cx = (origin.getX() - half) >> 4; cx <= (origin.getX() + half) >> 4; cx++) {
            for (int cz = (origin.getZ() - half) >> 4; cz <= (origin.getZ() + half) >> 4; cz++) {
                level.setChunkForced(cx, cz, true);
                // Forcing a chunk only files a ticket; the generating happens later, on
                // another thread. Somewhere already explored that costs nothing and is
                // invisible -- but out here the ground has never existed, so without this the
                // slab is written to chunks that are not there, every write is silently
                // dropped, and the first creature spawned falls through the world.
                level.getChunk(cx, cz);
            }
        }
        clearArena(level, origin, half);
        for (int dx = -half; dx <= half; dx++) {
            for (int dz = -half; dz <= half; dz++) {
                level.setBlockAndUpdate(origin.offset(dx, 0, dz), Blocks.STONE.defaultBlockState());
                // Six blocks of headroom, not three. A Dragger fires from a squid riding on
                // its head, which puts the muzzle nearly four blocks up, so a low ceiling of
                // leftover hillside means every shot hits a wall on the tick it is fired --
                // and reads as the hook being broken.
                for (int dy = 1; dy <= HEADROOM; dy++) {
                    level.setBlockAndUpdate(origin.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                }
            }
        }
        return origin;
    }

    /**
     * Empties the arena of everything living that is not a player.
     *
     * <p>Not just SKULL mobs. Whatever happens to live where the arena lands is a variable
     * nobody chose, and a probe that spawns one pig and finds two is a probe whose result
     * means nothing -- which is precisely how the Dragger probe came to report that its hook
     * had taken the wrong victim.
     *
     * <p>Worth calling twice: once when the arena is laid down, and again on the tick the
     * probe puts its own creatures in. Generating a chunk spawns its animals, and a freshly
     * added entity is not visible to a world query for a tick or two -- so the first sweep
     * runs before the wildlife it is meant to remove has finished arriving.
     */
    public static void clearArena(ServerLevel level, BlockPos origin, int half) {
        AABB box = new AABB(origin.getX() - half, origin.getY() - 4, origin.getZ() - half,
                origin.getX() + half, origin.getY() + HEADROOM + 4, origin.getZ() + half);
        for (Entity entity : level.getEntitiesOfClass(LivingEntity.class, box,
                candidate -> !(candidate instanceof Player))) {
            entity.discard();
        }
    }

    /**
     * A zombie of a named breed.
     *
     * <p>Breed comes from the UUID, so the only way to order one is to keep creating them
     * until the right sort turns up. Probes need this because a test that spawns "a zombie"
     * gets a random breed, and the breeds behave deliberately differently -- which makes for a
     * test that fails one run in four, for the right reason, which is the worst kind.
     */
    public static Zombie drawBreed(ServerLevel level, SkullVariant wanted) {
        for (int attempt = 0; attempt < 6000; attempt++) {
            Zombie zombie = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
            if (zombie == null) {
                return null;
            }
            if (SkullVariant.of(zombie) == wanted) {
                return zombie;
            }
            zombie.discard();
        }
        return null;
    }

    /**
     * Something to be hunted.
     *
     * <p>Emphatically not invulnerable. {@code Mob.getTarget} runs its answer through
     * {@code canAttack}, which asks {@code canBeSeenAsEnemy}, which is false for anything
     * invulnerable -- so an invulnerable pig is a pig that nothing can be said to be hunting,
     * and every system in this mod that keys off "who is being hunted" quietly sees nothing.
     */
    public static Pig bait(ServerLevel level, BlockPos at, float health) {
        Pig pig = EntityTypes.PIG.create(level, EntitySpawnReason.COMMAND);
        if (pig == null) {
            return null;
        }
        pig.snapTo(at.getX() + 0.5D, at.getY(), at.getZ() + 0.5D, 0.0F, 0.0F);
        pig.addTag(BAIT_TAG);
        pig.setPersistenceRequired();
        pig.setNoAi(true);
        if (health > 0.0F) {
            pig.setHealth(health);
        }
        level.addFreshEntity(pig);
        return pig;
    }
}
