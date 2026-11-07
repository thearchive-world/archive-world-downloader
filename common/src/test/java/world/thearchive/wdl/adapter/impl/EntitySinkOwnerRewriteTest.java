// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.collect.ImmutableList;
import java.util.UUID;
import java.util.stream.Collectors;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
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
        TestRegistries.frozen();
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
        RegistryAccess registries = TestRegistries.frozen();

        CompoundTag saved = onlyEntity(sink.encodeChunk(ImmutableList.<Entity>of(petOwnedByTheServerId()),
                new ChunkPos(0, 0), registries, false, IDS));

        assertEquals(SINGLEPLAYER, saved.getUUID("Owner"));
    }

    @Test
    void aPetRidingTheRootVehicleSavesWithTheSingleplayerId() {
        RegistryAccess registries = TestRegistries.frozen();
        Boat boat = boatCarrying(petOwnedByTheServerId());

        CompoundTag saved = firstPassenger(sink.captureRootVehicle(boat, registries, false, IDS));

        assertEquals(SINGLEPLAYER, saved.getUUID("Owner"));
    }

    @Test
    void aTrustingFoxSavesWithTheSingleplayerId() {
        RegistryAccess registries = TestRegistries.frozen();
        Fox fox = new Fox(EntityType.FOX, HeadlessLevel.get());
        ListTag trusted = new ListTag();
        trusted.add(NbtUtils.createUUID(SERVER));
        CompoundTag trust = new CompoundTag();
        trust.put("Trusted", trusted);
        fox.load(trust);

        CompoundTag saved = onlyEntity(
                sink.encodeChunk(ImmutableList.<Entity>of(fox), new ChunkPos(0, 0), registries, false, IDS));

        assertEquals(ImmutableList.of(SINGLEPLAYER),
                saved.getList("Trusted", 11).stream().map(NbtUtils::loadUUID).collect(Collectors.toList()));
    }

    @Test
    void noIdsSaveTheOwnerAsCaptured() {
        RegistryAccess registries = TestRegistries.frozen();

        CompoundTag chunkPet = onlyEntity(sink.encodeChunk(ImmutableList.<Entity>of(petOwnedByTheServerId()),
                new ChunkPos(0, 0), registries, false, null));
        CompoundTag riddenPet = firstPassenger(
                sink.captureRootVehicle(boatCarrying(petOwnedByTheServerId()), registries, false, null));

        assertEquals(SERVER, chunkPet.getUUID("Owner"));
        assertEquals(SERVER, riddenPet.getUUID("Owner"));
    }
}
