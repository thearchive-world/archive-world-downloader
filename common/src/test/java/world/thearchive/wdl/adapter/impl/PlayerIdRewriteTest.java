// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static world.thearchive.wdl.testsupport.EntityFixtures.entity;
import static world.thearchive.wdl.testsupport.EntityFixtures.entityCarrying;
import static world.thearchive.wdl.testsupport.EntityFixtures.entityTag;

import java.util.UUID;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTUtil;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.PlayerIds;

class PlayerIdRewriteTest {
    private static final UUID SERVER = UUID.fromString("5a0c3e7d-91b2-3f46-8d15-c2e7a9b04f61");
    private static final UUID SINGLEPLAYER = UUID.fromString("c41f9a62-07d3-4e58-b9a1-6e2d8f305c17");
    private static final UUID OTHER = UUID.fromString("9e27b5c0-4d18-4a63-a7f2-1b8c6d03e95a");
    private static final UUID PET = UUID.fromString("3b6e1f08-c2a9-4d75-8e40-f19a7c25d6b3");

    private static final PlayerIds IDS = new PlayerIds(SERVER, SINGLEPLAYER);

    private static NBTTagCompound petOwnedBy(String owner) {
        NBTTagCompound pet = entity("minecraft:wolf", PET);
        pet.setString("OwnerUUID", owner);
        return pet;
    }

    @Test
    void aPetOwnedByTheServerIdGetsTheSingleplayerId() {
        NBTTagCompound pet = petOwnedBy(SERVER.toString());

        PlayerIdRewrite.apply(pet, IDS);

        assertEquals(SINGLEPLAYER.toString(), pet.getString("OwnerUUID"));
        assertEquals(PET, pet.getUniqueId("UUID"));
    }

    @Test
    void anotherPlayersOwnerIsKept() {
        NBTTagCompound pet = petOwnedBy(OTHER.toString());

        PlayerIdRewrite.apply(pet, IDS);

        assertEquals(OTHER.toString(), pet.getString("OwnerUUID"));
    }

    @Test
    void equalIdsChangeNothing() {
        NBTTagCompound pet = petOwnedBy(SERVER.toString());
        NBTTagCompound before = pet.copy();

        PlayerIdRewrite.apply(pet, new PlayerIds(SERVER, UUID.fromString(SERVER.toString())));

        assertEquals(before, pet);
    }

    @Test
    void anUntamedEmptyOwnerIsLeftAlone() {
        NBTTagCompound pet = petOwnedBy("");
        NBTTagCompound before = pet.copy();

        PlayerIdRewrite.apply(pet, IDS);

        assertEquals(before, pet);
    }

    @Test
    void anOwnerOfAnotherTypeIsLeftAlone() {
        NBTTagCompound pet = entity("minecraft:wolf", PET);
        pet.setTag("OwnerUUID", NBTUtil.createUUIDTag(SERVER));
        NBTTagCompound before = pet.copy();

        PlayerIdRewrite.apply(pet, IDS);

        assertEquals(before, pet);
    }

    @Test
    void aPetTwoLevelsDownIsRewritten() {
        NBTTagCompound pet = petOwnedBy(SERVER.toString());
        NBTTagCompound boat = entityCarrying(entityTag("minecraft:boat"),
                entityCarrying(entityTag("minecraft:minecart"), pet));

        PlayerIdRewrite.apply(boat, IDS);

        NBTTagCompound saved = boat.getTagList("Passengers", 10).getCompoundTagAt(0)
                .getTagList("Passengers", 10).getCompoundTagAt(0);
        assertEquals(SINGLEPLAYER.toString(), saved.getString("OwnerUUID"));
    }

    @Test
    void aServerIdUnderAnotherKeyIsLeftAlone() {
        NBTTagCompound pet = entity("minecraft:wolf", PET);
        pet.setString("Owner", SERVER.toString());
        NBTTagCompound item = entityTag("minecraft:item");
        item.setString("Owner", SERVER.toString());
        NBTTagCompound petBefore = pet.copy();
        NBTTagCompound itemBefore = item.copy();

        PlayerIdRewrite.apply(pet, IDS);
        PlayerIdRewrite.apply(item, IDS);

        assertEquals(petBefore, pet);
        assertEquals(itemBefore, item);
    }
}
