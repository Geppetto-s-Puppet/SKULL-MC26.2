package dev.skull.nav;

import dev.skull.SkullConfig;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;

/**
 * Makes climbing a first-class move in the search instead of an emergency measure.
 *
 * <p>Vanilla's wall-climbing navigation never plans a climb: it runs an ordinary ground
 * search, and only if that produces nothing does it walk the mob straight at the target,
 * and even then only once the target is within a body width. A spider therefore climbs
 * what is directly in front of its face and nothing else, which reads as a mob milling
 * about at the foot of a wall.
 *
 * <p>This evaluator emits an explicit upward edge from any cell with a wall to hold on to,
 * so a route like "up the side of this crate, across, up the next one" is something A* can
 * actually find and commit to.
 */
public class SkullClimbNodeEvaluator extends WalkNodeEvaluator {

    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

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
        if (SkullConfig.climberWallClimb) {
            count = addClimbEdges(out, node, count);
        }
        if (this.jitter != null) {
            this.jitter.applyTo(out, 0, count);
        }
        return count;
    }

    private int addClimbEdges(Node[] out, Node from, int count) {
        for (int height = 1; height <= SkullConfig.climbEdgeHeight; height++) {
            if (count >= out.length) {
                return count;
            }
            int y = from.y + height;
            // Something to cling to at the destination, and room for the body there.
            if (!hasWallBeside(from.x, y, from.z)) {
                break;
            }
            if (!isPassable(from.x, y, from.z) || !isPassable(from.x, y + 1, from.z)) {
                break;
            }
            Node up = getNode(from.x, y, from.z);
            if (up.closed) {
                continue;
            }
            if (up.type == PathType.BLOCKED) {
                up.type = PathType.WALKABLE;
                up.costMalus = (float) (SkullConfig.climbCostPerBlock * height);
            }
            out[count++] = up;
            count = addMountEdges(out, from.x, y, from.z, count);
        }
        return count;
    }

    /**
     * Hanging level with a ledge is not the same as being on it. Without an explicit edge
     * onto the top surface a climber rides the wall to the summit and then has nowhere to
     * go, so the search discards the whole ascent as a dead end.
     */
    private int addMountEdges(Node[] out, int x, int y, int z, int count) {
        for (int[] side : SIDES) {
            for (int dy = 0; dy <= 1; dy++) {
                if (count >= out.length) {
                    return count;
                }
                int mx = x + side[0];
                int mz = z + side[1];
                int my = y + dy;
                if (getCachedPathType(mx, my, mz) != PathType.WALKABLE
                        || !isPassable(mx, my + 1, mz)) {
                    continue;
                }
                Node ledge = getNode(mx, my, mz);
                if (ledge.closed) {
                    continue;
                }
                if (ledge.type == PathType.BLOCKED) {
                    ledge.type = PathType.WALKABLE;
                    ledge.costMalus = (float) SkullConfig.climbCostPerBlock;
                }
                out[count++] = ledge;
            }
        }
        return count;
    }

    /** A climber needs a solid face next to it; open air gives it nothing to hold. */
    private boolean hasWallBeside(int x, int y, int z) {
        for (int[] side : SIDES) {
            if (getCachedPathType(x + side[0], y, z + side[1]) == PathType.BLOCKED) {
                return true;
            }
        }
        return false;
    }

    private boolean isPassable(int x, int y, int z) {
        PathType type = getCachedPathType(x, y, z);
        return type == PathType.OPEN || type == PathType.WALKABLE;
    }
}
