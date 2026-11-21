// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.UUID;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityMinecartHopper;
import net.minecraft.entity.monster.EntityZombie;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.network.Packet;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.server.SPacketSpawnExperienceOrb;
import net.minecraft.network.play.server.SPacketSpawnMob;
import net.minecraft.network.play.server.SPacketSpawnObject;
import net.minecraft.network.play.server.SPacketSpawnPainting;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.core.RemovalRules;
import world.thearchive.wdl.testsupport.HeadlessLevel;
import world.thearchive.wdl.testsupport.TestRegistries;

class EntityKindsTest {
    @BeforeAll
    static void bootstrapVanillaStatics() {
        TestRegistries.bootstrap();
    }

    @Test
    void zombiesVillagersAndArmorStandsAreLiving() {
        assertEquals(RemovalRules.Kind.LIVING, EntityKinds.of(mob(EntityZombie.class)));
        assertEquals(RemovalRules.Kind.LIVING, EntityKinds.of(mob(EntityVillager.class)));
        assertEquals(RemovalRules.Kind.LIVING, kindOf(78),
                "an armor stand has health and arrives as an object, so it is living though it is no mob");
    }

    @Test
    void snowballsAndEggsAreThrown() {
        assertEquals(RemovalRules.Kind.THROWN, kindOf(61));
        assertEquals(RemovalRules.Kind.THROWN, kindOf(62));
    }

    @Test
    void fireworkRocketsAreFireworks() {
        assertEquals(RemovalRules.Kind.FIREWORK, kindOf(76));
    }

    @Test
    void anItemIsAnItem() {
        assertEquals(RemovalRules.Kind.ITEM, kindOf(2));
    }

    @Test
    void anItemIsAnItemOnEveryThread() {
        assertTrue(EntityKinds.isItem(spawnOf(2, 1, 0, 0, 0)));
        assertFalse(EntityKinds.isItem(spawnOf(71, 3, 0, 0, 0)), "a frame carries a stack but is no item");
        assertFalse(EntityKinds.isItem(spawnOf(76, 0, 0, 0, 0)), "a rocket carries a stack but is no item");
        assertFalse(EntityKinds.isItem(experienceOrb()), "an orb's spawn packet is no item's");
    }

    @Test
    void aHopperMinecartIsCart() {
        assertTrue(EntityKinds.isHopperMinecart(spawnOf(10, 5, 0, 0, 0)));
        assertFalse(EntityKinds.isHopperMinecart(spawnOf(10, 1, 0, 0, 0)),
                "a chest minecart holds items but takes none in");
        assertFalse(EntityKinds.isHopperMinecart(experienceOrb()), "an orb's spawn packet is no cart's");
    }

    @Test
    void theSpawnPacketsSpeedIsInBlocksPerTick() {
        double limit = 160 / 8000.0;
        double above = 161 / 8000.0;

        assertEquals(limit * limit, EntityKinds.cartSpeedSquared(spawnOf(10, 5, 160, 0, 0)),
                "0.02 block a tick is 160 wire units");
        assertEquals(above * above, EntityKinds.cartSpeedSquared(spawnOf(10, 5, 161, 0, 0)), "x");
        assertEquals(above * above, EntityKinds.cartSpeedSquared(spawnOf(10, 5, 0, 161, 0)), "y");
        assertEquals(above * above, EntityKinds.cartSpeedSquared(spawnOf(10, 5, 0, 0, 161)), "z");
    }

    @Test
    void theClientCartsSpeedIsItsLastVelocity() {
        EntityMinecartHopper cart = new EntityMinecartHopper(HeadlessLevel.get());

        setVelocity(cart, 0.3, 0.0, 0.4);
        assertEquals(0.25, EntityKinds.cartSpeedSquared(cart), 1.0E-12, "x and z");
        setVelocity(cart, 0.0, 0.3, 0.4);
        assertEquals(0.25, EntityKinds.cartSpeedSquared(cart), 1.0E-12, "y and z");
    }

    @Test
    void arrowsAreArrows() {
        assertEquals(RemovalRules.Kind.ARROW, kindOf(60));
        assertEquals(RemovalRules.Kind.ARROW, kindOf(91));
    }

    @Test
    void anOrbIsAnOrb() {
        assertEquals(RemovalRules.Kind.XP_ORB, EntityKinds.of(experienceOrb()),
                "an experience orb arrives in a spawn packet of its own");
    }

    @Test
    void boatsAndPaintingsAreOther() {
        assertEquals(RemovalRules.Kind.OTHER, kindOf(1));
        assertEquals(RemovalRules.Kind.OTHER, EntityKinds.of(painting()),
                "a painting arrives in a spawn packet of its own");
    }

    private static RemovalRules.Kind kindOf(int objectType) {
        return EntityKinds.of(spawnOf(objectType, 0, 0, 0, 0));
    }

    private static SPacketSpawnObject spawnOf(int objectType, int data, int xa, int ya, int za) {
        PacketBuffer buffer = new PacketBuffer(Unpooled.buffer());
        buffer.writeVarInt(1);
        buffer.writeUniqueId(new UUID(0, 1));
        buffer.writeByte(objectType);
        buffer.writeDouble(0.0);
        buffer.writeDouble(64.0);
        buffer.writeDouble(0.0);
        buffer.writeByte(0);
        buffer.writeByte(0);
        buffer.writeInt(data);
        buffer.writeShort(xa);
        buffer.writeShort(ya);
        buffer.writeShort(za);
        return decoded(new SPacketSpawnObject(), buffer);
    }

    private static void setVelocity(EntityMinecartHopper cart, double x, double y, double z) {
        cart.motionX = x;
        cart.motionY = y;
        cart.motionZ = z;
    }

    private static SPacketSpawnMob mob(Class<? extends Entity> type) {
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
        return decoded(new SPacketSpawnMob(), buffer);
    }

    private static SPacketSpawnPainting painting() {
        PacketBuffer buffer = new PacketBuffer(Unpooled.buffer());
        buffer.writeVarInt(1);
        buffer.writeUniqueId(new UUID(0, 1));
        buffer.writeString("Kebab");
        buffer.writeBlockPos(new BlockPos(0, 64, 0));
        buffer.writeByte(2);
        return decoded(new SPacketSpawnPainting(), buffer);
    }

    private static SPacketSpawnExperienceOrb experienceOrb() {
        PacketBuffer buffer = new PacketBuffer(Unpooled.buffer());
        buffer.writeVarInt(1);
        buffer.writeDouble(0.0);
        buffer.writeDouble(64.0);
        buffer.writeDouble(0.0);
        buffer.writeShort(7);
        return decoded(new SPacketSpawnExperienceOrb(), buffer);
    }

    private static int mobType(Class<? extends Entity> type) {
        for (Map.Entry<Integer, Class<? extends Entity>> entry : EntityList.ID_TO_CLASS.entrySet()) {
            if (entry.getValue() == type) {
                return entry.getKey();
            }
        }
        throw new AssertionError(type + " has no entity id");
    }

    private static <T extends Packet<?>> T decoded(T packet, PacketBuffer buffer) {
        try {
            packet.readPacketData(buffer);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return packet;
    }
}
