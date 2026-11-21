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
import net.minecraft.world.phys.Vec3;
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
        assertEquals(RemovalRules.Kind.LIVING, EntityKinds.of(mob(EntityType.ARMOR_STAND)),
                "an armor stand has health and arrives in the mob packet, so it is living though it is no mob");
    }

    @Test
    void snowballsAndEggsAreThrown() {
        assertEquals(RemovalRules.Kind.THROWN, kindOf(EntityType.SNOWBALL));
        assertEquals(RemovalRules.Kind.THROWN, kindOf(EntityType.EGG));
    }

    @Test
    void fireworkRocketsAreFireworks() {
        assertEquals(RemovalRules.Kind.FIREWORK, kindOf(EntityType.FIREWORK_ROCKET));
    }

    @Test
    void anItemIsAnItem() {
        assertEquals(RemovalRules.Kind.ITEM, kindOf(EntityType.ITEM));
    }

    @Test
    void anItemIsAnItemOnEveryThread() {
        assertTrue(EntityKinds.isItem(spawnOf(EntityType.ITEM)));
        assertFalse(EntityKinds.isItem(spawnOf(EntityType.ITEM_FRAME)), "a frame carries a stack but is no item");
        assertFalse(EntityKinds.isItem(spawnOf(EntityType.FIREWORK_ROCKET)),
                "a rocket carries a stack but is no item");
        assertFalse(EntityKinds.isItem(experienceOrb()), "an orb's spawn packet is no item's");
    }

    @Test
    void aHopperMinecartIsCart() {
        assertTrue(EntityKinds.isHopperMinecart(spawnOf(EntityType.HOPPER_MINECART)));
        assertFalse(EntityKinds.isHopperMinecart(spawnOf(EntityType.CHEST_MINECART)),
                "a chest minecart holds items but takes none in");
        assertFalse(EntityKinds.isHopperMinecart(experienceOrb()), "an orb's spawn packet is no cart's");
    }

    @Test
    void theSpawnPacketsSpeedIsInBlocksPerTick() {
        double limit = 160 / 8000.0;
        double above = 161 / 8000.0;

        assertEquals(limit * limit, EntityKinds.cartSpeedSquared(cartSpawnMoving(new Vec3(0.02, 0.0, 0.0))),
                "0.02 block a tick is 160 wire units");
        assertEquals(above * above, EntityKinds.cartSpeedSquared(cartSpawnMoving(new Vec3(above, 0.0, 0.0))), "x");
        assertEquals(above * above, EntityKinds.cartSpeedSquared(cartSpawnMoving(new Vec3(0.0, above, 0.0))), "y");
        assertEquals(above * above, EntityKinds.cartSpeedSquared(cartSpawnMoving(new Vec3(0.0, 0.0, above))), "z");
    }

    @Test
    void theClientCartsSpeedIsItsLastVelocity() {
        MinecartHopper cart = new MinecartHopper(EntityType.HOPPER_MINECART, HeadlessLevel.get());

        cart.setDeltaMovement(0.3, 0.0, 0.4);
        assertEquals(0.25, EntityKinds.cartSpeedSquared(cart), 1.0E-12, "x and z");
        cart.setDeltaMovement(0.0, 0.3, 0.4);
        assertEquals(0.25, EntityKinds.cartSpeedSquared(cart), 1.0E-12, "y and z");
    }

    @Test
    void arrowsAreArrows() {
        assertEquals(RemovalRules.Kind.ARROW, kindOf(EntityType.ARROW));
        assertEquals(RemovalRules.Kind.ARROW, kindOf(EntityType.SPECTRAL_ARROW));
        assertEquals(RemovalRules.Kind.ARROW, kindOf(EntityType.TRIDENT),
                "a trident is an arrow the player picks up like the others");
    }

    @Test
    void anOrbIsAnOrb() {
        assertEquals(RemovalRules.Kind.XP_ORB, EntityKinds.of(experienceOrb()),
                "an experience orb arrives in a spawn packet of its own");
    }

    @Test
    void boatsAndPaintingsAreOther() {
        assertEquals(RemovalRules.Kind.OTHER, kindOf(EntityType.BOAT));
        assertEquals(RemovalRules.Kind.OTHER, EntityKinds.of(painting()),
                "a painting arrives in a spawn packet of its own");
    }

    private static RemovalRules.Kind kindOf(EntityType<?> type) {
        return EntityKinds.of(spawnOf(type));
    }

    private static ClientboundAddEntityPacket spawnOf(EntityType<?> type) {
        return new ClientboundAddEntityPacket(1, new UUID(0, 1), 0.0, 64.0, 0.0, 0f, 0f, type, 0, Vec3.ZERO);
    }

    private static ClientboundAddEntityPacket cartSpawnMoving(Vec3 velocity) {
        return new ClientboundAddEntityPacket(1, new UUID(0, 1), 0.0, 64.0, 0.0, 0f, 0f, EntityType.HOPPER_MINECART, 0,
                velocity);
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
