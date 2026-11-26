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
import net.minecraft.entity.monster.EntityGuardian;
import net.minecraft.entity.monster.EntitySkeleton;
import net.minecraft.entity.monster.EntityZombie;
import net.minecraft.entity.monster.SkeletonType;
import net.minecraft.entity.passive.EntityBat;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.server.SPacketSpawnMob;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.core.RemovalRules;
import world.thearchive.wdl.core.StayPut;
import world.thearchive.wdl.testsupport.TestRegistries;

class DespawningMobsTest {
    // Made up and distinct, and none the game's own, so a key read under a hard-coded id finds nothing here.
    private static final int CUSTOM_NAME = 50;
    private static final int CARRIED_BLOCK = 51;
    private static final int GUARDIAN_STATUS = 52;
    private static final int SKELETON_VARIANT = 53;
    private static final MobDataIds IDS = new MobDataIds(CUSTOM_NAME, CARRIED_BLOCK, GUARDIAN_STATUS, SKELETON_VARIANT);

    private static final int LISTED = StayPut.LISTED;
    private static final int SIGNED = StayPut.LISTED | StayPut.KEEP_SIGN;

    @BeforeAll
    static void bootstrapVanillaStatics() {
        TestRegistries.bootstrap();
    }

    @Test
    void everyListedKindResolvesInThisVersionsRegistry() {
        Set<String> names = new TreeSet<>();
        for (String name : DespawningMobs.KINDS) {
            Class<? extends Entity> type = EntityList.NAME_TO_CLASS.get(name);
            assertNotNull(type, name + " is registered");
            assertSame(type, EntityList.getClassFromID(mobType(type)), name + " is registered under its id");
            assertEquals(name, EntityList.getEntityStringFromClass(type), name + " is its class's name");
            names.add(name);
        }

        assertEquals(15, DespawningMobs.KINDS.size());
        assertEquals(new TreeSet<>(ImmutableSet.of("Zombie", "Skeleton", "Creeper", "Spider", "CaveSpider", "Slime",
                "LavaSlime", "Enderman", "Witch", "Ghast", "Blaze", "Guardian", "PigZombie", "Bat", "Squid")), names);
    }

    @Test
    void everyListedKindIsLiving() {
        for (String name : DespawningMobs.KINDS) {
            assertEquals(RemovalRules.Kind.LIVING, EntityKinds.of(spawnOf(EntityList.NAME_TO_CLASS.get(name))),
                    name + ": the poll offers only a living kind's removal to the rule");
        }
    }

    @Test
    void aZombieIsListed() {
        assertTrue(DespawningMobs.listed("Zombie"));
        assertEquals(LISTED, facts(EntityZombie.class, ImmutableMap.of(), ImmutableMap.of()));
    }

    @Test
    void aVillagerIsNot() {
        assertFalse(DespawningMobs.listed("Villager"));
        assertEquals(0, facts(EntityVillager.class, ImmutableMap.of(), ImmutableMap.of()));
        assertEquals(0, facts(EntityVillager.class, ImmutableMap.of(CUSTOM_NAME, name()), ImmutableMap.of()),
                "a kind not on the list carries no bit, a sign included");
    }

    @Test
    void aBatIsListedWithoutTheReturnSign() {
        assertTrue(DespawningMobs.listed("Bat"));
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
        for (SkeletonType variant : new SkeletonType[] { SkeletonType.NORMAL, SkeletonType.STRAY }) {
            assertEquals(LISTED, facts(EntitySkeleton.class, ImmutableMap.of(SKELETON_VARIANT, variant.getId()),
                    ImmutableMap.of(EntityEquipmentSlot.MAINHAND, new ItemStack(Items.BOW))),
                    variant + " with its bow");
            assertEquals(SIGNED, facts(EntitySkeleton.class, ImmutableMap.of(SKELETON_VARIANT, variant.getId()),
                    ImmutableMap.of(EntityEquipmentSlot.MAINHAND, new ItemStack(Items.STONE_SWORD))),
                    variant + " with a stone sword");
        }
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
        assertFalse(DespawningMobs.listed("Item"));
        assertEquals(0, facts(EntityItem.class, ImmutableMap.of(CUSTOM_NAME, name()), ImmutableMap.of()));
    }

    @Test
    void aGuardianWithoutItsStatusCarriesTheKeepSign() {
        assertTrue(DespawningMobs.listed("Guardian"));
        assertEquals(SIGNED, facts(EntityGuardian.class, ImmutableMap.of(), ImmutableMap.of()),
                "until its status arrives it may be an elder, so it is never marked, and its removal is noted");
        assertEquals(SIGNED, facts(EntityGuardian.class, ImmutableMap.of(CUSTOM_NAME, name()), ImmutableMap.of()),
                "a name adds nothing");
        assertEquals(SIGNED, facts(EntityGuardian.class, ImmutableMap.of(GUARDIAN_STATUS, name()), ImmutableMap.of()),
                "a value of another type under the status id is no status");
    }

    @Test
    void anElderGuardianIsNotListed() {
        assertEquals(0, facts(EntityGuardian.class, ImmutableMap.of(GUARDIAN_STATUS, (byte) 4), ImmutableMap.of()));
        assertEquals(0, facts(EntityGuardian.class, ImmutableMap.of(GUARDIAN_STATUS, (byte) 6), ImmutableMap.of()),
                "an elder that moves");
    }

    @Test
    void aPlainGuardianIsListed() {
        assertEquals(LISTED, facts(EntityGuardian.class, ImmutableMap.of(GUARDIAN_STATUS, (byte) 0),
                ImmutableMap.of()));
        assertEquals(LISTED, facts(EntityGuardian.class, ImmutableMap.of(GUARDIAN_STATUS, (byte) 2),
                ImmutableMap.of()), "one that moves");
        assertEquals(LISTED, facts(EntityZombie.class, ImmutableMap.of(GUARDIAN_STATUS, (byte) 4), ImmutableMap.of()),
                "the guardian's key id names another key on a zombie");
    }

    @Test
    void aZombieWithoutVariantIsListed() {
        assertEquals(LISTED, facts(EntityZombie.class, ImmutableMap.of(),
                ImmutableMap.of(EntityEquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SHOVEL))));
        assertEquals(LISTED, facts(EntityZombie.class, ImmutableMap.of(SKELETON_VARIANT, witherSkeleton()),
                ImmutableMap.of(EntityEquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD))),
                "the skeleton's key id names another key on a zombie, which keeps its own gear");
    }

    @Test
    void aSkeletonWithoutVariantIsListed() {
        assertEquals(LISTED, facts(EntitySkeleton.class, ImmutableMap.of(),
                ImmutableMap.of(EntityEquipmentSlot.MAINHAND, new ItemStack(Items.BOW))));
        assertEquals(SIGNED, facts(EntitySkeleton.class, ImmutableMap.of(),
                ImmutableMap.of(EntityEquipmentSlot.MAINHAND, new ItemStack(Items.STONE_SWORD))),
                "judged by the plain skeleton's gear");
    }

    @Test
    void aWitherSkeletonHoldingItsStoneSwordCarriesNoSign() {
        assertEquals(LISTED, facts(EntitySkeleton.class, ImmutableMap.of(SKELETON_VARIANT, witherSkeleton()),
                ImmutableMap.of(EntityEquipmentSlot.MAINHAND, new ItemStack(Items.STONE_SWORD))));
        assertEquals(SIGNED, facts(EntitySkeleton.class, ImmutableMap.of(SKELETON_VARIANT, witherSkeleton()),
                ImmutableMap.of(EntityEquipmentSlot.MAINHAND, new ItemStack(Items.BOW))),
                "the plain skeleton's bow is no wither skeleton's gear");
    }

    private static int witherSkeleton() {
        return SkeletonType.WITHER.getId();
    }

    private static String name() {
        return "Steve";
    }

    private static int facts(Class<? extends Entity> type, Map<Integer, ?> values,
            Map<EntityEquipmentSlot, ItemStack> stacks) {
        return DespawningMobs.facts(spawnOf(type), id -> values.get(id), stacks::get, IDS);
    }

    private static int mobType(Class<? extends Entity> type) {
        for (Map.Entry<Integer, Class<? extends Entity>> entry : EntityList.ID_TO_CLASS.entrySet()) {
            if (entry.getValue() == type) {
                return entry.getKey();
            }
        }
        throw new AssertionError(type + " has no entity id");
    }

    private static SPacketSpawnMob spawnOf(Class<? extends Entity> type) {
        PacketBuffer buffer = new PacketBuffer(Unpooled.buffer());
        buffer.writeVarInt(1);
        buffer.writeUniqueId(new UUID(0, 1));
        buffer.writeByte(mobType(type));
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
