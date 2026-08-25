package dev.skull.nav;

import dev.skull.SkullConfig;
import dev.skull.variant.FallNerve;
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

    /** The four corner hops, which are too short for the candidate list to carry. */
    private static final int[][] CORNERS = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    /** Landing heights to try, in preference order: level, up one, then progressively down. */
    private static final int LANDING_UP = 1;

    /**
     * How much longer the second jump in a direction has to be than the first. Without a
     * gap between them the pair is two near-identical hops and the long option is wasted.
     */
    private static final double SECOND_JUMP_RATIO = 1.6D;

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
     * Two jumps per compass octant: the shortest available, and one distinctly longer.
     *
     * <p>One per octant was cheaper and quietly wrong. Candidates are tried nearest first,
     * so a two-block hop anywhere in the north-easterly quadrant consumed the octant and
     * suppressed the four-block diagonal in the same quadrant -- and on a staggered course
     * the long diagonal is routinely the only edge that goes anywhere. Keeping a second,
     * genuinely different option per direction is what makes those routes findable without
     * turning the neighbour set into a fan of near-duplicates.
     */
    private int addJumps(Node[] out, Node from, int count) {
        JumpSkill skill = skill();
        double maxSpan = skill.maxFlatSpan();
        int maxDrop = FallNerve.maxDrop(this.mob);

        count = addCornerHops(out, from, count, maxDrop);

        int[] hits = new int[8];
        double[] firstSpan = new double[8];
        int filled = 0;

        for (int[] offset : JUMP_CANDIDATES) {
            if (count >= out.length) {
                return count;
            }
            // Every octant already has both its options, so nothing further along the list
            // can be used. Worth checking explicitly: the candidate list is eighty entries
            // long and this runs for every node A* expands, so the tail of it was being
            // walked -- with an atan2 per entry -- purely to reject it.
            if (filled == 8) {
                return count;
            }
            double span = Math.hypot(offset[0], offset[1]);
            if (span > maxSpan) {
                // Sorted by span, so the first one that is too long means the rest are too.
                return count;
            }
            int octant = octantOf(offset[0], offset[1]);
            if (hits[octant] >= 2) {
                continue;
            }
            if (hits[octant] == 1 && span < firstSpan[octant] * SECOND_JUMP_RATIO) {
                continue;
            }
            Node landing = tryJump(from, offset[0], offset[1], span, maxDrop, skill);
            if (landing != null) {
                out[count++] = landing;
                if (hits[octant] == 0) {
                    firstSpan[octant] = span;
                }
                if (++hits[octant] == 2) {
                    filled++;
                }
            }
        }
        return count;
    }

    /**
     * The hop across a corner, from one block to the one touching it only diagonally.
     *
     * <p>Nothing else in the system can produce this move. Vanilla will only take a
     * diagonal when both squares beside it are walkable, which over a corner gap they are
     * not, and the jump candidates start at nearly two blocks because below that the
     * vanilla walk edges normally suffice. A staircase of offset blocks is therefore a wall
     * to a Runner that can clear a four-block gap, which is the sort of thing that reads as
     * the pathfinding being broken rather than the zombie being bad at parkour.
     */
    private int addCornerHops(Node[] out, Node from, int count, int maxDrop) {
        if (!SkullConfig.cornerHops) {
            return count;
        }
        if (!isClear(from.x, from.y + 1, from.z) || !isClear(from.x, from.y + 2, from.z)) {
            return count;
        }
        double span = Math.sqrt(2.0D);
        for (int[] corner : CORNERS) {
            if (count >= out.length) {
                return count;
            }
            int dx = corner[0];
            int dz = corner[1];
            PathType sideX = getCachedPathType(from.x + dx, from.y, from.z);
            PathType sideZ = getCachedPathType(from.x, from.y, from.z + dz);
            // The body has to fit through the corner, and at least one side has to be a
            // hole -- if both are ground this is an ordinary diagonal step and vanilla has
            // already emitted it.
            if (!passable(sideX) || !passable(sideZ)) {
                continue;
            }
            if (sideX != PathType.OPEN && sideZ != PathType.OPEN) {
                continue;
            }
            if (!isClear(from.x + dx, from.y + 1, from.z)
                    || !isClear(from.x, from.y + 1, from.z + dz)) {
                continue;
            }
            Node landing = landingAt(from, from.x + dx, from.z + dz, 0, span);
            if (landing == null) {
                landing = landingAt(from, from.x + dx, from.z + dz, LANDING_UP, span);
            }
            for (int drop = 1; landing == null && drop <= maxDrop; drop++) {
                landing = landingAt(from, from.x + dx, from.z + dz, -drop, span);
            }
            if (landing != null) {
                out[count++] = landing;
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
        return passable(getCachedPathType(x, y, z));
    }

    private static boolean passable(PathType type) {
        return type == PathType.OPEN || type == PathType.WALKABLE;
    }

    /** Long jumps are a matter of skill, not of nerve. */
    private JumpSkill skill() {
        Mob self = this.mob;
        return self == null ? JumpSkill.BASIC : JumpSkill.of(self);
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
                // Below about two blocks the vanilla walk edges and the corner hops above
                // already cover it. The top end is the expert four-block gap, span five.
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
