// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static world.thearchive.wdl.testsupport.EntityFixtures.entity;
import static world.thearchive.wdl.testsupport.EntityFixtures.entityCarrying;
import static world.thearchive.wdl.testsupport.EntityFixtures.entityTag;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.PlayerIds;

class PlayerIdRewriteTest {
    private static final UUID SERVER = UUID.fromString("5a0c3e7d-91b2-3f46-8d15-c2e7a9b04f61");
    private static final UUID SINGLEPLAYER = UUID.fromString("c41f9a62-07d3-4e58-b9a1-6e2d8f305c17");
    private static final UUID OTHER = UUID.fromString("9e27b5c0-4d18-4a63-a7f2-1b8c6d03e95a");
    private static final UUID PET = UUID.fromString("3b6e1f08-c2a9-4d75-8e40-f19a7c25d6b3");

    private static final PlayerIds IDS = new PlayerIds(SERVER, SINGLEPLAYER);

    private static CompoundTag petOwnedBy(UUID owner) {
        CompoundTag pet = entity("minecraft:wolf", PET);
        pet.store("Owner", UUIDUtil.CODEC, owner);
        return pet;
    }

    private static CompoundTag foxTrusting(UUID... trusted) {
        CompoundTag fox = entityTag("minecraft:fox");
        fox.store("Trusted", UUIDUtil.CODEC.listOf(), List.of(trusted));
        return fox;
    }

    @Test
    void aPetOwnedByTheServerIdGetsTheSingleplayerId() {
        CompoundTag pet = petOwnedBy(SERVER);

        PlayerIdRewrite.apply(pet, IDS);

        assertEquals(Optional.of(SINGLEPLAYER), pet.read("Owner", UUIDUtil.CODEC));
        assertEquals(Optional.of(PET), pet.read("UUID", UUIDUtil.CODEC));
    }

    @Test
    void anotherPlayersOwnerIsKept() {
        CompoundTag pet = petOwnedBy(OTHER);

        PlayerIdRewrite.apply(pet, IDS);

        assertEquals(Optional.of(OTHER), pet.read("Owner", UUIDUtil.CODEC));
    }

    @Test
    void equalIdsChangeNothing() {
        CompoundTag pet = petOwnedBy(SERVER);
        CompoundTag before = pet.copy();

        PlayerIdRewrite.apply(pet, new PlayerIds(SERVER, UUID.fromString(SERVER.toString())));

        assertEquals(before, pet);
    }

    @Test
    void aThreeIntOwnerIsLeftAlone() {
        CompoundTag pet = entity("minecraft:wolf", PET);
        int[] owner = UUIDUtil.uuidToIntArray(SERVER);
        pet.putIntArray("Owner", new int[] { owner[0], owner[1], owner[2] });
        CompoundTag before = pet.copy();

        PlayerIdRewrite.apply(pet, IDS);

        assertEquals(before, pet);
    }

    @Test
    void anOwnerOfAnotherTypeIsLeftAlone() {
        CompoundTag pet = entity("minecraft:wolf", PET);
        pet.putString("Owner", SERVER.toString());
        CompoundTag before = pet.copy();

        PlayerIdRewrite.apply(pet, IDS);

        assertEquals(before, pet);
    }

    @Test
    void aPetTwoLevelsDownIsRewritten() {
        CompoundTag pet = petOwnedBy(SERVER);
        CompoundTag boat = entityCarrying(entityTag("minecraft:oak_boat"),
                entityCarrying(entityTag("minecraft:minecart"), pet));

        PlayerIdRewrite.apply(boat, IDS);

        CompoundTag saved = boat.getListOrEmpty("Passengers").getCompoundOrEmpty(0)
                .getListOrEmpty("Passengers").getCompoundOrEmpty(0);
        assertEquals(Optional.of(SINGLEPLAYER), saved.read("Owner", UUIDUtil.CODEC));
    }

    @Test
    void onlyTheServerIdInTheTrustListIsRewritten() {
        CompoundTag fox = foxTrusting(SERVER, OTHER);

        PlayerIdRewrite.apply(fox, IDS);

        assertEquals(Optional.of(List.of(SINGLEPLAYER, OTHER)), fox.read("Trusted", UUIDUtil.CODEC.listOf()));
    }

    @Test
    void aServerIdSecondInTheTrustListIsRewritten() {
        CompoundTag fox = foxTrusting(OTHER, SERVER);

        PlayerIdRewrite.apply(fox, IDS);

        assertEquals(Optional.of(List.of(OTHER, SINGLEPLAYER)), fox.read("Trusted", UUIDUtil.CODEC.listOf()));
    }

    @Test
    void aServerIdUnderAnotherKeyIsLeftAlone() {
        CompoundTag pet = entity("minecraft:wolf", PET);
        pet.store("LoveCause", UUIDUtil.CODEC, SERVER);
        CompoundTag before = pet.copy();

        PlayerIdRewrite.apply(pet, IDS);

        assertEquals(before, pet);
    }
}
