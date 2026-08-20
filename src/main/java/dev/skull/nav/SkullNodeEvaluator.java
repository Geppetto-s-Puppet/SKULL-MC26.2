package dev.skull.nav;

import dev.skull.SkullConfig;
import dev.skull.variant.Boldness;
import dev.skull.variant.JumpSkill;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Vanilla WalkNodeEvaluator only ever emits edges to the eight surrounding columns, so a
 * mob can climb a one-block step but can never cross a gap. This evaluator keeps every
 * vanilla edge and adds the jumps a competent player would use.
 *
 * <p>The reachable set is taken from actual movement limits rather than a hand-written
 * list: a sprint jump carries about four blocks on the flat, about three when landing a
 * block higher, and further when landing lower, while the peak of the arc is only about
 * 1.25 blocks up, which is why nothing here ever climbs more than one block in a hop.
 *
 * <p>Candidates are not restricted to the four compass directions. Rounding a route to
 * cardinal steps is exactly what stops a zombie from spotting the diagonal hop between two
 * staggered platforms, which is usually the only way up.
 */
public class SkullNodeEvaluator extends WalkNodeEvaluator {

    /** Every (dx, dz) whose length is a plausible jump, nearest first. */
    private static final int[][] JUMP_CANDIDATES = buildCandidates();

    /** Landing heights to try, in preference order: level, up one, then progressively down. */
    private static final int LANDING_UP = 1;

    private RouteJitter jitter;

    @Override
    public void prepare(PathNavigationRegion region, Mob mob) {
        super.prepare(region, mob);
        if (this.jitter == null) {
            this.jitter = new RouteJitter(mob);
        }
        this.jitter.reset();
    }

    @Override
    public int getNeighbors(Node[] out, Node node) {
        int count = super.getNeighbors(out, node);
        if (SkullConfig.jumpEdges) {
            count = addJumps(out, node, count);
        }
        if (this.jitter != null) {
            this.jitter.applyTo(out, 0, count);
        }
        return count;
    }

    /**
     * At most one jump per compass octant, and the shortest one in that octant, so the
     * search gets a spread of genuinely different options instead of a fan of near
     * duplicates all heading the same way.
     */
    private int addJumps(Node[] out, Node from, int count) {
        JumpSkill skill = skill();
        double maxSpan = skill.maxFlatSpan();
        int maxDrop = maxDrop();
        boolean[] octantUsed = new boolean[8];

        for (int[] offset : JUMP_CANDIDATES) {
            if (count >= out.length) {
                return count;
            }
            double span = Math.hypot(offset[0], offset[1]);
            if (span > maxSpan) {
                continue;
            }
            int octant = octantOf(offset[0], offset[1]);
            if (octantUsed[octant]) {
                continue;
            }
            Node landing = tryJump(from, offset[0], offset[1], span, maxDrop, skill);
            if (landing != null) {
                out[count++] = landing;
                octantUsed[octant] = true;
            }
        }
        return count;
    }

    /**
     * @return the landing node if this hop is physically available, or null if the arc is
     *         blocked, there is nothing to land on, or there was no gap worth jumping.
     */
    private Node tryJump(Node from, int dx, int dz, double span, int maxDrop, JumpSkill skill) {
        if (!isClear(from.x, from.y + 1, from.z) || !isClear(from.x, from.y + 2, from.z)) {
            return null;
        }
        int x = from.x + dx;
        int z = from.z + dz;
        if (!arcIsClear(from, dx, dz, span, x, z)) {
            return null;
        }

        // A jump one block up is the ceiling of the arc, so it is only worth trying on the
        // shorter hops; the long ones cannot reach that high.
        Node landing = landingAt(from, x, z, 0, span);
        if (landing != null) {
            return landing;
        }
        if (span <= skill.maxRisingSpan()) {
            landing = landingAt(from, x, z, LANDING_UP, span);
            if (landing != null) {
                return landing;
            }
        }
        for (int drop = 1; drop <= maxDrop; drop++) {
            landing = landingAt(from, x, z, -drop, span);
            if (landing != null) {
                return landing;
            }
        }
        return null;
    }

    /**
     * Walks the straight line between take-off and landing, requiring body and head room
     * the whole way and at least one column with no floor. The second condition is what
     * keeps this from emitting a jump edge alongside ground the mob could simply walk.
     */
    private boolean arcIsClear(Node from, int dx, int dz, double span, int landX, int landZ) {
        int samples = (int) Math.ceil(span * 2.0D);
        boolean sawGap = false;
        for (int i = 1; i < samples; i++) {
            double t = i / (double) samples;
            int x = (int) Math.floor(from.x + 0.5D + dx * t);
            int z = (int) Math.floor(from.z + 0.5D + dz * t);
            // Only the columns strictly between matter. Sampling the landing column too
            // rejects every jump that gains height, because at take-off level that column
            // is the solid block being landed on.
            if ((x == from.x && z == from.z) || (x == landX && z == landZ)) {
                continue;
            }
            PathType feet = getCachedPathType(x, from.y, z);
            if (feet != PathType.OPEN && feet != PathType.WALKABLE) {
                return false;
            }
            if (!isClear(x, from.y + 1, z)) {
                return false;
            }
            if (feet == PathType.OPEN) {
                sawGap = true;
            }
        }
        return sawGap;
    }

    private Node landingAt(Node from, int x, int z, int dy, double span) {
        int y = from.y + dy;
        if (getCachedPathType(x, y, z) != PathType.WALKABLE) {
            return null;
        }
        if (!isClear(x, y + 1, z)) {
            return null;
        }
        Node landing = getNode(x, y, z);
        if (landing.closed) {
            return null;
        }
        // BLOCKED is the constructor default, so this only initialises fresh nodes and
        // never stomps a cost the vanilla edges already assigned.
        if (landing.type == PathType.BLOCKED) {
            landing.type = PathType.WALKABLE;
            landing.costMalus = jumpCost(span, dy);
        }
        return landing;
    }

    private boolean isClear(int x, int y, int z) {
        PathType type = getCachedPathType(x, y, z);
        return type == PathType.OPEN || type == PathType.WALKABLE;
    }

    /** Long jumps are a matter of skill, not of nerve. */
    private JumpSkill skill() {
        Mob self = this.mob;
        return self == null ? JumpSkill.BASIC : JumpSkill.of(self);
    }

    /**
     * Vanilla charges one point of damage per block fallen past the safe distance, so the
     * health a zombie is willing to spend converts directly into blocks of drop.
     */
    private int maxDrop() {
        int safe = SkullConfig.safeFallDistance;
        Mob self = this.mob;
        if (self == null) {
            return safe;
        }
        float spare = Math.max(0.0F, self.getHealth() - SkullConfig.fallHealthReserve);
        // A Runner only pays a fifth of the usual damage, so the same spare health buys it
        // five times the drop. Planning has to know that or it will refuse free shortcuts.
        float scale = Math.max(0.05F, SkullConfig.runnerFallDamageScale);
        int extra = Math.round(Boldness.fall(self) * spare / scale);
        return safe + Math.min(extra, SkullConfig.maxExtraFallBlocks);
    }

    private static float jumpCost(double span, int dy) {
        float cost = (float) (SkullConfig.jumpCostBase * span);
        if (dy < 0) {
            cost += SkullConfig.fallCostPerBlock * -dy;
        } else if (dy > 0) {
            cost += SkullConfig.jumpCostBase;
        }
        return cost;
    }

    private static int octantOf(int dx, int dz) {
        return (int) Math.round(Math.atan2(dz, dx) / (Math.PI / 4.0D)) & 7;
    }

    private static int[][] buildCandidates() {
        int reach = 6;
        List<int[]> candidates = new ArrayList<>();
        for (int dx = -reach; dx <= reach; dx++) {
            for (int dz = -reach; dz <= reach; dz++) {
                double span = Math.hypot(dx, dz);
                // Below about two blocks the vanilla walk edges already cover it. The top
                // end is the expert four-block gap, which is a span of five.
                if (span < SkullConfig.minJumpSpan || span > 5.2D) {
                    continue;
                }
                candidates.add(new int[]{dx, dz});
            }
        }
        candidates.sort(Comparator.comparingDouble(o -> Math.hypot(o[0], o[1])));
        return candidates.toArray(new int[0][]);
    }
}
