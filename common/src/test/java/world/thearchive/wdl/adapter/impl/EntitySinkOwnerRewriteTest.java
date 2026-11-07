// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.collect.ImmutableList;
import java.util.UUID;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityBoat;
import net.minecraft.entity.passive.EntityWolf;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.ChunkPos;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.EntitySink;
import world.thearchive.wdl.adapter.PlayerIds;
import world.thearchive.wdl.testsupport.HeadlessLevel;
import world.thearchive.wdl.testsupport.TestRegistries;

class EntitySinkOwnerRewriteTest {
    private static final UUID SERVER = UUID.fromString("5a0c3e7d-91b2-3f46-8d15-c2e7a9b04f61");
    private static final UUID SINGLEPLAYER = UUID.fromString("c41f9a62-07d3-4e58-b9a1-6e2d8f305c17");

    private static final PlayerIds IDS = new PlayerIds(SERVER, SINGLEPLAYER);

    private final EntitySink sink = new EntitySinkImpl();

    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.bootstrap();
    }

    private static EntityWolf petOwnedByTheServerId() {
        EntityWolf wolf = new EntityWolf(HeadlessLevel.get());
        wolf.setTamed(true);
        wolf.setOwnerId(SERVER);
        return wolf;
    }

    private static EntityBoat boatCarrying(EntityWolf pet) {
        EntityBoat boat = new EntityBoat(HeadlessLevel.get());
        assertTrue(pet.startRiding(boat, true), "precondition: the pet rides the boat");
        return boat;
    }

    private static NBTTagCompound onlyEntity(@Nullable NBTTagCompound envelope) {
        assertNotNull(envelope);
        return envelope.getTagList("Entities", 10).getCompoundTagAt(0);
    }

    private static NBTTagCompound firstPassenger(@Nullable NBTTagCompound vehicle) {
        assertNotNull(vehicle);
        return vehicle.getTagList("Passengers", 10).getCompoundTagAt(0);
    }

    @Test
    void aChunkPetOwnedByTheServerIdSavesWithTheSingleplayerId() {
        NBTTagCompound saved = onlyEntity(sink.encodeChunk(ImmutableList.<Entity>of(petOwnedByTheServerId()),
                new ChunkPos(0, 0), false, IDS));

        assertEquals(SINGLEPLAYER.toString(), saved.getString("OwnerUUID"));
    }

    @Test
    void aPetRidingTheRootVehicleSavesWithTheSingleplayerId() {
        EntityBoat boat = boatCarrying(petOwnedByTheServerId());

        NBTTagCompound saved = firstPassenger(sink.captureRootVehicle(boat, false, IDS));

        assertEquals(SINGLEPLAYER.toString(), saved.getString("OwnerUUID"));
    }

    @Test
    void noIdsSaveTheOwnerAsCaptured() {
        NBTTagCompound chunkPet = onlyEntity(sink.encodeChunk(ImmutableList.<Entity>of(petOwnedByTheServerId()),
                new ChunkPos(0, 0), false, null));
        NBTTagCompound riddenPet = firstPassenger(
                sink.captureRootVehicle(boatCarrying(petOwnedByTheServerId()), false, null));

        assertEquals(SERVER.toString(), chunkPet.getString("OwnerUUID"));
        assertEquals(SERVER.toString(), riddenPet.getString("OwnerUUID"));
    }
}
