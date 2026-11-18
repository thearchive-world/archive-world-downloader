// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.core.RemovalRules;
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
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        buffer.writeVarInt(1);
        buffer.writeUUID(new UUID(0, 1));
        buffer.writeByte(objectType);
        buffer.writeDouble(0.0);
        buffer.writeDouble(64.0);
        buffer.writeDouble(0.0);
        buffer.writeByte(0);
        buffer.writeByte(0);
        buffer.writeInt(0);
        buffer.writeShort(0);
        buffer.writeShort(0);
        buffer.writeShort(0);
        return EntityKinds.of(decoded(new ClientboundAddEntityPacket(), buffer));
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
