package dev.skull.food;

import dev.skull.SkullConfig;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.Level;

import java.util.List;

/**
 * Food goes off, so it cannot be stockpiled.
 *
 * <p>The age is measured in {@code getGameTime}, the count of ticks the world has actually
 * run. Wall-clock time would mean a pantry rotting overnight while the server was switched
 * off, and {@code dayTime} would mean {@code /time set} could turn the clock back.
 *
 * <p>Stamps are rounded down into six-minute buckets. Recording the exact tick would give
 * almost every item a unique component and nothing would stack; a bucket lets everything
 * gathered in the same few minutes stay in one pile.
 */
public final class Freshness {

    /**
     * The stamp rides inside the vanilla CUSTOM_DATA component rather than a component of
     * our own. Registering a new component type puts a "skull" entry into a registry that
     * is synchronised at login, and a vanilla client that has never heard of that namespace
     * refuses the connection -- which would cost the whole server-side-only property the
     * mod is built around.
     */
    private static final String STAMP_KEY = "skull_stamped";

    /** How far through its life a portion is, shown so the player can judge before eating. */
    public enum Stage {
        FRESH("新鮮", ChatFormatting.GREEN),
        TURNING("やや傷み", ChatFormatting.YELLOW),
        STALE("傷んでいる", ChatFormatting.GOLD),
        SPOILED("腐敗", ChatFormatting.RED);

        private final String label;
        private final ChatFormatting colour;

        Stage(String label, ChatFormatting colour) {
            this.label = label;
            this.colour = colour;
        }

        public Component asLore() {
            return Component.literal(this.label)
                    .withStyle(style -> style.withColor(this.colour).withItalic(false));
        }

        public boolean isSpoiled() {
            return this == SPOILED;
        }
    }

    private Freshness() {
    }

    /** Nothing to register: the stamp lives in a component the game already has. */
    public static void register() {
    }

    /** @return the six-minute bucket this portion was first seen in, or null if unmarked. */
    public static Integer stampOf(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return null;
        }
        CompoundTag tag = data.copyTag();
        return tag.getInt(STAMP_KEY).orElse(null);
    }

    public static boolean isFood(ItemStack stack) {
        return !stack.isEmpty() && stack.get(DataComponents.FOOD) != null;
    }

    /**
     * Marks a portion with the current bucket if it has never been marked. Deliberately
     * never overwrites: an existing stamp has to survive being put in a chest, or a chest
     * would be a refrigerator that stops time.
     */
    public static void stampIfNew(ItemStack stack, Level level) {
        if (!SkullConfig.foodExpiry || !isFood(stack) || stampOf(stack) != null) {
            return;
        }
        int bucket = currentBucket(level);
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putInt(STAMP_KEY, bucket));
    }

    public static Stage stageOf(ItemStack stack, Level level) {
        Integer stamped = stampOf(stack);
        if (stamped == null) {
            return Stage.FRESH;
        }
        long age = level.getGameTime() - (long) stamped * SkullConfig.foodStampBucketTicks;
        double life = age / (double) Math.max(1, SkullConfig.foodSpoilTicks);
        if (life >= 1.0D) {
            return Stage.SPOILED;
        }
        if (life >= 2.0D / 3.0D) {
            return Stage.STALE;
        }
        if (life >= 1.0D / 3.0D) {
            return Stage.TURNING;
        }
        return Stage.FRESH;
    }

    /**
     * Writes the stage onto the item so it can be read at a glance. Hidden spoilage would
     * be unfair, which matters more than usual when death is permanent.
     */
    public static void updateLabel(ItemStack stack, Level level) {
        if (!SkullConfig.foodExpiry || !isFood(stack)) {
            return;
        }
        ItemLore wanted = new ItemLore(List.of(stageOf(stack, level).asLore()));
        if (!wanted.equals(stack.get(DataComponents.LORE))) {
            stack.set(DataComponents.LORE, wanted);
        }
    }

    private static int currentBucket(Level level) {
        return (int) (level.getGameTime() / Math.max(1, SkullConfig.foodStampBucketTicks));
    }
}
