// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.nio.file.Path;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import world.thearchive.wdl.adapter.impl.VersionAdapterImpl;
import world.thearchive.wdl.compat.bobby.BobbyChunkFilter;
import world.thearchive.wdl.core.CoveredChunkIndex;
import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.PlayerEntityIds;
import world.thearchive.wdl.core.SavedChunkIndex;
import world.thearchive.wdl.core.SendRangeEstimator;
import world.thearchive.wdl.core.WdlConfig;
import world.thearchive.wdl.testsupport.HeadlessLevel;
import world.thearchive.wdl.testsupport.HeadlessPlatformBridge;
import world.thearchive.wdl.testsupport.TestRegistries;

class LiveCaptureSessionPlayerIdsTest {
    private static final UUID SERVER = UUID.fromString("5a0c3e7d-91b2-3f46-8d15-c2e7a9b04f61");
    private static final UUID SINGLEPLAYER = UUID.fromString("c41f9a62-07d3-4e58-b9a1-6e2d8f305c17");

    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.frozen();
    }

    private static LiveCaptureSession session(Path configDirectory, @Nullable PlayerIds playerIds) {
        Properties properties = new Properties();
        properties.setProperty("captureEntities", "false");
        properties.setProperty("captureContainers", "false");
        WdlConfig config = WdlConfig.parse(properties);
        assertFalse(config.captureEntities(), "the fixture must not publish an entity capture");
        assertFalse(config.captureContainers(), "the fixture must not publish an interaction capture");
        return new LiveCaptureSession(new VersionAdapterImpl(), new HeadlessPlatformBridge(configDirectory), config,
                null, Level.OVERWORLD, Level.OVERWORLD, TestRegistries.frozen(),
                new DownloadTarget("headless", null, DownloadMode.NEW), new SavedChunkIndex(),
                new CoveredChunkIndex(), new SendRangeEstimator(), false, false, BobbyChunkFilter.INACTIVE, true,
                () -> true,
                poll -> poll.player(0, 64, 0), () -> {}, playerIds, new PlayerEntityIds());
    }

    private static Optional<UUID> savedOwner(LiveCaptureSession session) {
        Wolf wolf = new Wolf(EntityType.WOLF, HeadlessLevel.get());
        wolf.setTame(true, false);
        wolf.setOwnerReference(new EntityReference<>(SERVER));
        CompoundTag saved = session.encodeSingleEntity(wolf, new ChunkPos(0, 0),
                LiveCaptureSession.EntitySource.RECONSTRUCTED);
        assertNotNull(saved);
        return saved.read("Owner", UUIDUtil.CODEC);
    }

    @Test
    void aSessionWithIdsSavesThePetUnderTheSingleplayerId(@TempDir Path temporary) {
        LiveCaptureSession session = session(temporary, new PlayerIds(SERVER, SINGLEPLAYER));

        assertEquals(Optional.of(SINGLEPLAYER), savedOwner(session));
    }

    @Test
    void aSessionWithoutIdsSavesThePetAsCaptured(@TempDir Path temporary) {
        LiveCaptureSession session = session(temporary, null);

        assertEquals(Optional.of(SERVER), savedOwner(session));
    }
}
