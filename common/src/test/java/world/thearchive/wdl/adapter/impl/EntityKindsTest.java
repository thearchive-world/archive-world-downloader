// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.buffer.Unpooled;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundAddExperienceOrbPacket;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.core.RemovalRules;
import world.thearchive.wdl.testsupport.TestRegistries;

class EntityKindsTest {
    @BeforeAll
    static void bootstrapVanillaStatics() {
        TestRegistries.frozen();
    }

    @Test
    void zombiesVillagersAndArmorStandsAreLiving() {
        assertEquals(RemovalRules.Kind.LIVING, kindOf(EntityType.ZOMBIE));
        assertEquals(RemovalRules.Kind.LIVING, kindOf(EntityType.VILLAGER));
        assertEquals(RemovalRules.Kind.LIVING, kindOf(EntityType.ARMOR_STAND),
                "an armor stand has health, so it is living though it is no mob");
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
    void boatsAreOther() {
        assertEquals(RemovalRules.Kind.OTHER, kindOf(EntityType.OAK_BOAT));
    }

    private static RemovalRules.Kind kindOf(EntityType<?> type) {
        return EntityKinds.of(spawnOf(type));
    }

    private static ClientboundAddEntityPacket spawnOf(EntityType<?> type) {
        return new ClientboundAddEntityPacket(1, new UUID(0, 1), 0.0, 64.0, 0.0, 0f, 0f, type, 0, Vec3.ZERO, 0.0);
    }

    private static ClientboundAddExperienceOrbPacket experienceOrb() {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        buffer.writeVarInt(1);
        buffer.writeDouble(0.0);
        buffer.writeDouble(64.0);
        buffer.writeDouble(0.0);
        buffer.writeShort(7);
        return ClientboundAddExperienceOrbPacket.STREAM_CODEC.decode(buffer);
    }
}
