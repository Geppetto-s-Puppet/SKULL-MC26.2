package dev.skull.gpu;

import dev.skull.SkullConfig;
import dev.skull.variant.FallNerve;
import dev.skull.variant.JumpSkill;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathType;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns a solved field into an ordinary vanilla {@link Path}, for one specific creature.
 *
 * <p>Handing back a real Path rather than steering the mob directly is what keeps the rest
 * of the mod intact. The jump executor still reads the spans between waypoints and decides
 * when to sprint and when to brake; stuck detection still works; every goal that asks
 * "where is this mob going" gets the answer in the form it expects. From the outside, GPU
 * mode is not a different movement system -- it is the same movement system being told
 * where to go by something that answered a thousand mobs at once.
 *
 * <p>Building the path is a pointer chase. There is no search here: the search happened
 * once, on the device, for the whole box.
 *
 * <p><b>The chase is checked as it goes</b>, and that check is the whole reason this can be
 * turned on without anything getting worse. A field is solved for a way of moving, not for
 * an individual, and the individuals differ: how far one of these zombies will jump is a
 * matter of skill, and how far it will drop is a matter of nerve and of how much health it
 * has left to spend. So every step is measured against the creature about to take it, and a
 * route containing one step it could not make is refused outright -- whereupon the caller
 * falls through to A*, which will find it the longer way round.
 *
 * <p>Refusing beats truncating. A path cut short at the lip of a gap the mob cannot jump
 * walks it to the edge and leaves it there, which is exactly the standing-at-a-cliff
 * behaviour that reads as broken pathfinding.
 */
public final class GpuPath {

    /** Longer than a diagonal step, so anything past it left the ground. */
    private static final double JUMP_EDGE_SPAN = 1.5D;

    private GpuPath() {
    }

    /**
     * @param goal what to record as the path's target -- the real one the caller asked for,
     *             not the seed, so anything comparing paths by target still agrees with the
     *             rest of the game.
     * @return a path from the mob's cell to the field's nearest seed, or null if the mob is
     *         somewhere the field never reached, or if the route asks more of this individual
     *         than it can do.
     */
    public static Path build(Mob mob, FlowField field, FlowField.Gait gait, BlockPos goal) {
        BlockPos at = mob.blockPosition();
        int cell = field.start(gait, at.getX(), at.getY(), at.getZ(), SkullConfig.gpuStartReach);
        if (cell < 0) {
            return null;
        }

        // Both read once: getHealth is behind synched data and JumpSkill hashes the UUID,
        // and this loop runs sixty times.
        int maxDrop = FallNerve.maxDrop(mob);
        JumpSkill skill = gait == FlowField.Gait.LEAP ? JumpSkill.of(mob) : null;

        int limit = Math.max(4, SkullConfig.gpuMaxPathNodes);
        List<Node> nodes = new ArrayList<>(Math.min(limit, 64));
        boolean arrived = false;
        while (nodes.size() < limit) {
            Node node = new Node(field.worldX(cell), field.worldY(cell), field.worldZ(cell));
            // Everything the field emits is somewhere this kind of mob can be -- the kernel
            // does not relax any other kind of cell -- so there is no malus to apply. A wall
            // is reported as walkable because that is how the climbing search reports it. Cost lives in the field, not in the node.
            node.type = gait == FlowField.Gait.SWIM ? PathType.WATER : PathType.WALKABLE;
            node.costMalus = 0.0F;
            nodes.add(node);

            if (field.cost(gait, cell) <= 0.0F) {
                arrived = true;
                break;
            }
            int step = field.next(gait, cell);
            if (step < 0) {
                break;
            }
            if (!canMake(field, gait, cell, step, maxDrop, skill)) {
                return null;
            }
            cell = step;
        }

        if (nodes.size() < 2) {
            // One node is the cell the mob is already in, which is not a route anywhere.
            return null;
        }
        return new Path(nodes, goal, arrived);
    }

    /**
     * Whether this individual can actually take this step.
     *
     * <p>Deliberately the same tests, in the same terms, that {@code SkullNodeEvaluator}
     * applies when it decides which edges to emit on the CPU. The two have to agree, because
     * disagreeing in the permissive direction hands out routes that end in a mob hopping at
     * a wall, and disagreeing in the strict direction takes away routes that used to work.
     */
    private static boolean canMake(FlowField field, FlowField.Gait gait, int from, int to,
                                   int maxDrop, JumpSkill skill) {
        if (gait == FlowField.Gait.SWIM) {
            // Every stroke is one cell, and one Leech swims exactly as well as another.
            return true;
        }
        int dy = field.worldY(to) - field.worldY(from);
        // Drops are nerve and spare health, and the field was solved for the most any
        // creature would accept, so this is where the timid ones are held back.
        if (dy < 0 && -dy > maxDrop) {
            return false;
        }
        int dx = field.worldX(to) - field.worldX(from);
        int dz = field.worldZ(to) - field.worldZ(from);
        double span = Math.sqrt((double) dx * dx + (double) dz * dz);
        if (span < JUMP_EDGE_SPAN) {
            return true;
        }
        if (skill == null) {
            // A walk-gait field should never emit a jump edge at all; if one appears, the
            // safe reading is that this creature cannot make it.
            return false;
        }
        return span <= (dy > 0 ? skill.maxRisingSpan() : skill.maxFlatSpan());
    }
}
