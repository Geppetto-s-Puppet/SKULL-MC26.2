package dev.skull.nav;

import dev.skull.SkullConfig;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.pathfinder.Node;

/**
 * Gives each zombie its own slightly different opinion of what a route costs.
 *
 * <p>Without this every zombie runs the identical search against the identical target and
 * therefore walks the identical line, so a place with three ways up gets a single-file
 * queue on one of them. A small per-individual bias on cell costs is enough to split them
 * across the alternatives while leaving any clearly-best route still clearly best.
 *
 * <p>The bias is a hash of the mob and the cell rather than a random draw, so a given
 * zombie keeps the same opinion every time it re-plans. Re-rolling per search would make
 * it dither between routes instead of committing to one.
 */
final class RouteJitter {

    private final long seed;
    private final IntOpenHashSet applied = new IntOpenHashSet();

    RouteJitter(Mob mob) {
        this.seed = mob == null ? 0L : mob.getUUID().getLeastSignificantBits();
    }

    void reset() {
        this.applied.clear();
    }

    /**
     * Adds this individual's bias to any of the freshly produced neighbours it has not
     * already biased. Applied after the caller has finished assigning costs, because
     * vanilla overwrites costMalus when it accepts a node.
     */
    void applyTo(Node[] nodes, int from, int to) {
        double strength = SkullConfig.routeJitter;
        if (strength <= 0.0D) {
            return;
        }
        for (int i = from; i < to; i++) {
            Node node = nodes[i];
            if (node == null || !this.applied.add(node.hashCode())) {
                continue;
            }
            node.costMalus += (float) (noise(node.x, node.y, node.z) * strength);
        }
    }

    /** Deterministic 0..1 from the mob seed and a cell. */
    private double noise(int x, int y, int z) {
        long h = this.seed;
        h ^= x * 0x9E3779B97F4A7C15L;
        h ^= y * 0xC2B2AE3D27D4EB4FL;
        h ^= z * 0x165667B19E3779F9L;
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        return (h >>> 40) / (double) (1 << 24);
    }
}
