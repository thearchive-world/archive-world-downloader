// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import net.minecraft.entity.EntityType;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.server.SPacketSpawnMob;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.registry.IRegistry;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;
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
    private static final MobDataIds IDS = new MobDataIds(CUSTOM_NAME, CARRIED_BLOCK, FISH_FROM_BUCKET);

    private static final int LISTED = StayPut.LISTED;
    private static final int SIGNED = StayPut.LISTED | StayPut.KEEP_SIGN;

    @BeforeAll
    static void bootstrapVanillaStatics() {
        TestRegistries.bootstrap();
    }

    @Test
    void everyListedKindResolvesInThisVersionsRegistry() {
        Set<String> names = new TreeSet<>();
        for (EntityType<?> type : DespawningMobs.KINDS) {
            ResourceLocation key = IRegistry.ENTITY_TYPE.getKey(type);
            assertSame(type, IRegistry.ENTITY_TYPE.get(key), type + " is registered");
            names.add(key.toString());
        }

        assertEquals(25, DespawningMobs.KINDS.size());
        assertEquals(new TreeSet<>(ImmutableSet.of("minecraft:zombie", "minecraft:husk", "minecraft:drowned",
                "minecraft:skeleton", "minecraft:stray", "minecraft:creeper", "minecraft:spider",
                "minecraft:cave_spider", "minecraft:slime", "minecraft:magma_cube", "minecraft:enderman",
                "minecraft:witch", "minecraft:ghast", "minecraft:blaze", "minecraft:wither_skeleton",
                "minecraft:guardian", "minecraft:zombie_pigman", "minecraft:phantom",
                "minecraft:zombie_villager", "minecraft:bat", "minecraft:cod", "minecraft:salmon",
                "minecraft:tropical_fish", "minecraft:pufferfish", "minecraft:squid")), names);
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
        assertTrue(DespawningMobs.listed(EntityType.ZOMBIE));
        assertEquals(LISTED, facts(EntityType.ZOMBIE, ImmutableMap.of(), ImmutableMap.of()));
    }

    @Test
    void aVillagerIsNot() {
        assertFalse(DespawningMobs.listed(EntityType.VILLAGER));
        assertEquals(0, facts(EntityType.VILLAGER, ImmutableMap.of(), ImmutableMap.of()));
        assertEquals(0, facts(EntityType.VILLAGER, ImmutableMap.of(CUSTOM_NAME, name()), ImmutableMap.of()),
                "a kind not on the list carries no bit, a sign included");
    }

    @Test
    void aBatIsListedWithoutTheReturnSign() {
        assertTrue(DespawningMobs.listed(EntityType.BAT));
        assertEquals(LISTED | StayPut.NO_RETURN_SIGN, facts(EntityType.BAT, ImmutableMap.of(), ImmutableMap.of()));
        assertEquals(SIGNED | StayPut.NO_RETURN_SIGN,
                facts(EntityType.BAT, ImmutableMap.of(CUSTOM_NAME, name()), ImmutableMap.of()));
    }

    @Test
    void aNamedMobCarriesSign() {
        assertEquals(SIGNED, facts(EntityType.ZOMBIE, ImmutableMap.of(CUSTOM_NAME, name()), ImmutableMap.of()));
        assertEquals(LISTED, facts(EntityType.ZOMBIE, ImmutableMap.of(CUSTOM_NAME, Optional.empty()),
                ImmutableMap.of()), "the name cleared");
    }

    @Test
    void aFishFromBucketCarriesSign() {
        for (EntityType<?> fish : ImmutableSet.of(EntityType.COD, EntityType.SALMON, EntityType.TROPICAL_FISH,
                EntityType.PUFFERFISH)) {
            assertEquals(SIGNED, facts(fish, ImmutableMap.of(FISH_FROM_BUCKET, true), ImmutableMap.of()),
                    fish.toString());
            assertEquals(LISTED, facts(fish, ImmutableMap.of(FISH_FROM_BUCKET, false), ImmutableMap.of()),
                    fish.toString());
        }
        assertEquals(LISTED, facts(EntityType.ZOMBIE, ImmutableMap.of(FISH_FROM_BUCKET, true), ImmutableMap.of()),
                "the fish's key id names another key on a zombie");
    }

    @Test
    void anEndermanCarryingBlockCarriesSign() {
        Optional<?> grass = Optional.of(Blocks.GRASS_BLOCK.getDefaultState());
        assertEquals(SIGNED, facts(EntityType.ENDERMAN, ImmutableMap.of(CARRIED_BLOCK, grass), ImmutableMap.of()));
        assertEquals(LISTED, facts(EntityType.ENDERMAN, ImmutableMap.of(CARRIED_BLOCK, Optional.empty()),
                ImmutableMap.of()));
        assertEquals(LISTED, facts(EntityType.ZOMBIE, ImmutableMap.of(CARRIED_BLOCK, grass), ImmutableMap.of()),
                "the enderman's key id names another key on a zombie");
    }

    @Test
    void aZombieHoldingDiamondCarriesSign() {
        assertEquals(SIGNED, facts(EntityType.ZOMBIE, ImmutableMap.of(),
                ImmutableMap.of(EntityEquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND))));
        assertEquals(SIGNED, facts(EntityType.ZOMBIE, ImmutableMap.of(),
                ImmutableMap.of(EntityEquipmentSlot.FEET, new ItemStack(Items.DIAMOND))), "a diamond worn on the feet");
        assertEquals(LISTED, facts(EntityType.ZOMBIE, ImmutableMap.of(),
                ImmutableMap.of(EntityEquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD))),
                "a sword a zombie spawns with");
        assertEquals(LISTED, facts(EntityType.ZOMBIE, ImmutableMap.of(),
                ImmutableMap.of(EntityEquipmentSlot.OFFHAND, new ItemStack(Items.DIAMOND))),
                "the off hand is not judged");
    }

    @Test
    void aSkeletonHoldingItsBowDoesNot() {
        assertEquals(LISTED, facts(EntityType.SKELETON, ImmutableMap.of(),
                ImmutableMap.of(EntityEquipmentSlot.MAINHAND, new ItemStack(Items.BOW))));
        assertEquals(SIGNED, facts(EntityType.SKELETON, ImmutableMap.of(),
                ImmutableMap.of(EntityEquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND))),
                "the same hand holding a diamond");
    }

    @Test
    void aKindWithoutGearProfileIsNotJudgedByItsGear() {
        assertEquals(LISTED, facts(EntityType.CREEPER, ImmutableMap.of(),
                ImmutableMap.of(EntityEquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND))));
        assertEquals(SIGNED, facts(EntityType.ZOMBIE, ImmutableMap.of(),
                ImmutableMap.of(EntityEquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND))), "a kind with a profile");
    }

    @Test
    void aValueUnderAnotherKeysIdIsNoSign() {
        assertEquals(LISTED, facts(EntityType.ZOMBIE, ImmutableMap.of(FISH_FROM_BUCKET, name()), ImmutableMap.of()));
        assertEquals(SIGNED, facts(EntityType.ZOMBIE, ImmutableMap.of(CUSTOM_NAME, name()), ImmutableMap.of()),
                "the same value under the name's id");
    }

    @Test
    void anItemIsNotListed() {
        assertFalse(DespawningMobs.listed(EntityType.ITEM));
        assertEquals(0, facts(EntityType.ITEM, ImmutableMap.of(CUSTOM_NAME, name()), ImmutableMap.of()));
    }

    private static Optional<ITextComponent> name() {
        return Optional.of(new TextComponentString("Steve"));
    }

    private static int facts(EntityType<?> type, Map<Integer, ?> values, Map<EntityEquipmentSlot, ItemStack> stacks) {
        return DespawningMobs.facts(spawnOf(type), id -> values.get(id),
                slot -> stacks.getOrDefault(slot, ItemStack.EMPTY), IDS);
    }

    private static SPacketSpawnMob spawnOf(EntityType<?> type) {
        PacketBuffer buffer = new PacketBuffer(Unpooled.buffer());
        buffer.writeVarInt(1);
        buffer.writeUniqueId(new UUID(0, 1));
        buffer.writeVarInt(IRegistry.ENTITY_TYPE.getId(type));
        buffer.writeDouble(0.0);
        buffer.writeDouble(64.0);
        buffer.writeDouble(0.0);
        buffer.writeByte(0);
        buffer.writeByte(0);
        buffer.writeByte(0);
        buffer.writeShort(0);
        buffer.writeShort(0);
        buffer.writeShort(0);
        buffer.writeByte(255);
        SPacketSpawnMob packet = new SPacketSpawnMob();
        try {
            packet.readPacketData(buffer);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return packet;
    }
}
