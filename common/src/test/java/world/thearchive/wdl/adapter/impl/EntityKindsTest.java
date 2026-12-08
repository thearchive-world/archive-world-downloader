// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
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
        assertEquals(RemovalRules.Kind.LIVING, kindOf(EntityTypes.ZOMBIE));
        assertEquals(RemovalRules.Kind.LIVING, kindOf(EntityTypes.VILLAGER));
        assertEquals(RemovalRules.Kind.LIVING, kindOf(EntityTypes.ARMOR_STAND),
                "an armor stand has health, so it is living though it is no mob");
    }

    @Test
    void snowballsAndEggsAreThrown() {
        assertEquals(RemovalRules.Kind.THROWN, kindOf(EntityTypes.SNOWBALL));
        assertEquals(RemovalRules.Kind.THROWN, kindOf(EntityTypes.EGG));
    }

    @Test
    void iceBallsAreThrown() {
        assertEquals(RemovalRules.Kind.THROWN, kindOf(EntityTypes.ICE_BALL));
    }

    @Test
    void fireworkRocketsAreFireworks() {
        assertEquals(RemovalRules.Kind.FIREWORK, kindOf(EntityTypes.FIREWORK_ROCKET));
    }

    @Test
    void anItemIsAnItem() {
        assertEquals(RemovalRules.Kind.ITEM, kindOf(EntityTypes.ITEM));
    }

    @Test
    void anItemIsAnItemOnEveryThread() {
        assertTrue(EntityKinds.isItem(spawnOf(EntityTypes.ITEM)));
        assertFalse(EntityKinds.isItem(spawnOf(EntityTypes.ITEM_FRAME)), "a frame carries a stack but is no item");
        assertFalse(EntityKinds.isItem(spawnOf(EntityTypes.FIREWORK_ROCKET)),
                "a rocket carries a stack but is no item");
    }

    @Test
    void aHopperMinecartIsCart() {
        assertTrue(EntityKinds.isHopperMinecart(spawnOf(EntityTypes.HOPPER_MINECART)));
        assertFalse(EntityKinds.isHopperMinecart(spawnOf(EntityTypes.CHEST_MINECART)),
                "a chest minecart holds items but takes none in");
    }

    @Test
    void arrowsAreArrows() {
        assertEquals(RemovalRules.Kind.ARROW, kindOf(EntityTypes.ARROW));
        assertEquals(RemovalRules.Kind.ARROW, kindOf(EntityTypes.SPECTRAL_ARROW));
        assertEquals(RemovalRules.Kind.ARROW, kindOf(EntityTypes.TRIDENT),
                "a trident is an arrow the player picks up like the others");
    }

    @Test
    void anOrbIsAnOrb() {
        assertEquals(RemovalRules.Kind.XP_ORB, kindOf(EntityTypes.EXPERIENCE_ORB));
    }

    @Test
    void boatsAreOther() {
        assertEquals(RemovalRules.Kind.OTHER, kindOf(EntityTypes.OAK_BOAT));
    }

    private static RemovalRules.Kind kindOf(EntityType<?> type) {
        return EntityKinds.of(spawnOf(type));
    }

    private static ClientboundAddEntityPacket spawnOf(EntityType<?> type) {
        return new ClientboundAddEntityPacket(1, new UUID(0, 1), 0.0, 64.0, 0.0, 0f, 0f, type, 0, Vec3.ZERO, 0.0);
    }
}
