// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.collect.ImmutableMap;
import java.util.Map;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityType;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.testsupport.HeadlessLevel;
import world.thearchive.wdl.testsupport.TestRegistries;

class NaturalEquipmentTest {
    @BeforeAll
    static void bootstrap() {
        TestRegistries.bootstrap();
    }

    private static ItemStack of(Item item) {
        return new ItemStack(item);
    }

    @Test
    void zombieMainhandIronToolsAreNaturalOtherWeaponsAreNot() {
        assertTrue(
                NaturalEquipment.isNaturalFor(EntityType.ZOMBIE, EntityEquipmentSlot.MAINHAND, of(Items.IRON_SWORD)));
        assertTrue(
                NaturalEquipment.isNaturalFor(EntityType.ZOMBIE, EntityEquipmentSlot.MAINHAND, of(Items.IRON_SHOVEL)));
        assertFalse(NaturalEquipment.isNaturalFor(EntityType.ZOMBIE, EntityEquipmentSlot.MAINHAND,
                of(Items.DIAMOND_SWORD)));
        assertFalse(NaturalEquipment.isNaturalFor(EntityType.ZOMBIE, EntityEquipmentSlot.MAINHAND,
                of(Blocks.GRASS_BLOCK.asItem())));
        assertFalse(
                NaturalEquipment.isNaturalFor(EntityType.ZOMBIE, EntityEquipmentSlot.MAINHAND, of(Items.WOODEN_SWORD)));
    }

    @Test
    void zombieArmorSixMaterialsNaturalExoticArmorNot() {
        assertTrue(NaturalEquipment.isNaturalFor(EntityType.ZOMBIE, EntityEquipmentSlot.HEAD, of(Items.IRON_HELMET)));
        assertTrue(NaturalEquipment.isNaturalFor(EntityType.ZOMBIE, EntityEquipmentSlot.FEET, of(Items.DIAMOND_BOOTS)));
        assertFalse(
                NaturalEquipment.isNaturalFor(EntityType.ZOMBIE, EntityEquipmentSlot.HEAD, of(Items.TURTLE_HELMET)));
    }

    @Test
    void naturalHeadItemsAreCarvedOutGlobally() {
        assertTrue(NaturalEquipment.isNaturalFor(EntityType.ZOMBIE, EntityEquipmentSlot.HEAD,
                of(Blocks.CARVED_PUMPKIN.asItem())));
        assertTrue(NaturalEquipment.isNaturalFor(EntityType.SKELETON, EntityEquipmentSlot.HEAD,
                of(Blocks.JACK_O_LANTERN.asItem())));
        // No raid captain wears the ominous banner before 1.14.
        assertFalse(
                NaturalEquipment.isNaturalFor(EntityType.VINDICATOR, EntityEquipmentSlot.HEAD, of(Items.WHITE_BANNER)));
    }

    @Test
    void perTypeMainhandPools() {
        assertTrue(NaturalEquipment.isNaturalFor(EntityType.SKELETON, EntityEquipmentSlot.MAINHAND, of(Items.BOW)));
        assertFalse(
                NaturalEquipment.isNaturalFor(EntityType.SKELETON, EntityEquipmentSlot.MAINHAND, of(Items.IRON_SWORD)));
        assertTrue(NaturalEquipment.isNaturalFor(EntityType.DROWNED, EntityEquipmentSlot.MAINHAND, of(Items.TRIDENT)));
        assertFalse(
                NaturalEquipment.isNaturalFor(EntityType.DROWNED, EntityEquipmentSlot.MAINHAND, of(Items.IRON_SWORD)));
        assertTrue(NaturalEquipment.isNaturalFor(EntityType.WITHER_SKELETON, EntityEquipmentSlot.MAINHAND,
                of(Items.STONE_SWORD)));
        assertTrue(NaturalEquipment.isNaturalFor(EntityType.ZOMBIE_PIGMAN, EntityEquipmentSlot.MAINHAND,
                of(Items.GOLDEN_SWORD)));
        assertFalse(NaturalEquipment.isNaturalFor(EntityType.ZOMBIE_PIGMAN, EntityEquipmentSlot.MAINHAND,
                of(Items.IRON_SWORD)));
    }

    @Test
    void typeSpecificArmorPools() {
        assertTrue(NaturalEquipment.isNaturalFor(EntityType.ZOMBIE, EntityEquipmentSlot.CHEST,
                of(Items.GOLDEN_CHESTPLATE)));
        assertFalse(
                NaturalEquipment.isNaturalFor(EntityType.DROWNED, EntityEquipmentSlot.CHEST,
                        of(Items.LEATHER_CHESTPLATE)));
    }

    @Test
    void offhandIsNeverInferred() {
        assertTrue(NaturalEquipment.isNaturalFor(EntityType.ZOMBIE_PIGMAN, EntityEquipmentSlot.OFFHAND,
                of(Items.GOLD_INGOT)));
        assertFalse(NaturalEquipment.PICKUP_SLOTS.contains(EntityEquipmentSlot.OFFHAND));
    }

    @Test
    void gearedTypeMembership() {
        assertTrue(NaturalEquipment.isGearedType(EntityType.ZOMBIE));
        assertFalse(NaturalEquipment.isGearedType(EntityType.CREEPER));
        assertTrue(NaturalEquipment.isNaturalFor(EntityType.CREEPER, EntityEquipmentSlot.MAINHAND,
                of(Items.DIAMOND_SWORD)));
    }

    @Test
    void lootScanFlagsUnnaturalItemsInPickupSlots() {
        EntityLiving zombie = new GearedMob(EntityType.ZOMBIE,
                ImmutableMap.of(EntityEquipmentSlot.MAINHAND, of(Items.DIAMOND_SWORD)));
        assertTrue(NaturalEquipment.wasLootEquipped(zombie), "an out-of-pool mainhand proves the pickup ran");
    }

    @Test
    void lootScanAcceptsAllNaturalGear() {
        EntityLiving zombie = new GearedMob(EntityType.ZOMBIE, ImmutableMap.of(
                EntityEquipmentSlot.MAINHAND, of(Items.IRON_SWORD),
                EntityEquipmentSlot.HEAD, of(Items.IRON_HELMET)));
        assertFalse(NaturalEquipment.wasLootEquipped(zombie), "in-pool gear stays ambiguous, never inferred");
    }

    @Test
    void lootScanIgnoresEmptySlots() {
        EntityLiving zombie = new GearedMob(EntityType.ZOMBIE, ImmutableMap.of());
        assertFalse(NaturalEquipment.wasLootEquipped(zombie), "empty slots are no evidence of a pickup");
    }

    @Test
    void lootScanNeverInfersAgainstUngearedTypes() {
        EntityLiving pig = new GearedMob(EntityType.PIG,
                ImmutableMap.of(EntityEquipmentSlot.MAINHAND, of(Items.DIAMOND_SWORD)));
        assertFalse(NaturalEquipment.wasLootEquipped(pig), "a type with no spawn-gear profile is never inferred");
    }

    private static final class GearedMob extends EntityLiving {
        private final Map<EntityEquipmentSlot, ItemStack> gear;

        GearedMob(EntityType<? extends EntityLiving> type, Map<EntityEquipmentSlot, ItemStack> gear) {
            super(type, HeadlessLevel.get());
            this.gear = gear;
        }

        @Override
        public ItemStack getItemStackFromSlot(EntityEquipmentSlot slot) {
            return gear.getOrDefault(slot, ItemStack.EMPTY);
        }
    }
}
