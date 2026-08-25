package dev.skull.leech;

import com.google.common.collect.ImmutableMultimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import dev.skull.SkullConfig;
import dev.skull.goal.LeechGoal;
import dev.skull.goal.RetargetGoal;
import dev.skull.mixin.MobSelectorAccessor;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.RandomSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Drowned;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.ResolvableProfile;

import java.util.List;
import java.util.UUID;

/**
 * The Leech: a head that swims.
 *
 * <p>Leeches take the place of salmon and cod, so they turn up wherever fish do -- rivers,
 * lakes, the open sea -- rather than only where drowned happen to be. The creature itself
 * is a drowned underneath, because that is the only thing in the game that swims properly,
 * fights, and does not die the moment it leaves the water.
 *
 * <p>The body is made genuinely invisible and a player head goes in the helmet slot, since
 * worn equipment still renders on an invisible entity. What the player sees is a face
 * coming through the water with nothing attached to it.
 *
 * <p>Which drowned are Leeches is recorded as a scoreboard tag. That is vanilla, it saves
 * with the entity, and it costs no registry entry -- unlike a custom component, which would
 * lock vanilla clients out of the server.
 */
public final class LeechSetup {

    private static final String TEXTURE =
            "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUv"
            + "NGUzMmNlNWFkZTA2YWZmOWQ2OTgzODIwODBkZWE1Mzk5NDc2NTlmYjU4N2U1OGQ0ZjFkN2MxZmY5MjQwZTNjOCJ9fX0=";

    private static final GameProfile PROFILE = new GameProfile(
            UUID.fromString("5ce4a1b8-3f2d-4a71-9c0e-53397aabcdef"), "Leech",
            new PropertyMap(ImmutableMultimap.of("textures", new Property("textures", TEXTURE))));

    private LeechSetup() {
    }

    /** Scoreboard tag marking a drowned as one of these. */
    public static final String TAG = "skull_leech";

    public static boolean isLeech(Zombie zombie) {
        return SkullConfig.enabled && SkullConfig.leechEnabled
                && zombie instanceof Drowned && zombie.entityTags().contains(TAG);
    }

    /**
     * Everything rolled once and saved with the entity. Behaviour is not saved and is
     * rebuilt on load instead -- see {@link #applyBehaviour(Drowned)}.
     */
    public static void applyStats(Drowned leech) {
        if (!SkullConfig.enabled || !SkullConfig.leechEnabled) {
            return;
        }
        leech.addTag(TAG);
        // setInvisible is useless on its own: LivingEntity.updateInvisibilityStatus
        // recomputes the flag from potion effects every tick and clears it again. The
        // effect has to be real. Worn equipment still renders on an invisible entity,
        // which is what leaves the head visible and nothing else.
        leech.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY,
                MobEffectInstance.INFINITE_DURATION, 0, false, false, false));
        // Drowned come armed with tridents and fishing rods. A Leech is a mouth.
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            leech.setItemSlot(slot, ItemStack.EMPTY);
            leech.setDropChance(slot, 0.0F);
        }
        leech.setItemSlot(EquipmentSlot.HEAD, head());
        leech.setDropChance(EquipmentSlot.HEAD, 0.0F);
        leech.setSearchingForLand(false);
        // Deliberately NOT persistence-required. It was, so that a Leech converted from a
        // fish could not evaporate the moment the player looked away -- and the price was
        // that no Leech ever left, anywhere, for the life of the world. A drowned already
        // despawns on the monster rules like everything else of ours; letting it is what
        // keeps the population turning over instead of only ever growing.

        RandomSource random = leech.getRandom();

        double health = SkullConfig.leechMinHealth
                + random.nextDouble() * (SkullConfig.leechMaxHealth - SkullConfig.leechMinHealth);
        setBase(leech, Attributes.SCALE, SkullConfig.leechMinScale
                + random.nextDouble() * (SkullConfig.leechMaxScale - SkullConfig.leechMinScale));
        setBase(leech, Attributes.MAX_HEALTH, health);
        leech.setHealth((float) health);
        setBase(leech, Attributes.MOVEMENT_SPEED, SkullConfig.leechSpeed);
        setBase(leech, Attributes.FOLLOW_RANGE, SkullConfig.leechFollowRange);
        setBase(leech, Attributes.ATTACK_DAMAGE, SkullConfig.leechAttackDamage);
        // Water drag is what makes an ordinary drowned wallow; at full efficiency it keeps
        // the speed it was given.
        setBase(leech, Attributes.WATER_MOVEMENT_EFFICIENCY, 1.0D);
        // The attribute alone is not enough: swimming is governed by water friction, and
        // Dolphins Grace is the vanilla handle on exactly that. It is what makes the
        // difference between keeping up with a boat and watching it leave.
        leech.addEffect(new MobEffectInstance(MobEffects.DOLPHINS_GRACE,
                MobEffectInstance.INFINITE_DURATION, 0, false, false, false));

        applyBehaviour(leech);
    }

    /**
     * Strips the drowned brain and installs the Leech one.
     *
     * <p>This is why a Leech that had been through a save behaved like an ordinary drowned:
     * goals are rebuilt from scratch by the constructor every time an entity is read off
     * disk, and the replacement only ever ran when a fish was converted. What came back was
     * a drowned with a Leech tag on it -- so it walked out of the water, attacked from dry
     * land, and had no reason to go back in, all three of which are exactly the vanilla
     * goals doing their job.
     */
    public static void applyBehaviour(Drowned leech) {
        if (!SkullConfig.enabled || !SkullConfig.leechEnabled) {
            return;
        }
        leech.setSearchingForLand(false);
        leech.getGoalSelector().removeAllGoals(goal -> true);
        ((MobSelectorAccessor) leech).skull$targetSelector().removeAllGoals(goal -> true);
        leech.getGoalSelector().addGoal(1, new RetargetGoal(leech, SkullConfig.leechFollowRange));
        leech.getGoalSelector().addGoal(2, new LeechGoal(leech));
    }

    private static ItemStack head() {
        ItemStack stack = new ItemStack(Items.PLAYER_HEAD);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Leech")
                .withStyle(style -> style
                        .withColor(ChatFormatting.GOLD)
                        .withBold(true)
                        .withUnderlined(true)
                        .withItalic(false)));
        stack.set(DataComponents.LORE, new ItemLore(List.of(
                Component.literal("Custom Head ID: 53397")
                        .withStyle(style -> style.withColor(ChatFormatting.GRAY).withItalic(false)),
                Component.literal("[www.minecraft-heads.com](https://www.minecraft-heads.com)")
                        .withStyle(style -> style.withColor(ChatFormatting.BLUE).withItalic(false)))));
        stack.set(DataComponents.PROFILE, ResolvableProfile.createResolved(PROFILE));
        return stack;
    }

    private static void setBase(Drowned leech, Holder<Attribute> attribute, double value) {
        AttributeInstance instance = leech.getAttribute(attribute);
        if (instance != null) {
            instance.setBaseValue(value);
        }
    }
}
