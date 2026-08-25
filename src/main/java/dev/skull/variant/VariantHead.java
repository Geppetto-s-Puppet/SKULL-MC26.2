package dev.skull.variant;

import com.google.common.collect.ImmutableMultimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The player head each breed wears. Besides marking the breed it is also why SKULL zombies
 * do not burn: anything in the head slot shields a zombie from the sun, and a player head
 * has no durability to lose.
 */
public final class VariantHead {

    private static final String RUNNER_TEXTURE =
            "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUv"
            + "MTQ2N2E2ZTVkNTc4MTRlN2JiNjg3NmQwMGIyYzEwZTViZDI0NjFlZWQ0YTZhN2U4MzdjMjk2NWE2YTQxY2UzMyJ9fX0=";

    private static final String CLIMBER_TEXTURE =
            "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUv"
            + "ZjU0Y2QwNmM0ZTQ5MjFmMzUwZDJlMTRhYjkxNDY5NGQyYzZmZDZhYjhmM2IxMjhmZTZkMjRkNDVmZWQ0Y2VmZiJ9fX0=";

    private static final String DRAGGER_TEXTURE =
            "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUv"
            + "NDVlZDU0MTBmNDg2YTkzN2JkNDhmOGJkYTY3ODk5Yjk3YjcwMmY4N2NhYjA4ZjgzMjUyZmEzYWQwZThmZGU0MCJ9fX0=";

    private static final String FLANKER_TEXTURE =
            "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUv"
            + "NDM5MTExNmE1ZDA1OTJmMGNkZGM2ZjM5ZjQ2MWEwZDExYzQ5Yzc5NDAwZDEwNDlhNWUyZTllNmM0NzdkMGY0NiJ9fX0=";

    private static final String STALKER_TEXTURE =
            "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUv"
            + "NmE4ZTA0MzlmNmNlNjRhY2MxNTMzZmYwODIzOTFjZmJiNzFjMjJkM2ZmNjI0YmU2OWQzMDRlMTE3YTE1ODAwOCJ9fX0=";

    /**
     * GameProfile is a record whose properties() view is immutable, so the texture has to
     * go in through the constructor rather than being put in afterwards.
     */
    private static final Map<SkullVariant, GameProfile> PROFILES = buildProfiles();

    private VariantHead() {
    }

    /**
     * Puts the breed head on, cursed so it can neither be taken off the zombie nor picked up
     * from its corpse.
     *
     * <p>Here rather than in the applier because a Stalker takes its head off and puts it
     * back on for the rest of its life, and the two places that do that have to agree
     * exactly -- a head refitted without the curses would be a head the player could farm.
     */
    public static void equip(Zombie zombie, SkullVariant variant) {
        ItemStack helmet = create(variant);
        helmet.enchant(enchantment(zombie, Enchantments.BINDING_CURSE), 1);
        helmet.enchant(enchantment(zombie, Enchantments.VANISHING_CURSE), 1);
        zombie.setItemSlot(EquipmentSlot.HEAD, helmet);
        zombie.setDropChance(EquipmentSlot.HEAD, 0.0F);
    }

    /** Takes it off again, for a Stalker slipping back into the dark. */
    public static void unequip(Zombie zombie) {
        zombie.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
        zombie.setDropChance(EquipmentSlot.HEAD, 0.0F);
    }

    private static Holder<Enchantment> enchantment(Zombie zombie, ResourceKey<Enchantment> key) {
        return zombie.level().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(key);
    }

    public static ItemStack create(SkullVariant variant) {
        ItemStack head = new ItemStack(Items.PLAYER_HEAD);

        head.set(DataComponents.CUSTOM_NAME, Component.literal(displayName(variant))
                .withStyle(style -> style
                        .withColor(ChatFormatting.GOLD)
                        .withBold(true)
                        .withUnderlined(true)
                        .withItalic(false)));

        head.set(DataComponents.LORE, new ItemLore(List.of(
                Component.literal("Custom Head ID: " + headId(variant))
                        .withStyle(style -> style.withColor(ChatFormatting.GRAY).withItalic(false)),
                Component.literal("[www.minecraft-heads.com](https://www.minecraft-heads.com)")
                        .withStyle(style -> style.withColor(ChatFormatting.BLUE).withItalic(false)))));

        head.set(DataComponents.PROFILE, ResolvableProfile.createResolved(PROFILES.get(variant)));
        return head;
    }

    private static String displayName(SkullVariant variant) {
        return switch (variant) {
            case CLIMBER -> "Zombie";
            case STALKER -> "Monster Sheep (zombie)";
            case DRAGGER -> "Mutant Squid";
            case FLANKER -> "Zombie Steve";
            default -> "Zombie Alex";
        };
    }

    private static String headId(SkullVariant variant) {
        return switch (variant) {
            case CLIMBER -> "124944";
            case STALKER -> "123203";
            case DRAGGER -> "119734";
            case FLANKER -> "71554";
            default -> "32065";
        };
    }

    private static Map<SkullVariant, GameProfile> buildProfiles() {
        Map<SkullVariant, GameProfile> profiles = new EnumMap<>(SkullVariant.class);
        profiles.put(SkullVariant.RUNNER, profile(
                UUID.fromString("5ce4a1b8-3f2d-4a71-9c0e-32065aabcdef"), "ZombieAlex", RUNNER_TEXTURE));
        profiles.put(SkullVariant.CLIMBER, profile(
                UUID.fromString("5ce4a1b8-3f2d-4a71-9c0e-124944abcdef"), "Zombie", CLIMBER_TEXTURE));
        profiles.put(SkullVariant.DRAGGER, profile(
                UUID.fromString("5ce4a1b8-3f2d-4a71-9c0e-119734abcdef"), "MutantSquid", DRAGGER_TEXTURE));
        profiles.put(SkullVariant.FLANKER, profile(
                UUID.fromString("5ce4a1b8-3f2d-4a71-9c0e-71554aabcdef"), "ZombieSteve", FLANKER_TEXTURE));
        profiles.put(SkullVariant.STALKER, profile(
                UUID.fromString("5ce4a1b8-3f2d-4a71-9c0e-123203abcdef"), "MonsterSheep", STALKER_TEXTURE));
        return profiles;
    }

    private static GameProfile profile(UUID id, String name, String texture) {
        PropertyMap properties = new PropertyMap(
                ImmutableMultimap.of("textures", new Property("textures", texture)));
        return new GameProfile(id, name, properties);
    }
}
