// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.collect.ImmutableList;
import java.lang.reflect.Field;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Fox;
import net.minecraft.world.entity.animal.Wolf;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.level.ChunkPos;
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

    private static Wolf petOwnedByTheServerId() {
        Wolf wolf = new Wolf(EntityType.WOLF, HeadlessLevel.get());
        wolf.setTame(true);
        wolf.setOwnerUUID(SERVER);
        return wolf;
    }

    private static Boat boatCarrying(Wolf pet) {
        Boat boat = new Boat(EntityType.BOAT, HeadlessLevel.get());
        assertTrue(pet.startRiding(boat, true), "precondition: the pet rides the boat");
        return boat;
    }

    private static EntityDataAccessor<Optional<UUID>> firstTrustedId() {
        try {
            Field field = Fox.class.getDeclaredField("DATA_TRUSTED_ID_0");
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            EntityDataAccessor<Optional<UUID>> trusted = (EntityDataAccessor<Optional<UUID>>) field.get(null);
            return trusted;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("could not reach the synced fox trust", e);
        }
    }

    private static CompoundTag onlyEntity(@Nullable CompoundTag envelope) {
        assertNotNull(envelope);
        return envelope.getList("Entities", 10).getCompound(0);
    }

    private static CompoundTag firstPassenger(@Nullable CompoundTag vehicle) {
        assertNotNull(vehicle);
        return vehicle.getList("Passengers", 10).getCompound(0);
    }

    @Test
    void aChunkPetOwnedByTheServerIdSavesWithTheSingleplayerId() {
        CompoundTag saved = onlyEntity(sink.encodeChunk(ImmutableList.<Entity>of(petOwnedByTheServerId()),
                new ChunkPos(0, 0), false, IDS));

        assertEquals(SINGLEPLAYER.toString(), saved.getString("OwnerUUID"));
    }

    @Test
    void aPetRidingTheRootVehicleSavesWithTheSingleplayerId() {
        Boat boat = boatCarrying(petOwnedByTheServerId());

        CompoundTag saved = firstPassenger(sink.captureRootVehicle(boat, false, IDS));

        assertEquals(SINGLEPLAYER.toString(), saved.getString("OwnerUUID"));
    }

    @Test
    void aTrustingFoxSavesWithTheSingleplayerId() {
        Fox fox = new Fox(EntityType.FOX, HeadlessLevel.get());
        fox.getEntityData().set(firstTrustedId(), Optional.of(SERVER));

        CompoundTag saved = onlyEntity(sink.encodeChunk(ImmutableList.<Entity>of(fox), new ChunkPos(0, 0), false, IDS));

        assertEquals(ImmutableList.of(SINGLEPLAYER), saved.getList("TrustedUUIDs", 10).stream()
                .map(entry -> NbtUtils.loadUUIDTag((CompoundTag) entry)).collect(Collectors.toList()));
    }

    @Test
    void noIdsSaveTheOwnerAsCaptured() {
        CompoundTag chunkPet = onlyEntity(sink.encodeChunk(ImmutableList.<Entity>of(petOwnedByTheServerId()),
                new ChunkPos(0, 0), false, null));
        CompoundTag riddenPet = firstPassenger(
                sink.captureRootVehicle(boatCarrying(petOwnedByTheServerId()), false, null));

        assertEquals(SERVER.toString(), chunkPet.getString("OwnerUUID"));
        assertEquals(SERVER.toString(), riddenPet.getString("OwnerUUID"));
    }
}
