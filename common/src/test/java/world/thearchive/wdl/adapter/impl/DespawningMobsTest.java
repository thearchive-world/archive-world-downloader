// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.core.RemovalRules;
import world.thearchive.wdl.core.StayPut;
import world.thearchive.wdl.testsupport.TestRegistries;

class DespawningMobsTest {
    // Made up and distinct, and none the game's own, so a key read under a hard-coded id finds nothing here.
    private static final int CUSTOM_NAME = 50;
    private static final int CARRIED_BLOCK = 51;
    private static final int FISH_FROM_BUCKET = 52;
    private static final int HORSE_FLAGS = 53;
    private static final int TAMABLE_FLAGS = 54;
    private static final int SULFUR_CUBE_FROM_BUCKET = 55;
    private static final MobDataIds IDS = new MobDataIds(CUSTOM_NAME, CARRIED_BLOCK, FISH_FROM_BUCKET, HORSE_FLAGS,
            TAMABLE_FLAGS, SULFUR_CUBE_FROM_BUCKET);

    private static final int LISTED = StayPut.LISTED;
    private static final int SIGNED = StayPut.LISTED | StayPut.KEEP_SIGN;

    @BeforeAll
    static void bootstrapVanillaStatics() {
        TestRegistries.frozen();
    }

    @Test
    void everyListedKindResolvesInThisVersionsRegistry() {
        Set<String> names = new TreeSet<>();
        for (EntityType<?> type : DespawningMobs.KINDS) {
            Optional<ResourceKey<EntityType<?>>> key = BuiltInRegistries.ENTITY_TYPE.getResourceKey(type);
            assertTrue(key.isPresent(), type + " is registered");
            names.add(key.get().identifier().toString());
        }

        assertEquals(35, DespawningMobs.KINDS.size());
        assertEquals(new TreeSet<>(Set.of("minecraft:zombie", "minecraft:husk", "minecraft:drowned",
                "minecraft:skeleton", "minecraft:stray", "minecraft:bogged", "minecraft:parched", "minecraft:creeper",
                "minecraft:spider", "minecraft:cave_spider", "minecraft:slime", "minecraft:magma_cube",
                "minecraft:sulfur_cube", "minecraft:enderman", "minecraft:witch", "minecraft:ghast", "minecraft:blaze",
                "minecraft:wither_skeleton", "minecraft:guardian", "minecraft:pillager", "minecraft:hoglin",
                "minecraft:zombified_piglin", "minecraft:zombie_horse", "minecraft:phantom",
                "minecraft:zombie_villager", "minecraft:piglin", "minecraft:bat", "minecraft:cod", "minecraft:salmon",
                "minecraft:tropical_fish", "minecraft:pufferfish", "minecraft:squid", "minecraft:glow_squid",
                "minecraft:nautilus", "minecraft:frostbite")), names);
    }

    @Test
    void everyListedKindIsLiving() {
        for (EntityType<?> type : DespawningMobs.KINDS) {
            assertEquals(RemovalRules.Kind.LIVING, EntityKinds.of(spawnOf(type)),
                    type + ": the poll offers only a living kind's removal to the rule");
        }
    }

    @Test
    void aZombieIsListed() {
        assertTrue(DespawningMobs.listed(EntityTypes.ZOMBIE));
        assertEquals(LISTED, facts(EntityTypes.ZOMBIE, Map.of(), Map.of()));
    }

    @Test
    void aVillagerIsNot() {
        assertFalse(DespawningMobs.listed(EntityTypes.VILLAGER));
        assertEquals(0, facts(EntityTypes.VILLAGER, Map.of(), Map.of()));
        assertEquals(0, facts(EntityTypes.VILLAGER, Map.of(CUSTOM_NAME, name()), Map.of()),
                "a kind not on the list carries no bit, a sign included");
    }

    @Test
    void aBatIsListedWithoutTheReturnSign() {
        assertTrue(DespawningMobs.listed(EntityTypes.BAT));
        assertEquals(LISTED | StayPut.NO_RETURN_SIGN, facts(EntityTypes.BAT, Map.of(), Map.of()));
        assertEquals(SIGNED | StayPut.NO_RETURN_SIGN, facts(EntityTypes.BAT, Map.of(CUSTOM_NAME, name()), Map.of()));
    }

    @Test
    void aNamedMobCarriesSign() {
        assertEquals(SIGNED, facts(EntityTypes.ZOMBIE, Map.of(CUSTOM_NAME, name()), Map.of()));
        assertEquals(LISTED, facts(EntityTypes.ZOMBIE, Map.of(CUSTOM_NAME, Optional.empty()), Map.of()),
                "the name cleared");
    }

    @Test
    void aTamedZombieHorseCarriesSign() {
        assertEquals(SIGNED, facts(EntityTypes.ZOMBIE_HORSE, Map.of(HORSE_FLAGS, (byte) 2), Map.of()));
        assertEquals(LISTED, facts(EntityTypes.ZOMBIE_HORSE, Map.of(HORSE_FLAGS, (byte) ~2), Map.of()),
                "every flag but the tame one");
        assertEquals(LISTED, facts(EntityTypes.ZOMBIE, Map.of(HORSE_FLAGS, (byte) 2), Map.of()),
                "the horse's key id names another key on a zombie");
    }

    @Test
    void aTamedNautilusCarriesSign() {
        assertEquals(SIGNED, facts(EntityTypes.NAUTILUS, Map.of(TAMABLE_FLAGS, (byte) 4), Map.of()));
        assertEquals(LISTED, facts(EntityTypes.NAUTILUS, Map.of(TAMABLE_FLAGS, (byte) ~4), Map.of()),
                "every flag but the tame one");
        assertEquals(LISTED, facts(EntityTypes.ZOMBIE, Map.of(TAMABLE_FLAGS, (byte) 4), Map.of()),
                "the tamable animal's key id names another key on a zombie");
    }

    @Test
    void aFishFromBucketCarriesSign() {
        for (EntityType<?> fish : Set.of(EntityTypes.COD, EntityTypes.SALMON, EntityTypes.TROPICAL_FISH,
                EntityTypes.PUFFERFISH)) {
            assertEquals(SIGNED, facts(fish, Map.of(FISH_FROM_BUCKET, true), Map.of()), fish.toString());
            assertEquals(LISTED, facts(fish, Map.of(FISH_FROM_BUCKET, false), Map.of()), fish.toString());
        }
        assertEquals(LISTED, facts(EntityTypes.ZOMBIE, Map.of(FISH_FROM_BUCKET, true), Map.of()),
                "the fish's key id names another key on a zombie");
    }

    @Test
    void aSulfurCubeFromBucketCarriesSign() {
        assertEquals(SIGNED, facts(EntityTypes.SULFUR_CUBE, Map.of(SULFUR_CUBE_FROM_BUCKET, true), Map.of()));
        assertEquals(LISTED, facts(EntityTypes.SULFUR_CUBE, Map.of(SULFUR_CUBE_FROM_BUCKET, false), Map.of()));
        assertEquals(LISTED, facts(EntityTypes.ZOMBIE, Map.of(SULFUR_CUBE_FROM_BUCKET, true), Map.of()),
                "the sulfur cube's key id names another key on a zombie");
    }

    @Test
    void anEndermanCarryingBlockCarriesSign() {
        Optional<?> grass = Optional.of(Blocks.GRASS_BLOCK.defaultBlockState());
        assertEquals(SIGNED, facts(EntityTypes.ENDERMAN, Map.of(CARRIED_BLOCK, grass), Map.of()));
        assertEquals(LISTED, facts(EntityTypes.ENDERMAN, Map.of(CARRIED_BLOCK, Optional.empty()), Map.of()));
        assertEquals(LISTED, facts(EntityTypes.ZOMBIE, Map.of(CARRIED_BLOCK, grass), Map.of()),
                "the enderman's key id names another key on a zombie");
    }

    @Test
    void aSaddledMobCarriesSign() {
        assertEquals(SIGNED, facts(EntityTypes.ZOMBIE_HORSE, Map.of(),
                Map.of(EquipmentSlot.SADDLE, new ItemStack(Items.SADDLE))));
        assertEquals(LISTED, facts(EntityTypes.ZOMBIE_HORSE, Map.of(), Map.of()));
    }

    @Test
    void aMobWithBodyItemCarriesSign() {
        assertEquals(SIGNED, facts(EntityTypes.NAUTILUS, Map.of(),
                Map.of(EquipmentSlot.BODY, new ItemStack(Items.IRON_NAUTILUS_ARMOR))));
        assertEquals(LISTED, facts(EntityTypes.NAUTILUS, Map.of(), Map.of()));
        assertEquals(SIGNED, facts(EntityTypes.SULFUR_CUBE, Map.of(),
                Map.of(EquipmentSlot.BODY, new ItemStack(Items.STONE))), "a block a sulfur cube swallowed");
        assertEquals(LISTED, facts(EntityTypes.SULFUR_CUBE, Map.of(), Map.of()));
    }

    @Test
    void aZombieHoldingDiamondCarriesSign() {
        assertEquals(SIGNED, facts(EntityTypes.ZOMBIE, Map.of(),
                Map.of(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND))));
        assertEquals(SIGNED, facts(EntityTypes.ZOMBIE, Map.of(),
                Map.of(EquipmentSlot.FEET, new ItemStack(Items.DIAMOND))), "a diamond worn on the feet");
        assertEquals(LISTED, facts(EntityTypes.ZOMBIE, Map.of(),
                Map.of(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD))), "a sword a zombie spawns with");
        assertEquals(LISTED, facts(EntityTypes.ZOMBIE, Map.of(),
                Map.of(EquipmentSlot.OFFHAND, new ItemStack(Items.DIAMOND))), "the off hand is not judged");
    }

    @Test
    void aSkeletonHoldingItsBowDoesNot() {
        assertEquals(LISTED, facts(EntityTypes.SKELETON, Map.of(),
                Map.of(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW))));
        assertEquals(SIGNED, facts(EntityTypes.SKELETON, Map.of(),
                Map.of(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND))), "the same hand holding a diamond");
    }

    @Test
    void aKindWithoutGearProfileIsNotJudgedByItsGear() {
        assertEquals(LISTED, facts(EntityTypes.CREEPER, Map.of(),
                Map.of(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND))));
        assertEquals(SIGNED, facts(EntityTypes.ZOMBIE, Map.of(),
                Map.of(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND))), "a kind with a profile");
    }

    @Test
    void aValueUnderAnotherKeysIdIsNoSign() {
        assertEquals(LISTED, facts(EntityTypes.ZOMBIE, Map.of(FISH_FROM_BUCKET, name()), Map.of()));
        assertEquals(SIGNED, facts(EntityTypes.ZOMBIE, Map.of(CUSTOM_NAME, name()), Map.of()),
                "the same value under the name's id");
    }

    @Test
    void anItemIsNotListed() {
        assertFalse(DespawningMobs.listed(EntityTypes.ITEM));
        assertEquals(0, facts(EntityTypes.ITEM, Map.of(CUSTOM_NAME, name()), Map.of()));
    }

    private static Optional<Component> name() {
        return Optional.of(Component.literal("Steve"));
    }

    private static int facts(EntityType<?> type, Map<Integer, ?> values, Map<EquipmentSlot, ItemStack> stacks) {
        return DespawningMobs.facts(spawnOf(type), id -> values.get(id),
                slot -> stacks.getOrDefault(slot, ItemStack.EMPTY), IDS);
    }

    private static ClientboundAddEntityPacket spawnOf(EntityType<?> type) {
        return new ClientboundAddEntityPacket(1, new UUID(0, 1), 0.0, 64.0, 0.0, 0f, 0f, type, 0, Vec3.ZERO, 0.0);
    }
}
