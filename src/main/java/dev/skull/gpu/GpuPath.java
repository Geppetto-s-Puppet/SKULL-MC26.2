package dev.skull.gpu;

import dev.skull.SkullConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathType;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns a solved field into an ordinary vanilla {@link Path}.
 *
 * <p>Handing back a real Path rather than steering the mob directly is what keeps the rest
 * of the mod intact. The jump executor still reads the spans between waypoints and decides
 * when to sprint and when to brake; stuck detection still works; every goal that asks
 * "where is this mob going" gets the answer in the form it expects. From the outside, GPU
 * mode is not a different movement system -- it is the same movement system being told
 * where to go by something that answered a thousand mobs at once.
 *
 * <p>Building the path is a pointer chase and nothing else. There is no search here at all:
 * the search happened once, on the device, for the whole box.
 */
public final class GpuPath {

    private GpuPath() {
    }

    /**
     * @param goal what to record as the path's target -- the real one the caller asked for,
     *             not the seed, so anything comparing paths by target still agrees with the
     *             rest of the game.
     * @return a path from the mob's cell to the field's nearest seed, or null if the mob is
     *         standing somewhere the field never reached.
     */
    public static Path build(Mob mob, FlowField field, BlockPos goal) {
        BlockPos at = mob.blockPosition();
        int cell = field.start(at.getX(), at.getY(), at.getZ(), SkullConfig.gpuStartReach);
        if (cell < 0) {
            return null;
        }

        int limit = Math.max(4, SkullConfig.gpuMaxPathNodes);
        List<Node> nodes = new ArrayList<>(Math.min(limit, 64));
        boolean arrived = false;
        while (nodes.size() < limit) {
            Node node = new Node(field.worldX(cell), field.worldY(cell), field.worldZ(cell));
            // Everything the field emits is somewhere the mob can stand -- the kernel does
            // not relax any other kind of cell -- so there is no malus to apply and no other
            // type to report. Cost lives in the field, not in the node.
            node.type = PathType.WALKABLE;
            node.costMalus = 0.0F;
            nodes.add(node);

            if (field.cost(cell) <= 0.0F) {
                arrived = true;
                break;
            }
            int step = field.next(cell);
            if (step < 0) {
                break;
            }
            cell = step;
        }

        if (nodes.size() < 2) {
            // One node is the cell the mob is already in, which is not a route anywhere.
            return null;
        }
        return new Path(nodes, goal, arrived);
    }
}
