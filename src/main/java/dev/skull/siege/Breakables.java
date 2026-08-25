package dev.skull.siege;

import dev.skull.SkullConfig;
import dev.skull.variant.SkullVariant;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.StainedGlassPaneBlock;
import net.minecraft.world.level.block.TransparentBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashSet;
import java.util.Set;

/**
 * What a zombie is willing to go through rather than round.
 *
 * <p>Two rules, and they answer different questions.
 *
 * <p>The first is <b>the defences</b>: glass in every colour, glass panes, every door
 * wooden or iron, every trapdoor, and every fence gate. These are not soft -- a wooden door
 * is hardness three and an iron door is five, harder than stone -- so no rule about hardness
 * would ever include them. They are here because of what they are for. Every
 * one of them is a thing a player puts between themselves and the horde, and a horde that
 * is stopped forever by a pane of glass is a horde you can ignore. Breaking them is slow
 * enough that they still buy time, which is what they were always really for.
 *
 * <p>The second is <b>softness</b>, and it belongs to the Stalker alone: anything no harder
 * than dirt. That is a different idea -- not "get through the door" but "there was never a
 * door". A creature that spends its life invisible and arrives without warning should not be
 * stopped by the wall being made of sand.
 *
 * <p>For the ordinary horde both rules are then held shut for three nights in every four:
 * nothing is broken at all except on the night of a full moon -- see {@link #breaching} and
 * {@link dev.skull.spawn.Moon}. The named breeds are exempt and work every night. So for a
 * Runner what follows is the answer to "what would go, on the night something does", and for
 * a Stalker it is simply what goes.
 *
 * <p>Ladders are deliberately not in it. They were, briefly, and they do not belong: every
 * other entry is something a creature physically walks into, and a ladder is not -- it does
 * not obstruct anything, so nothing would ever bump into one to start breaking it.
 *
 * <p>Deliberately absent from both: anything that holds items. Nothing needed to exclude
 * them, because a chest is hardness two and a half and a hopper three -- the softness rule
 * shuts them out on its own, and they are not defences. Bedrock and the like are excluded by
 * their negative hardness, which is the game's own way of saying "not this".
 */
public final class Breakables {

    /**
     * The defence set, resolved once from the block registry.
     *
     * <p>Resolved rather than listed, because listing it means sixteen entries for stained
     * glass, sixteen more for the panes, one per wood type for doors, again for trapdoors,
     * again for fence gates -- and a new wood type in the next game version silently missing
     * from five of them. Asking the registry what a door <em>is</em> cannot go stale.
     */
    private static volatile Set<Block> defences;

    private Breakables() {
    }

    /** Whether this is one of the things players build to keep the horde out. */
    public static boolean isDefence(BlockState state) {
        Set<Block> known = defences;
        if (known == null) {
            synchronized (Breakables.class) {
                known = defences;
                if (known == null) {
                    known = resolveDefences();
                    defences = known;
                }
            }
        }
        return known.contains(state.getBlock());
    }

    private static Set<Block> resolveDefences() {
        Set<Block> found = new HashSet<>();
        for (Block block : BuiltInRegistries.BLOCK) {
            if (block instanceof DoorBlock
                    || block instanceof TrapDoorBlock
                    || block instanceof FenceGateBlock
                    // Glass, stained glass and tinted glass all descend from this.
                    || block instanceof TransparentBlock
                    || block instanceof StainedGlassPaneBlock) {
                found.add(block);
                continue;
            }
            // The plain glass pane is a bare IronBarsBlock, exactly as iron bars are, so the
            // class cannot tell them apart and the id has to. Iron bars are left out on
            // purpose: they are the one barrier in the game that is supposed to hold.
            Identifier id = BuiltInRegistries.BLOCK.getKey(block);
            if (id != null && "glass_pane".equals(id.getPath())) {
                found.add(block);
            }
        }
        return found;
    }

    /**
     * Whether this creature is allowed to break anything at all, right now.
     *
     * <p>The whole of the siege hangs off this one question, so it is asked in one place:
     * the goal asks it before it goes looking for something to break, every block asks it
     * through {@link #breakableBy}, and the one vanilla goal that still takes a block asks
     * it through a mixin.
     *
     * <p>Off the full moon the answer is no for the ordinary horde, and a wall is a wall.
     * The named breeds are not held back by it -- see {@link SkullVariant#breachesAnyNight}
     * -- so a Stalker still comes through the floor on a Tuesday.
     */
    public static boolean breaching(Mob mob, Level level) {
        if (!SkullConfig.enabled || !SkullConfig.breachEnabled) {
            return false;
        }
        return !boundByTheMoon(mob) || breachingTonight(level);
    }

    /**
     * The same question with no creature in hand: whether tonight is a night the ordinary
     * horde takes walls apart. For the status readouts, which have a level and no mob.
     */
    public static boolean breachingTonight(Level level) {
        if (!SkullConfig.enabled || !SkullConfig.breachEnabled) {
            return false;
        }
        return !SkullConfig.breachOnlyOnFullMoon || dev.skull.spawn.Moon.siegeNight(level);
    }

    /**
     * Whether the calendar applies to this one.
     *
     * <p>Everything the mod has given a name to is exempt: the special breeds by their own
     * flag, and the Leech outright -- a Drowned is not an ordinary zombie and the breed roll
     * means nothing on one, so asking {@link SkullVariant#of} about it would be reading a
     * dice throw. A Hound is not a zombie at all and never reaches this.
     */
    private static boolean boundByTheMoon(Mob mob) {
        if (mob instanceof net.minecraft.world.entity.monster.zombie.Drowned) {
            return false;
        }
        return mob instanceof Zombie zombie && !SkullVariant.of(zombie).breachesAnyNight();
    }

    /**
     * @return true if this creature will break this block to get where it is going.
     */
    public static boolean breakableBy(Mob mob, Level level, BlockPos pos, BlockState state) {
        if (!breaching(mob, level)) {
            return false;
        }
        if (state.isAir() || !state.getFluidState().isEmpty()) {
            return false;
        }
        // Negative hardness is the game saying this is not breakable by anything.
        float hardness = state.getDestroySpeed(level, pos);
        if (hardness < 0.0F) {
            return false;
        }
        if (!(mob instanceof Zombie zombie)) {
            return false;
        }
        if (isDefence(state)) {
            return true;
        }
        return SkullConfig.stalkerBreachesSoftBlocks
                && SkullVariant.of(zombie).stalks()
                && hardness <= SkullConfig.stalkerBreachHardness
                // Something that does not obstruct is not in the way, and demolishing the
                // grass and the torches on the walk over is vandalism rather than a siege.
                && state.blocksMotion();
    }

    /** How long this block takes to go through, in ticks. */
    public static int effortFor(Level level, BlockPos pos, BlockState state) {
        float hardness = Math.max(0.0F, state.getDestroySpeed(level, pos));
        return SkullConfig.breachBaseTicks
                + (int) (hardness * SkullConfig.breachTicksPerHardness);
    }
}
