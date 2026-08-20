package dev.skull.variant;

import dev.skull.SkullConfig;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.util.RandomSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.BreakDoorGoal;
import net.minecraft.world.entity.ai.navigation.GroundPathNavigation;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ServerLevelAccessor;

/** Rolls a variant's stats onto a freshly spawned zombie and gives it its head. */
public final class VariantApplier {

    private VariantApplier() {
    }

    public static void apply(Zombie zombie, ServerLevelAccessor level) {
        RandomSource random = zombie.getRandom();
        SkullVariant variant = SkullVariant.of(zombie);

        setBase(zombie, Attributes.FOLLOW_RANGE, variant.rollFollowRange(random));
        setBase(zombie, Attributes.MOVEMENT_SPEED, variant.rollSpeedAttribute(zombie, random));
        setBase(zombie, Attributes.ATTACK_DAMAGE, variant.barehandedDamage());

        double health = variant.rollHealth(random);
        setBase(zombie, Attributes.MAX_HEALTH, health);
        zombie.setHealth((float) health);

        if (variant == SkullVariant.CLIMBER && Boldness.hasStrength(zombie)) {
            // Infinite, and deliberately invisible: no particles, no icon, no ambient haze.
            zombie.addEffect(new MobEffectInstance(MobEffects.STRENGTH,
                    MobEffectInstance.INFINITE_DURATION, 0, false, false, false));
        }

        if (variant.flanks()) {
            // Priority 2 puts it above wandering but below the melee attack, so closing in
            // always wins over scheming once the player is actually within reach.
            zombie.getGoalSelector().addGoal(0, new dev.skull.goal.FlankerAwarenessGoal(zombie));
            zombie.getGoalSelector().addGoal(2, new dev.skull.goal.FlankerGoal(zombie));
        }

        equipHead(zombie, variant);
        enableDoorBreaking(zombie);
    }

    private static void setBase(Zombie zombie, Holder<Attribute> attribute, double value) {
        AttributeInstance instance = zombie.getAttribute(attribute);
        if (instance != null) {
            instance.setBaseValue(value);
        }
    }

    /**
     * The breed head, cursed so it can neither be taken off the zombie nor picked up from
     * its corpse.
     */
    private static void equipHead(Zombie zombie, SkullVariant variant) {
        ItemStack helmet = VariantHead.create(variant);
        helmet.enchant(enchantment(zombie, Enchantments.BINDING_CURSE), 1);
        helmet.enchant(enchantment(zombie, Enchantments.VANISHING_CURSE), 1);

        zombie.setItemSlot(EquipmentSlot.HEAD, helmet);
        zombie.setDropChance(EquipmentSlot.HEAD, 0.0F);
    }

    /**
     * Vanilla only hands out the break-door goal on Hard; SKULL zombies do it on every
     * difficulty, so the goal is installed directly with an always-true predicate.
     */
    private static void enableDoorBreaking(Zombie zombie) {
        if (!SkullConfig.breakDoors) {
            return;
        }
        zombie.setCanBreakDoors(false);
        zombie.getGoalSelector().addGoal(1, new BreakDoorGoal(zombie, difficulty -> true));
        if (zombie.getNavigation() instanceof GroundPathNavigation ground) {
            ground.setCanOpenDoors(false);
        }
    }

    private static Holder<Enchantment> enchantment(Zombie zombie,
                                                   net.minecraft.resources.ResourceKey<Enchantment> key) {
        return zombie.level().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(key);
    }
}
