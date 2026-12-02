// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import world.thearchive.wdl.adapter.impl.VersionAdapterImpl;
import world.thearchive.wdl.compat.bobby.BobbyChunkFilter;
import world.thearchive.wdl.core.CoveredChunkIndex;
import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.MapManifest;
import world.thearchive.wdl.core.PlayerEntityIds;
import world.thearchive.wdl.core.SaveProgress;
import world.thearchive.wdl.core.SavedChunkIndex;
import world.thearchive.wdl.core.SendRangeEstimator;
import world.thearchive.wdl.core.WdlConfig;
import world.thearchive.wdl.testsupport.HeadlessPlatformBridge;
import world.thearchive.wdl.testsupport.LogCapture;
import world.thearchive.wdl.testsupport.TestRegistries;

class LiveCaptureSessionFinishOrderTest {
    private static final String SESSION_LOGGER = LiveCaptureSession.class.getName();

    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.frozen();
    }

    private static LiveCaptureSession session(Path configDirectory) {
        Properties properties = new Properties();
        properties.setProperty("captureEntities", "false");
        properties.setProperty("captureContainers", "false");
        WdlConfig config = WdlConfig.parse(properties);
        assertFalse(config.captureEntities(), "the fixture must not publish an entity capture");
        assertFalse(config.captureContainers(), "the fixture must not publish an interaction capture");
        RegistryAccess.Frozen registries = TestRegistries.frozen();
        return new LiveCaptureSession(new VersionAdapterImpl(), new HeadlessPlatformBridge(configDirectory),
                config, null, Level.OVERWORLD, Level.OVERWORLD, registries,
                new DownloadTarget("headless", null, DownloadMode.NEW), new SavedChunkIndex(),
                new CoveredChunkIndex(), new SendRangeEstimator(), false, false, BobbyChunkFilter.INACTIVE, true,
                () -> true,
                poll -> poll.player(0, 64, 0), () -> {}, null, new PlayerEntityIds());
    }

    private static AsyncSaveWriter mapOnlyWriter() {
        return new AsyncSaveWriter(
                dimension -> {
                    throw new AssertionError("a map write must not open a region storage");
                },
                dimension -> {
                    throw new AssertionError("a map write must not open an entities storage");
                },
                () -> {},
                () -> {},
                (chunksFailed, entityChunksFailed) -> {},
                () -> null,
                () -> {},
                new SaveProgress());
    }

    private static AsyncSaveWriter counterReadingWriter(WorldPaths paths, AtomicInteger counterAtLevelData) {
        return new AsyncSaveWriter(
                dimension -> {
                    throw new AssertionError("a finish with nothing captured must not open a region storage");
                },
                dimension -> {
                    throw new AssertionError("a finish with nothing captured must not open an entities storage");
                },
                () -> {},
                () -> counterAtLevelData.set(MapDataWriter.readIdCounts(paths.dataDirectory())),
                (chunksFailed, entityChunksFailed) -> {},
                () -> null,
                () -> {},
                new SaveProgress());
    }

    private static MapArchive stubArchive() {
        return new MapArchive(MapManifest.empty(), id -> null, (archiveId, dataTag) -> {});
    }

    private static CompoundTag mapData() {
        CompoundTag data = new CompoundTag();
        data.putString("dimension", "minecraft:overworld");
        data.putByteArray("colors", new byte[16384]);
        return data;
    }

    private static int mapsFailed(LiveCaptureSession session) throws Exception {
        Field field = LiveCaptureSession.class.getDeclaredField("mapsFailed");
        field.setAccessible(true);
        return ((AtomicInteger) field.get(session)).get();
    }

    @Test
    void aMapImagedAfterTheFinishIsCountedNotDropped(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        WorldPaths paths = new VersionAdapterImpl().worldPaths(temporary.resolve("save"));
        AsyncSaveWriter writer = session.bindWorldOpen(paths, stubArchive(),
                LiveCaptureSessionFinishOrderTest::mapOnlyWriter);
        session.completeThroughWriter(Runnable::run, () -> {});

        try (LogCapture captured = LogCapture.attach(SESSION_LOGGER)) {
            session.streamMapData(7, mapData());
            AsyncSaveWriter.SaveResult result = writer.result().get(30, TimeUnit.SECONDS);

            assertFalse(result.failed(), "the drain reached no region storage, so no opener guard fired");
            assertEquals(1, mapsFailed(session),
                    "the finish already queued the save's last write, so a map imaged after it is counted lost "
                            + "rather than dropped quietly");
            assertEquals(1, captured.count(), "the lost map leaves one record of the loss");
            assertEquals("INFO", captured.level(0),
                    "a lost map is a per-item capture loss, and field reports read those at INFO");
            assertTrue(captured.rendered(0).contains("maps/7"), "the line names the map that never reached the save");
        }
    }

    @Test
    void theCounterIsOnDiskBeforeTheLevelDataWrite(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        WorldPaths paths = new VersionAdapterImpl().worldPaths(temporary.resolve("save"));
        MapArchive archive = stubArchive();
        int id = archive.archiveIdFor(42);
        AtomicInteger counterAtLevelData = new AtomicInteger(Integer.MIN_VALUE);
        AsyncSaveWriter writer = session.bindWorldOpen(paths, archive,
                () -> counterReadingWriter(paths, counterAtLevelData));

        session.completeThroughWriter(Runnable::run, () -> {});
        AsyncSaveWriter.SaveResult result = writer.result().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed(), "the drain reached no region storage, so no opener guard fired");
        assertEquals(id, counterAtLevelData.get(),
                "the counter covering every map number must be on disk before level.dat makes the folder a world");
    }

    @Test
    void aFinishThatThrowsStillWritesTheCounterBeforeTheLevelDataWrite(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        WorldPaths paths = new VersionAdapterImpl().worldPaths(temporary.resolve("save"));
        MapArchive archive = stubArchive();
        int id = archive.archiveIdFor(42);
        AtomicInteger counterAtLevelData = new AtomicInteger(Integer.MIN_VALUE);
        AsyncSaveWriter writer = session.bindWorldOpen(paths, archive,
                () -> counterReadingWriter(paths, counterAtLevelData));

        session.completeThroughWriter(Runnable::run, () -> {
            throw new IllegalStateException("the finish work failed");
        });
        AsyncSaveWriter.SaveResult result = writer.result().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed(), "the drain reached no region storage, so no opener guard fired");
        assertEquals(id, counterAtLevelData.get(),
                "a finish whose own work threw still reaches level.dat, so the counter must be on disk before it "
                        + "there too");
    }
}
