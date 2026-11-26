// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.base.Optional;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.monster.EntityCreeper;
import net.minecraft.entity.monster.EntityEnderman;
import net.minecraft.entity.monster.EntitySkeleton;
import net.minecraft.entity.monster.EntityZombie;
import net.minecraft.entity.passive.EntityBat;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.server.SPacketSpawnMob;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.core.RemovalRules;
import world.thearchive.wdl.core.StayPut;
import world.thearchive.wdl.testsupport.TestRegistries;

class DespawningMobsTest {
    // Made up and distinct, and none the game's own, so a key read under a hard-coded id finds nothing here.
    private static final int CUSTOM_NAME = 50;
    private static final int CARRIED_BLOCK = 51;
    private static final MobDataIds IDS = new MobDataIds(CUSTOM_NAME, CARRIED_BLOCK);

    private static final int LISTED = StayPut.LISTED;
    private static final int SIGNED = StayPut.LISTED | StayPut.KEEP_SIGN;

    @BeforeAll
    static void bootstrapVanillaStatics() {
        TestRegistries.bootstrap();
    }

    @Test
    void everyListedKindResolvesInThisVersionsRegistry() {
        Set<String> names = new TreeSet<>();
        for (ResourceLocation key : DespawningMobs.KINDS) {
            Class<? extends Entity> type = EntityList.getClass(key);
            assertNotNull(type, key + " is registered");
            assertSame(type, EntityList.getClassFromID(EntityList.getID(type)), key + " is registered under its id");
            assertEquals(key, EntityList.getKey(type), key + " is its class's key");
            names.add(key.toString());
        }

        assertEquals(19, DespawningMobs.KINDS.size());
        assertEquals(new TreeSet<>(ImmutableSet.of("minecraft:zombie", "minecraft:husk", "minecraft:skeleton",
                "minecraft:stray", "minecraft:creeper", "minecraft:spider", "minecraft:cave_spider", "minecraft:slime",
                "minecraft:magma_cube", "minecraft:enderman", "minecraft:witch", "minecraft:ghast", "minecraft:blaze",
                "minecraft:wither_skeleton", "minecraft:guardian", "minecraft:zombie_pigman",
                "minecraft:zombie_villager", "minecraft:bat", "minecraft:squid")), names);
    }

    @Test
    void everyListedKindIsLiving() {
        for (ResourceLocation key : DespawningMobs.KINDS) {
            assertEquals(RemovalRules.Kind.LIVING, EntityKinds.of(spawnOf(EntityList.getClass(key))),
                    key + ": the poll offers only a living kind's removal to the rule");
        }
    }

    @Test
    void aZombieIsListed() {
        assertTrue(DespawningMobs.listed(new ResourceLocation("zombie")));
        assertEquals(LISTED, facts(EntityZombie.class, ImmutableMap.of(), ImmutableMap.of()));
    }

    @Test
    void aVillagerIsNot() {
        assertFalse(DespawningMobs.listed(new ResourceLocation("villager")));
        assertEquals(0, facts(EntityVillager.class, ImmutableMap.of(), ImmutableMap.of()));
        assertEquals(0, facts(EntityVillager.class, ImmutableMap.of(CUSTOM_NAME, name()), ImmutableMap.of()),
                "a kind not on the list carries no bit, a sign included");
    }

    @Test
    void aBatIsListedWithoutTheReturnSign() {
        assertTrue(DespawningMobs.listed(new ResourceLocation("bat")));
        assertEquals(LISTED | StayPut.NO_RETURN_SIGN, facts(EntityBat.class, ImmutableMap.of(), ImmutableMap.of()));
        assertEquals(SIGNED | StayPut.NO_RETURN_SIGN,
                facts(EntityBat.class, ImmutableMap.of(CUSTOM_NAME, name()), ImmutableMap.of()));
    }

    @Test
    void aNamedMobCarriesSign() {
        assertEquals(SIGNED, facts(EntityZombie.class, ImmutableMap.of(CUSTOM_NAME, name()), ImmutableMap.of()));
        assertEquals(LISTED, facts(EntityZombie.class, ImmutableMap.of(CUSTOM_NAME, ""), ImmutableMap.of()),
                "the name cleared");
    }

    @Test
    void anEndermanCarryingBlockCarriesSign() {
        Optional<IBlockState> grass = Optional.of(Blocks.GRASS.getDefaultState());
        assertEquals(SIGNED, facts(EntityEnderman.class, ImmutableMap.of(CARRIED_BLOCK, grass), ImmutableMap.of()));
        assertEquals(LISTED, facts(EntityEnderman.class, ImmutableMap.of(CARRIED_BLOCK, Optional.absent()),
                ImmutableMap.of()));
        assertEquals(LISTED, facts(EntityZombie.class, ImmutableMap.of(CARRIED_BLOCK, grass), ImmutableMap.of()),
                "the enderman's key id names another key on a zombie");
    }

    @Test
    void aZombieHoldingDiamondCarriesSign() {
        assertEquals(SIGNED, facts(EntityZombie.class, ImmutableMap.of(),
                ImmutableMap.of(EntityEquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND))));
        assertEquals(SIGNED, facts(EntityZombie.class, ImmutableMap.of(),
                ImmutableMap.of(EntityEquipmentSlot.FEET, new ItemStack(Items.DIAMOND))), "a diamond worn on the feet");
        assertEquals(LISTED, facts(EntityZombie.class, ImmutableMap.of(),
                ImmutableMap.of(EntityEquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD))),
                "a sword a zombie spawns with");
        assertEquals(LISTED, facts(EntityZombie.class, ImmutableMap.of(),
                ImmutableMap.of(EntityEquipmentSlot.OFFHAND, new ItemStack(Items.DIAMOND))),
                "the off hand is not judged");
    }

    @Test
    void aSkeletonHoldingItsBowDoesNot() {
        assertEquals(LISTED, facts(EntitySkeleton.class, ImmutableMap.of(),
                ImmutableMap.of(EntityEquipmentSlot.MAINHAND, new ItemStack(Items.BOW))));
        assertEquals(SIGNED, facts(EntitySkeleton.class, ImmutableMap.of(),
                ImmutableMap.of(EntityEquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND))),
                "the same hand holding a diamond");
    }

    @Test
    void aKindWithoutGearProfileIsNotJudgedByItsGear() {
        assertEquals(LISTED, facts(EntityCreeper.class, ImmutableMap.of(),
                ImmutableMap.of(EntityEquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND))));
        assertEquals(SIGNED, facts(EntityZombie.class, ImmutableMap.of(),
                ImmutableMap.of(EntityEquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND))), "a kind with a profile");
    }

    @Test
    void aValueUnderAnotherKeysIdIsNoSign() {
        assertEquals(LISTED, facts(EntityZombie.class, ImmutableMap.of(CARRIED_BLOCK, name()), ImmutableMap.of()));
        assertEquals(SIGNED, facts(EntityZombie.class, ImmutableMap.of(CUSTOM_NAME, name()), ImmutableMap.of()),
                "the same value under the name's id");
    }

    @Test
    void anItemIsNotListed() {
        assertFalse(DespawningMobs.listed(new ResourceLocation("item")));
        assertEquals(0, facts(EntityItem.class, ImmutableMap.of(CUSTOM_NAME, name()), ImmutableMap.of()));
    }

    private static String name() {
        return "Steve";
    }

    private static int facts(Class<? extends Entity> type, Map<Integer, ?> values,
            Map<EntityEquipmentSlot, ItemStack> stacks) {
        return DespawningMobs.facts(spawnOf(type), id -> values.get(id),
                slot -> stacks.getOrDefault(slot, ItemStack.EMPTY), IDS);
    }

    private static SPacketSpawnMob spawnOf(Class<? extends Entity> type) {
        PacketBuffer buffer = new PacketBuffer(Unpooled.buffer());
        buffer.writeVarInt(1);
        buffer.writeUniqueId(new UUID(0, 1));
        buffer.writeVarInt(EntityList.getID(type));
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
