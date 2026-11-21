// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundAddExperienceOrbPacket;
import net.minecraft.network.protocol.game.ClientboundAddMobPacket;
import net.minecraft.network.protocol.game.ClientboundAddPaintingPacket;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.vehicle.MinecartHopper;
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
        assertEquals(RemovalRules.Kind.LIVING, EntityKinds.of(mob(EntityType.ZOMBIE)));
        assertEquals(RemovalRules.Kind.LIVING, EntityKinds.of(mob(EntityType.VILLAGER)));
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
        MinecartHopper cart = new MinecartHopper(HeadlessLevel.get());

        setVelocity(cart, 0.3, 0.0, 0.4);
        assertEquals(0.25, EntityKinds.cartSpeedSquared(cart), 1.0E-12, "x and z");
        setVelocity(cart, 0.0, 0.3, 0.4);
        assertEquals(0.25, EntityKinds.cartSpeedSquared(cart), 1.0E-12, "y and z");
    }

    @Test
    void arrowsAreArrows() {
        assertEquals(RemovalRules.Kind.ARROW, kindOf(60));
        assertEquals(RemovalRules.Kind.ARROW, kindOf(91));
        assertEquals(RemovalRules.Kind.ARROW, kindOf(94), "a trident is an arrow the player picks up like the others");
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

    private static ClientboundAddEntityPacket spawnOf(int objectType, int data, int xa, int ya, int za) {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        buffer.writeVarInt(1);
        buffer.writeUUID(new UUID(0, 1));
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
        return decoded(new ClientboundAddEntityPacket(), buffer);
    }

    private static void setVelocity(MinecartHopper cart, double x, double y, double z) {
        cart.field_3255 = x;
        cart.field_3256 = y;
        cart.field_3257 = z;
    }

    private static ClientboundAddMobPacket mob(EntityType<?> type) {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        buffer.writeVarInt(1);
        buffer.writeUUID(new UUID(0, 1));
        buffer.writeVarInt(Registry.ENTITY_TYPE.getId(type));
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
        return decoded(new ClientboundAddMobPacket(), buffer);
    }

    private static ClientboundAddPaintingPacket painting() {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        buffer.writeVarInt(1);
        buffer.writeUUID(new UUID(0, 1));
        buffer.writeVarInt(0);
        buffer.writeBlockPos(new BlockPos(0, 64, 0));
        buffer.writeByte(2);
        return decoded(new ClientboundAddPaintingPacket(), buffer);
    }

    private static ClientboundAddExperienceOrbPacket experienceOrb() {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        buffer.writeVarInt(1);
        buffer.writeDouble(0.0);
        buffer.writeDouble(64.0);
        buffer.writeDouble(0.0);
        buffer.writeShort(7);
        return decoded(new ClientboundAddExperienceOrbPacket(), buffer);
    }

    private static <T extends Packet<?>> T decoded(T packet, FriendlyByteBuf buffer) {
        try {
            packet.read(buffer);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return packet;
    }
}
