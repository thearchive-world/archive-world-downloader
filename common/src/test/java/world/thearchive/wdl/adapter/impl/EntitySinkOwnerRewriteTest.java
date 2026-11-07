// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Fox;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.storage.TagValueInput;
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
        wolf.setTame(true, false);
        wolf.setOwnerReference(new EntityReference<>(SERVER));
        return wolf;
    }

    private static Boat boatCarrying(Wolf pet) {
        Boat boat = new Boat(EntityType.OAK_BOAT, HeadlessLevel.get(), () -> Items.OAK_BOAT) {
            @Override
            public void gameEvent(Holder<GameEvent> event, @Nullable Entity entity) {
                // boarding fires a mount game event, which the headless level rejects
            }
        };
        assertTrue(pet.startRiding(boat, true), "precondition: the pet rides the boat");
        return boat;
    }

    private static CompoundTag onlyEntity(@Nullable CompoundTag envelope) {
        assertNotNull(envelope);
        return envelope.getListOrEmpty("Entities").getCompoundOrEmpty(0);
    }

    private static CompoundTag firstPassenger(@Nullable CompoundTag vehicle) {
        assertNotNull(vehicle);
        return vehicle.getListOrEmpty("Passengers").getCompoundOrEmpty(0);
    }

    @Test
    void aChunkPetOwnedByTheServerIdSavesWithTheSingleplayerId() {
        RegistryAccess.Frozen registries = TestRegistries.frozen();

        CompoundTag saved = onlyEntity(
                sink.encodeChunk(List.of(petOwnedByTheServerId()), new ChunkPos(0, 0), registries, false, IDS));

        assertEquals(Optional.of(SINGLEPLAYER), saved.read("Owner", UUIDUtil.CODEC));
    }

    @Test
    void aPetRidingTheRootVehicleSavesWithTheSingleplayerId() {
        RegistryAccess.Frozen registries = TestRegistries.frozen();
        Boat boat = boatCarrying(petOwnedByTheServerId());

        CompoundTag saved = firstPassenger(sink.captureRootVehicle(boat, registries, false, IDS));

        assertEquals(Optional.of(SINGLEPLAYER), saved.read("Owner", UUIDUtil.CODEC));
    }

    @Test
    void aTrustingFoxSavesWithTheSingleplayerId() {
        RegistryAccess.Frozen registries = TestRegistries.frozen();
        Fox fox = new Fox(EntityType.FOX, HeadlessLevel.get());
        CompoundTag trust = new CompoundTag();
        trust.store("Trusted", UUIDUtil.CODEC.listOf(), List.of(SERVER));
        fox.load(TagValueInput.create(ProblemReporter.DISCARDING, registries, trust));

        CompoundTag saved = onlyEntity(sink.encodeChunk(List.of(fox), new ChunkPos(0, 0), registries, false, IDS));

        assertEquals(Optional.of(List.of(SINGLEPLAYER)), saved.read("Trusted", UUIDUtil.CODEC.listOf()));
    }

    @Test
    void noIdsSaveTheOwnerAsCaptured() {
        RegistryAccess.Frozen registries = TestRegistries.frozen();

        CompoundTag chunkPet = onlyEntity(
                sink.encodeChunk(List.of(petOwnedByTheServerId()), new ChunkPos(0, 0), registries, false, null));
        CompoundTag riddenPet = firstPassenger(
                sink.captureRootVehicle(boatCarrying(petOwnedByTheServerId()), registries, false, null));

        assertEquals(Optional.of(SERVER), chunkPet.read("Owner", UUIDUtil.CODEC));
        assertEquals(Optional.of(SERVER), riddenPet.read("Owner", UUIDUtil.CODEC));
    }
}
