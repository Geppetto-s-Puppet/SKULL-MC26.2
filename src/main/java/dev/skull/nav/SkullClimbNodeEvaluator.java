package dev.skull.nav;

import dev.skull.SkullConfig;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2FloatOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;

/**
 * A search graph in which a wall is a floor.
 *
 * <p>Vanilla wall-climbing navigation never plans a climb: it runs an ordinary ground
 * search and, if that finds nothing, walks the mob straight at its quarry in the hope that
 * bumping into things is enough. A spider therefore climbs what is already in its face and
 * nothing else.
 *
 * <p>The previous attempt here bolted climb edges onto the vanilla walk edges and then let
 * vanilla expand the mid-air nodes that resulted, which it does by looking for somewhere to
 * fall to. Half the graph above the ground was therefore made of edges leading back down,
 * and a route along a wall could not be expressed at all. This version splits the two
 * cases: a cell with a floor under it is a walking cell and gets the whole vanilla
 * treatment, while a cell held by a wall or a roof is a climbing cell and gets climbing
 * moves only -- up, down, along, and around a lip in either direction.
 *
 * <p>The other half of the fix is {@link #getStart()}. Vanilla starts a search from the
 * ground beneath an airborne mob, so every re-plan while a Climber was half way up a wall
 * handed it a route that began below its own feet: it would turn round, drop off, and start
 * again. A held Climber now starts from where it actually is.
 */
public class SkullClimbNodeEvaluator extends WalkNodeEvaluator {

    private static final int[][] LATERAL = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private static final int[][] DIAGONAL = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    private RouteJitter jitter;

    /**
     * Whether each cell has something to hold on to, remembered for the search.
     *
     * <p>The question costs up to twenty-six block lookups and gets asked about the same
     * cell once for every neighbour it has, which on a wall is fifteen times over. Without
     * this the answer alone is most of the cost of planning a climb.
     */
    private final Long2ByteOpenHashMap holds = new Long2ByteOpenHashMap();

    /**
     * The highest price ever put on each cell during this search.
     *
     * <p>Node objects are shared with the vanilla walk evaluator, which keeps writing to
     * them: it re-prices cells with {@code Math.max} so their cost can only ever rise, and
     * stamps -1 on the ones it walks past looking for a landing. A* rewrites a node's link
     * whenever it finds a cheaper way in, so a cost that is allowed to fall lets a node
     * become reachable through one of its own descendants -- a loop in the chain of links,
     * and a path reconstruction that never returns. Vanilla's monotonic rule is the reason
     * that never happens to it, and this is how the climbing prices keep the same promise.
     */
    private final Long2FloatOpenHashMap prices = new Long2FloatOpenHashMap();

    /** Scratch position for the block lookups in {@link #isSolid}. */
    private final BlockPos.MutableBlockPos probe = new BlockPos.MutableBlockPos();

    @Override
    public void prepare(PathNavigationRegion region, Mob mob) {
        super.prepare(region, mob);
        if (this.jitter == null) {
            this.jitter = new RouteJitter(mob);
        }
        this.jitter.reset();
        this.holds.clear();
        this.prices.clear();
    }

    @Override
    public void done() {
        super.done();
        this.holds.clear();
        this.prices.clear();
    }

    /**
     * Vanilla walks downwards from an airborne mob until it finds ground and starts the
     * search there. For anything that falls, that is right. For something hanging off a
     * wall it is the single most destructive thing in the whole system: every re-plan --
     * and an attack goal re-plans every few ticks -- produced a path whose first node was
     * on the floor, so the Climber let go and started over, forever.
     */
    @Override
    public Node getStart() {
        Mob self = this.mob;
        if (self != null && !self.onGround() && SkullConfig.climberWallClimb) {
            int x = Mth.floor(self.getX());
            int y = Mth.floor(self.getY() + 0.001D);
            int z = Mth.floor(self.getZ());
            if (fits(x, y, z) && hasHold(x, y, z)) {
                return getStartNode(new BlockPos(x, y, z));
            }
        }
        return super.getStart();
    }

    @Override
    public int getNeighbors(Node[] out, Node node) {
        boolean grounded = getCachedPathType(node.x, node.y, node.z) != PathType.OPEN;
        int count = grounded ? super.getNeighbors(out, node) : 0;
        if (SkullConfig.climberWallClimb) {
            count = addClingEdges(out, node, count, grounded);
        }
        if (this.jitter != null) {
            this.jitter.applyTo(out, 0, count);
        }
        return count;
    }

    /**
     * @param grounded whether this cell has a floor. A walking cell only needs the moves
     *                 that get it off the ground, since vanilla has already supplied every
     *                 way of staying on it; a hanging cell needs the whole set, because
     *                 vanilla supplied nothing it can use.
     */
    private int addClingEdges(Node[] out, Node from, int count, boolean grounded) {
        int x = from.x;
        int y = from.y;
        int z = from.z;
        if (!hasHold(x, y, z)) {
            return count;
        }

        double climb = SkullConfig.climbCostPerBlock;
        double along = SkullConfig.ceilingCostPerBlock;

        // From a cell with a floor, only moves onto cells without one are worth adding:
        // everywhere a walk could reach, vanilla has already offered.
        boolean airOnly = grounded;

        count = emit(out, count, x, y + 1, z, climb, airOnly);
        for (int[] side : LATERAL) {
            // Rising diagonally is walked as an L, so one of its two corners has to be
            // clear: up and then across, or across and then up.
            count = emitEither(out, count, x + side[0], y + 1, z + side[1],
                    x, y + 1, z,
                    x + side[0], y, z + side[1], climb, airOnly);
        }
        for (int[] side : LATERAL) {
            // Level, and out-and-down. The second is what comes out from under a shelf and
            // what rounds an inside corner; without it an overhang is a dead end.
            //
            // These matter from the floor too, and leaving them off there is why a Climber
            // could never start a ceiling crawl: stepping off a ledge into the space under
            // a roof is a sideways move onto a cell with nothing beneath it, and vanilla
            // will not offer that -- it treats a floorless cell as somewhere to fall from
            // and looks for the landing instead.
            count = emit(out, count, x + side[0], y, z + side[1], along, airOnly);
            count = emitEither(out, count, x + side[0], y - 1, z + side[1],
                    x + side[0], y, z + side[1],
                    x, y - 1, z, along, airOnly);
        }
        for (int[] corner : DIAGONAL) {
            // Round the corner of whatever is being held. Without this a climber cannot get
            // from one face of a pillar to the next at all: the two cells are diagonal
            // neighbours, and the cell between them on one side is the pillar itself while
            // the one on the other side hangs off its corner with nothing to hold -- so
            // neither is a stop on the way, and only the diagonal is the move. Going all
            // the way round a column, which is the obvious way past anything on one side of
            // it, was simply not in the graph.
            count = emitEither(out, count, x + corner[0], y, z + corner[1],
                    x + corner[0], y, z,
                    x, y, z + corner[1], along, airOnly);
        }
        if (grounded) {
            return count;
        }

        count = emit(out, count, x, y - 1, z, along, false);
        return addDropEdge(out, count, x, y, z);
    }

    /**
     * Letting go. A Climber takes no fall damage, so dropping off a wall onto the floor is
     * a legitimate move and often the only sane way down from a ceiling -- which is exactly
     * what "crawl overhead, then land next to them" is made of. The cost is flat, because
     * the fall itself is free; the height A* already charges as distance is what stops it
     * choosing an absurd one.
     */
    private int addDropEdge(Node[] out, int count, int x, int y, int z) {
        if (!SkullConfig.climberFallImmunity || count >= out.length) {
            return count;
        }
        int floor = Integer.MIN_VALUE;
        for (int drop = 1; drop <= SkullConfig.clingDropHeight; drop++) {
            int below = y - drop;
            PathType type = getCachedPathType(x, below, z);
            if (type == PathType.BLOCKED) {
                break;
            }
            if (type == PathType.WALKABLE && fits(x, below, z)) {
                floor = below;
                break;
            }
        }
        if (floor == Integer.MIN_VALUE) {
            return count;
        }
        return emitAt(out, count, x, floor, z, SkullConfig.clingDropCost);
    }

    /**
     * Emits a move onto a cell the mob both fits in and can hold on to.
     *
     * @param airOnly refuse cells that have a floor, so this never duplicates a walk edge
     *                vanilla has already produced.
     */
    private int emit(Node[] out, int count, int x, int y, int z, double cost, boolean airOnly) {
        if (count >= out.length || !fits(x, y, z) || !hasHold(x, y, z)) {
            return count;
        }
        if (airOnly && getCachedPathType(x, y, z) != PathType.OPEN) {
            return count;
        }
        return emitAt(out, count, x, y, z, cost);
    }


    /**
     * The same, for a move the executor walks in two legs rather than in a straight line.
     *
     * <p>Either order will do, and which one is available is the whole geometry of an
     * overhang. Going up and then across is the normal way round a step; coming out from
     * under a shelf it is the one thing that cannot be done, because the shelf is directly
     * overhead -- there the move has to go out first and up afterwards. Requiring only one
     * of the two corners is what makes a return cliff passable; requiring a specific one
     * made every overhang a dead end.
     */
    private int emitEither(Node[] out, int count, int x, int y, int z,
                           int firstX, int firstY, int firstZ,
                           int secondX, int secondY, int secondZ,
                           double cost, boolean airOnly) {
        if (!fits(firstX, firstY, firstZ) && !fits(secondX, secondY, secondZ)) {
            return count;
        }
        return emit(out, count, x, y, z, cost, airOnly);
    }

    /**
     * Puts a cell into the neighbour set, priced as a climbing move.
     *
     * <p>The price has to overwrite whatever is on the cell rather than defer to it.
     * Vanilla walks through floorless cells while hunting for the landing beneath them and
     * writes each one off on the way past -- cost -1, type blocked. To a walker that is
     * right; to a climber the same cell is a handhold under a ceiling, and believing the
     * verdict is exactly why a Climber could never step off a ledge to hang under one.
     *
     * <p>Overwriting only ever upwards, though. See {@link #prices}.
     */
    private int emitAt(Node[] out, int count, int x, int y, int z, double cost) {
        Node node = getNode(x, y, z);
        if (settled(node)) {
            return count;
        }
        long key = BlockPos.asLong(x, y, z);
        float priced = Math.max(this.prices.getOrDefault(key, 0.0F), (float) cost);
        priced = Math.max(priced, node.costMalus);
        this.prices.put(key, priced);

        node.costMalus = priced;
        if (node.type == PathType.BLOCKED || node.type == PathType.OPEN) {
            node.type = PathType.WALKABLE;
        }
        out[count++] = node;
        return count;
    }

    /**
     * Whether the search has finished with this cell and it must be left alone.
     *
     * <p>Two entirely different things set {@code closed}, and telling them apart is the
     * whole of this method. The search sets it when it pops a node, and offering that node
     * again lets it be re-reached through one of its own descendants -- a loop in the chain
     * of links, and a path reconstruction that never returns. Vanilla is safe from that
     * because {@code isNeighborValid} refuses closed nodes outright.
     *
     * <p>But the walk evaluator also sets it, on cells it merely walked past while hunting
     * for the landing below them, and refusing those is what stops a Climber ever stepping
     * off a ledge to hang under a ceiling. The difference is that a cell the search has
     * really handled has been through the open set and carries a cost and a heuristic;
     * one that was only stamped in passing has never been priced at all.
     */
    private static boolean settled(Node node) {
        return node.closed && (node.cameFrom != null || node.f != 0.0F || node.h != 0.0F);
    }

    /**
     * Whether the mob fits standing at (x, y, z).
     *
     * <p>One question, not one per body block. {@code getCachedPathType} is already a
     * whole-hitbox query -- it evaluates the type across the mob's bounding box, not the
     * single cell it is handed -- so asking it again a block higher asks whether the mob
     * could stand a block higher, which is a different question and usually a stricter one.
     * Testing both is why a passage exactly two blocks tall came back impassable: the upper
     * cell reports BLOCKED because standing in it would put the mob's head in the roof.
     * That is most low corridors in a cave, and it is what stopped every ceiling crawl.
     */
    private boolean fits(int x, int y, int z) {
        return isPassable(x, y, z);
    }

    /** {@link #findHold} behind the per-search cache described on {@link #holds}. */
    private boolean hasHold(int x, int y, int z) {
        long key = BlockPos.asLong(x, y, z);
        byte cached = this.holds.getOrDefault(key, (byte) -1);
        if (cached >= 0) {
            return cached != 0;
        }
        boolean held = findHold(x, y, z);
        this.holds.put(key, (byte) (held ? 1 : 0));
        return held;
    }

    /**
     * Something the body is genuinely against: the floor under it, a roof directly over it,
     * or a solid face square onto one of the cells it occupies.
     *
     * <p>Diagonals used to count, and so did a ring a level below the feet. That sounds
     * generous and is really the difference between climbing and flying: a cell that only
     * meets a block at a corner leaves the body a fifth of a block clear of it in both
     * axes, and a cell held from below leaves it clear of everything. String a few of those
     * together and the route handed back runs a block or more out from the wall -- which,
     * since a clinging Climber has no gravity acting on it, is flown exactly as planned and
     * looks like drifting through open air. Square contact only, so a plan that says "up
     * this wall" means up against it.
     */
    private boolean findHold(int x, int y, int z) {
        if (isSolid(x, y - 1, z)) {
            return true;
        }
        int height = Math.max(1, this.entityHeight);
        if (SkullConfig.climberCeilingCrawl && isSolid(x, y + height, z)) {
            return true;
        }
        for (int level = 0; level < height; level++) {
            for (int[] side : LATERAL) {
                if (isSolid(x + side[0], y + level, z + side[1])) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether there is something at (x, y, z) a body can be pressed against.
     *
     * <p>Asked of the block itself rather than through {@code getCachedPathType}, because
     * that answers "could the mob stand here", which is not the same question and is false
     * in plenty of places where there is nothing to hold at all.
     */
    private boolean isSolid(int x, int y, int z) {
        if (this.currentContext == null) {
            return false;
        }
        return this.currentContext.getBlockState(this.probe.set(x, y, z)).blocksMotion();
    }

    private boolean isPassable(int x, int y, int z) {
        PathType type = getCachedPathType(x, y, z);
        return type == PathType.OPEN || type == PathType.WALKABLE;
    }
}
