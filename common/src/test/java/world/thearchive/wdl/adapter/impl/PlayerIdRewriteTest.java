// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static world.thearchive.wdl.testsupport.EntityFixtures.entity;
import static world.thearchive.wdl.testsupport.EntityFixtures.entityCarrying;
import static world.thearchive.wdl.testsupport.EntityFixtures.entityTag;

import com.google.common.collect.ImmutableList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.PlayerIds;

class PlayerIdRewriteTest {
    private static final UUID SERVER = UUID.fromString("5a0c3e7d-91b2-3f46-8d15-c2e7a9b04f61");
    private static final UUID SINGLEPLAYER = UUID.fromString("c41f9a62-07d3-4e58-b9a1-6e2d8f305c17");
    private static final UUID OTHER = UUID.fromString("9e27b5c0-4d18-4a63-a7f2-1b8c6d03e95a");
    private static final UUID PET = UUID.fromString("3b6e1f08-c2a9-4d75-8e40-f19a7c25d6b3");

    private static final PlayerIds IDS = new PlayerIds(SERVER, SINGLEPLAYER);

    private static CompoundTag petOwnedBy(String owner) {
        CompoundTag pet = entity("minecraft:wolf", PET);
        pet.putString("OwnerUUID", owner);
        return pet;
    }

    private static CompoundTag foxTrusting(UUID... trusted) {
        CompoundTag fox = entityTag("minecraft:fox");
        ListTag list = new ListTag();
        for (UUID id : trusted) {
            list.add(NbtUtils.createUUIDTag(id));
        }
        fox.put("TrustedUUIDs", list);
        return fox;
    }

    private static List<UUID> trusted(CompoundTag fox) {
        return fox.getList("TrustedUUIDs", 10).stream().map(entry -> NbtUtils.loadUUIDTag((CompoundTag) entry))
                .collect(Collectors.toList());
    }

    @Test
    void aPetOwnedByTheServerIdGetsTheSingleplayerId() {
        CompoundTag pet = petOwnedBy(SERVER.toString());

        PlayerIdRewrite.apply(pet, IDS);

        assertEquals(SINGLEPLAYER.toString(), pet.getString("OwnerUUID"));
        assertEquals(PET, pet.getUUID("UUID"));
    }

    @Test
    void anotherPlayersOwnerIsKept() {
        CompoundTag pet = petOwnedBy(OTHER.toString());

        PlayerIdRewrite.apply(pet, IDS);

        assertEquals(OTHER.toString(), pet.getString("OwnerUUID"));
    }

    @Test
    void equalIdsChangeNothing() {
        CompoundTag pet = petOwnedBy(SERVER.toString());
        CompoundTag before = pet.copy();

        PlayerIdRewrite.apply(pet, new PlayerIds(SERVER, UUID.fromString(SERVER.toString())));

        assertEquals(before, pet);
    }

    @Test
    void anUntamedEmptyOwnerIsLeftAlone() {
        CompoundTag pet = petOwnedBy("");
        CompoundTag before = pet.copy();

        PlayerIdRewrite.apply(pet, IDS);

        assertEquals(before, pet);
    }

    @Test
    void anOwnerOfAnotherTypeIsLeftAlone() {
        CompoundTag pet = entity("minecraft:wolf", PET);
        pet.put("OwnerUUID", NbtUtils.createUUIDTag(SERVER));
        CompoundTag before = pet.copy();

        PlayerIdRewrite.apply(pet, IDS);

        assertEquals(before, pet);
    }

    @Test
    void aPetTwoLevelsDownIsRewritten() {
        CompoundTag pet = petOwnedBy(SERVER.toString());
        CompoundTag boat = entityCarrying(entityTag("minecraft:boat"),
                entityCarrying(entityTag("minecraft:minecart"), pet));

        PlayerIdRewrite.apply(boat, IDS);

        CompoundTag saved = boat.getList("Passengers", 10).getCompound(0)
                .getList("Passengers", 10).getCompound(0);
        assertEquals(SINGLEPLAYER.toString(), saved.getString("OwnerUUID"));
    }

    @Test
    void onlyTheServerIdInTheTrustListIsRewritten() {
        CompoundTag fox = foxTrusting(SERVER, OTHER);

        PlayerIdRewrite.apply(fox, IDS);

        assertEquals(ImmutableList.of(SINGLEPLAYER, OTHER), trusted(fox));
    }

    @Test
    void aServerIdSecondInTheTrustListIsRewritten() {
        CompoundTag fox = foxTrusting(OTHER, SERVER);

        PlayerIdRewrite.apply(fox, IDS);

        assertEquals(ImmutableList.of(OTHER, SINGLEPLAYER), trusted(fox));
    }

    @Test
    void aServerIdUnderAnotherKeyIsLeftAlone() {
        CompoundTag pet = entity("minecraft:wolf", PET);
        pet.putString("Owner", SERVER.toString());
        CompoundTag item = entityTag("minecraft:item");
        item.put("Owner", NbtUtils.createUUIDTag(SERVER));
        CompoundTag petBefore = pet.copy();
        CompoundTag itemBefore = item.copy();

        PlayerIdRewrite.apply(pet, IDS);
        PlayerIdRewrite.apply(item, IDS);

        assertEquals(petBefore, pet);
        assertEquals(itemBefore, item);
    }
}
