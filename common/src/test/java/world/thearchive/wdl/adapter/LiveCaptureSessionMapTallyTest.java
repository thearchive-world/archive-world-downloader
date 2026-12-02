// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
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
import world.thearchive.wdl.core.SaveStage;
import world.thearchive.wdl.core.SavedChunkIndex;
import world.thearchive.wdl.core.SendRangeEstimator;
import world.thearchive.wdl.core.WdlConfig;
import world.thearchive.wdl.testsupport.HeadlessPlatformBridge;
import world.thearchive.wdl.testsupport.TestRegistries;

class LiveCaptureSessionMapTallyTest {
    private static final String TEST_MARKER = "wdl_test_marker";

    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.frozen();
    }

    /**
     * Entity and container capture are off so the constructor publishes no process-wide capture into the static
     * activation slots; a test that turns either on leaves a session published there, since only the finish path clears
     * it. The toggles are asserted rather than assumed: an unrecognized config key falls back to the default, which is
     * on for both, so a silent key rename would arm every session this fixture builds.
     */
    private static LiveCaptureSession session(Path configDirectory) {
        Properties properties = new Properties();
        properties.setProperty("captureEntities", "false");
        properties.setProperty("captureContainers", "false");
        WdlConfig config = WdlConfig.parse(properties);
        assertFalse(config.captureEntities(), "the fixture must not publish an entity capture");
        assertFalse(config.captureContainers(), "the fixture must not publish an interaction capture");
        assertTrue(config.remapMapIds(), "the manifest write path is the remap-on arm, so the fixture needs it on");
        RegistryAccess.Frozen registries = TestRegistries.frozen();
        return new LiveCaptureSession(new VersionAdapterImpl(), new HeadlessPlatformBridge(configDirectory),
                config, null, Level.OVERWORLD, Level.OVERWORLD, registries,
                new DownloadTarget("headless", null, DownloadMode.NEW), new SavedChunkIndex(),
                new CoveredChunkIndex(), new SendRangeEstimator(), false, false, BobbyChunkFilter.INACTIVE, true,
                () -> true,
                poll -> poll.player(0, 64, 0), () -> {}, null, new PlayerEntityIds());
    }

    private static AsyncSaveWriter mapOnlyWriter() {
        return mapOnlyWriter(new SaveProgress());
    }

    private static AsyncSaveWriter mapOnlyWriter(SaveProgress progress) {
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
                progress);
    }

    private static Path unwritableDataRoot(Path save) throws Exception {
        Files.createDirectories(save);
        Files.writeString(save.resolve("data"), "not a directory");
        return save;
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

    @Test
    void aStreamedMapWriteFailureLandsInTheSessionsOwnTally(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        Path save = unwritableDataRoot(temporary.resolve("save"));
        WorldPaths paths = new VersionAdapterImpl().worldPaths(save);
        assertFalse(session.isPartialSave(0, 0), "nothing has been streamed, so the finish reads clean");
        AsyncSaveWriter writer = session.bindWorldOpen(paths, stubArchive(),
                LiveCaptureSessionMapTallyTest::mapOnlyWriter);

        session.streamMapData(7, mapData());
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed(), "the drain reached no region storage, so no opener guard fired");
        assertTrue(session.isPartialSave(0, 0),
                "the streamed write failed, so the task counted into a tally this session's verdict reads");
    }

    @Test
    void anIdCountsWriteBlockedAtItsStagedFileLeavesThePriorFloorOnDisk(@TempDir Path temporary)
            throws Exception {
        LiveCaptureSession session = session(temporary);
        WorldPaths paths = new VersionAdapterImpl().worldPaths(temporary.resolve("save"));
        MapDataWriter.writeIdCounts(paths.dataDirectory(), MapDataWriter.serializeIdCounts(500));
        // A directory where the staged sibling belongs: only the staged route fails here, so this is what
        // separates it from a direct write.
        Files.createDirectory(paths.dataDirectory().resolve("maps").resolve("last_id.dat.tmp"));
        MapArchive archive = stubArchive();
        archive.archiveIdFor(42);
        assertFalse(session.isPartialSave(0, 0), "nothing has been written, so the finish reads clean");
        AsyncSaveWriter writer = session.bindWorldOpen(paths, archive,
                LiveCaptureSessionMapTallyTest::mapOnlyWriter);

        session.queueFinalIdCounts(writer);
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed(), "the drain reached no region storage, so no opener guard fired");
        assertEquals(500, MapDataWriter.readIdCounts(paths.dataDirectory()),
                "the counter write failed at its staged file, so the floor already on disk is untouched");
        assertTrue(session.isPartialSave(0, 0),
                "the failed idcounts write still reaches the partial verdict through its own flag");
        assertEquals(0, mapsFailed(session),
                "no captured map was lost, so the failure never inflates the count of lost maps");
    }

    @Test
    void anIdCountsWriteFailureTurnsTheVerdictPartialButCountsNoLostMap(@TempDir Path temporary)
            throws Exception {
        LiveCaptureSession session = session(temporary);
        Path save = unwritableDataRoot(temporary.resolve("save"));
        WorldPaths paths = new VersionAdapterImpl().worldPaths(save);
        MapArchive archive = stubArchive();
        archive.archiveIdFor(42); // an id referenced this session raises the high-water to 0, so a counter is written
        assertFalse(session.isPartialSave(0, 0), "nothing has been written, so the finish reads clean");
        AsyncSaveWriter writer = session.bindWorldOpen(paths, archive,
                LiveCaptureSessionMapTallyTest::mapOnlyWriter);

        session.queueFinalIdCounts(writer);
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed(), "the drain reached no region storage, so no opener guard fired");
        assertTrue(session.isPartialSave(0, 0),
                "the idcounts write failed, so it reaches the partial verdict through its own flag rather than "
                        + "inflating the count of lost maps");
        assertEquals(0, mapsFailed(session),
                "no captured map was lost, so the map count stays zero and never sends a reader hunting the log "
                        + "for a per-item line that was never written");
    }

    private static int mapsFailed(LiveCaptureSession session) throws Exception {
        Field field = LiveCaptureSession.class.getDeclaredField("mapsFailed");
        field.setAccessible(true);
        return ((AtomicInteger) field.get(session)).get();
    }

    @Test
    void aMapImagedAfterTheEndOfStreamLandsInTheSessionsOwnTally(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        WorldPaths paths = new VersionAdapterImpl().worldPaths(temporary.resolve("save"));
        AsyncSaveWriter writer = session.bindWorldOpen(paths, stubArchive(),
                LiveCaptureSessionMapTallyTest::mapOnlyWriter);
        markEndOfStream(session);
        assertFalse(session.isPartialSave(0, 0), "nothing has been streamed, so the finish reads clean");

        session.streamMapData(7, mapData());
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed(), "the drain reached no region storage, so no opener guard fired");
        assertEquals(1, mapsFailed(session),
                "the save's last write was already queued, so the map is counted lost rather than dropped quietly");
        assertTrue(session.isPartialSave(0, 0), "and one lost map is enough to make the finish partial");
    }

    @Test
    void aStreamedMapWriteReachesDiskThroughTheBoundWriter(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        WorldPaths paths = new VersionAdapterImpl().worldPaths(temporary.resolve("save"));
        SaveProgress progress = new SaveProgress();
        AsyncSaveWriter writer = session.bindWorldOpen(paths, stubArchive(), () -> mapOnlyWriter(progress));

        session.streamMapData(7, mapData());
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed(), "the drain reached no region storage, so no opener guard fired");
        assertTrue(Files.exists(paths.dataDirectory().resolve("maps").resolve("7.dat")),
                "the bind published the writer, so the streamed map was written rather than counted lost");
        assertFalse(session.isPartialSave(0, 0), "a map that reached disk is no loss, so the finish reads clean");
        assertEquals(SaveStage.WRITING_CHUNKS, progress.stage(),
                "the picture counted in the save bar's chunk tally, so the bar shows the chunks stage");
        assertEquals(1.0f, progress.fraction(),
                "the picture counted in the save bar's chunk tally, so its one step reads complete");
    }

    private static void markEndOfStream(LiveCaptureSession session) throws Exception {
        Field queued = LiveCaptureSession.class.getDeclaredField("endOfStreamQueued");
        queued.setAccessible(true);
        queued.setBoolean(session, true);
    }

    @Test
    void theMapTallyTurnsTheVerdictPartialAndKeepsReadingPartial(@TempDir Path temporary) {
        LiveCaptureSession session = session(temporary);
        assertFalse(session.isPartialSave(0, 0), "a session that lost no map reads clean");

        session.streamMapData(7, mapData()); // no writer is bound, the counted branch for a map with nowhere to go

        assertTrue(session.isPartialSave(0, 0), "one lost map is enough to make the finish partial");
        assertTrue(session.isPartialSave(0, 0),
                "the verdict is read twice on a real finish (the finalizer and the main-thread fallback), so "
                        + "reading it must not consume the count");
    }

    @Test
    void aManifestWriteFailureLandsInTheManifestTallyAndTurnsTheVerdictPartial(@TempDir Path temporary)
            throws Exception {
        LiveCaptureSession session = session(temporary);
        WorldPaths paths = new VersionAdapterImpl().worldPaths(temporary.resolve("save"));
        session.bindWorldOpen(paths, stubArchive(), LiveCaptureSessionMapTallyTest::mapOnlyWriter);
        bindManifestFile(session, unwritableManifestFile(temporary));
        assertFalse(session.isPartialSave(0, 0), "nothing has been written, so the finish reads clean");

        session.saveMapManifest();

        assertTrue(stale(session),
                "the manifest never reached disk, so the resume that will re-image every map is recorded");
        assertEquals(0, mapsFailed(session),
                "no captured map was lost, so the map count stays zero and never sends a reader hunting the log "
                        + "for a per-item line that was never written");
        assertTrue(session.isPartialSave(0, 0), "and that makes the finish partial rather than clean");
    }

    /**
     * What the degradation must not do is restart the id counter, whose high-water lives in the file that just failed
     * to read: an unseeded counter hands id 0 to the first map this session images, and that write lands on the data
     * file of the prior download's map 0.
     */
    @Test
    void aManifestReadFailureStillIssuesIdsAboveTheMapFilesTheFolderHolds(@TempDir Path temporary)
            throws Exception {
        LiveCaptureSession session = session(temporary);
        Path dataDirectory = Files.createDirectories(temporary.resolve("save").resolve("data"));
        MapDataWriter.write(dataDirectory, "map_4", mapData()); // a prior download's highest imaged map
        // A directory where the manifest file belongs: it exists, so the loader gets past its absent-file
        // fast path and faults on the read itself.
        Path unreadable = Files.createDirectories(temporary.resolve("map-ids"));
        assertFalse(session.isPartialSave(0, 0), "nothing has been read, so the finish reads clean");

        MapManifest manifest = session.loadManifest(unreadable, dataDirectory);

        assertEquals(4, manifest.highestAssignedId(),
                "the read degraded to an empty manifest rather than stopping the download, but one seeded so the"
                        + " reopened world's allocator still clears id 4");
        assertEquals(5, manifest.lookupOrInsert("a-map-this-session-images"),
                "so the first map this session images takes an id no existing map file holds");
        assertEquals(1, losses(session, "mapManifestReadFailed"),
                "and the degradation is counted, so the download it silently re-images maps in reports partial");
        assertTrue(session.isPartialSave(0, 0), "which makes the finish partial rather than clean");
    }

    @Test
    void aManifestReadFailureTakesItsSeedFromIdCountsWhenNoMapFileCarriesIt(@TempDir Path temporary)
            throws Exception {
        LiveCaptureSession session = session(temporary);
        Path dataDirectory = Files.createDirectories(temporary.resolve("save").resolve("data"));
        MapDataWriter.writeIdCounts(dataDirectory, MapDataWriter.serializeIdCounts(9));
        Path unreadable = Files.createDirectories(temporary.resolve("map-ids"));

        MapManifest manifest = session.loadManifest(unreadable, dataDirectory);

        assertEquals(9, manifest.highestAssignedId(),
                "no map file carries the floor, so the seed comes off the idcounts high-water instead");
        assertEquals(10, manifest.lookupOrInsert("a-map-this-session-images"),
                "and the ids issued clear the imageless one the prior download allocated");
    }

    @Test
    void aManifestWriteRepairedLaterInTheSameDownloadLeavesTheVerdictClean(@TempDir Path temporary)
            throws Exception {
        LiveCaptureSession session = session(temporary);
        WorldPaths paths = new VersionAdapterImpl().worldPaths(temporary.resolve("save"));
        session.bindWorldOpen(paths, stubArchive(), LiveCaptureSessionMapTallyTest::mapOnlyWriter);
        bindManifestFile(session, unwritableManifestFile(temporary));

        session.saveMapManifest();
        assertTrue(session.isPartialSave(0, 0), "the first write failed, so the finish reads partial for now");
        bindManifestFile(session, temporary.resolve("save").resolve("map-ids"));
        session.saveMapManifest();

        assertFalse(stale(session), "the second write put the manifest on disk, so nothing is stale at the end");
        assertTrue(Files.exists(temporary.resolve("save").resolve("map-ids")),
                "and it really reached disk, so the cleared flag is not a flag cleared over a missing file");
        assertFalse(session.isPartialSave(0, 0),
                "a download whose manifest is correct when it ends lost nothing here, so it reads clean");
    }

    private static Path unwritableManifestFile(Path temporary) throws Exception {
        Path blocker = temporary.resolve("blocker");
        Files.writeString(blocker, "not a directory");
        return blocker.resolve("map-ids");
    }

    private static void bindManifestFile(LiveCaptureSession session, Path file) throws Exception {
        Field field = LiveCaptureSession.class.getDeclaredField("mapIdsFile");
        field.setAccessible(true);
        field.set(session, file);
    }

    /**
     * Read reflectively because the verdict cannot tell one term of its sum from another: a site rewired to a sibling
     * counter still reads partial, so pinning the verdict alone would pass on the mistake.
     */
    private static int losses(LiveCaptureSession session, String field) throws Exception {
        Field counter = LiveCaptureSession.class.getDeclaredField(field);
        counter.setAccessible(true);
        return counter.getInt(session);
    }

    private static boolean stale(LiveCaptureSession session) throws Exception {
        Field flag = LiveCaptureSession.class.getDeclaredField("mapManifestStale");
        flag.setAccessible(true);
        return flag.getBoolean(session);
    }

    @Test
    void theWorldOpenBindPublishesTheArchiveBeforeTheWriterExists(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        WorldPaths paths = new VersionAdapterImpl().worldPaths(temporary.resolve("save"));
        MapArchive archive = stubArchive();
        archive.archiveIdFor(42); // an id referenced this session raises the high-water to 0, so a counter is written
        Supplier<AsyncSaveWriter> counted = () -> {
            AsyncSaveWriter built = mapOnlyWriter();
            session.queueFinalIdCounts(built);
            return built;
        };

        AsyncSaveWriter writer = session.bindWorldOpen(paths, archive, counted);
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed(), "the drain reached no region storage, so no opener guard fired");
        assertTrue(Files.exists(paths.dataDirectory().resolve("maps").resolve("last_id.dat")),
                "the archive was bound before the factory ran, so the write it drove found one");
    }

    @Test
    void aFailedCounterWriteFollowedBySuccessReportsNoIdCountsLoss(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        WorldPaths paths = new VersionAdapterImpl().worldPaths(temporary.resolve("save"));
        Path staged = blockCounterStagedFile(paths);
        MapArchive archive = stubArchive();
        AsyncSaveWriter writer = session.bindWorldOpen(paths, archive,
                LiveCaptureSessionMapTallyTest::mapOnlyWriter);

        archive.archiveIdFor(42);
        session.queueIdCountsIfRaised(writer);
        AtomicBoolean staleAfterTheBlockedWrite = unblockOnTheWriter(session, writer, staged);
        int second = archive.archiveIdFor(43);
        session.queueIdCountsIfRaised(writer);
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed(), "the drain reached no region storage, so no opener guard fired");
        assertTrue(staleAfterTheBlockedWrite.get(), "guard: the first counter write failed at its staged file");
        assertEquals(second, MapDataWriter.readIdCounts(paths.dataDirectory()),
                "the second write put the newer number on disk");
        assertFalse(session.isPartialSave(0, 0),
                "the counter on disk is current at the end, so the failed write before it cost nothing");
    }

    @Test
    void aFailedMidDownloadCounterWriteIsRepairedByTheFinalWrite(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        WorldPaths paths = new VersionAdapterImpl().worldPaths(temporary.resolve("save"));
        Path staged = blockCounterStagedFile(paths);
        MapArchive archive = stubArchive();
        AsyncSaveWriter writer = session.bindWorldOpen(paths, archive,
                LiveCaptureSessionMapTallyTest::mapOnlyWriter);

        int id = archive.archiveIdFor(42);
        session.queueIdCountsIfRaised(writer);
        AtomicBoolean staleAfterTheBlockedWrite = unblockOnTheWriter(session, writer, staged);
        session.queueFinalIdCounts(writer);
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed(), "the drain reached no region storage, so no opener guard fired");
        assertTrue(staleAfterTheBlockedWrite.get(), "guard: the mid-download counter write failed at its staged file");
        assertEquals(id, MapDataWriter.readIdCounts(paths.dataDirectory()),
                "no new number followed the failed write, so only the final write can have put it on disk");
        assertFalse(session.isPartialSave(0, 0), "the counter on disk is current at the end, so nothing is lost");
    }

    @Test
    void aSecondCallWithNoNewNumberQueuesNoCounterWrite(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        WorldPaths paths = new VersionAdapterImpl().worldPaths(temporary.resolve("save"));
        MapArchive archive = stubArchive();
        AsyncSaveWriter writer = session.bindWorldOpen(paths, archive,
                LiveCaptureSessionMapTallyTest::mapOnlyWriter);

        int id = archive.archiveIdFor(42);
        session.queueIdCountsIfRaised(writer);
        AtomicBoolean firstWriteOnDisk = new AtomicBoolean();
        writer.submit(() -> {
            try {
                firstWriteOnDisk.set(MapDataWriter.readIdCounts(paths.dataDirectory()) == id);
                CompoundTag marked = MapDataWriter.serializeIdCounts(id);
                marked.putInt(TEST_MARKER, 1);
                MapDataWriter.writeIdCounts(paths.dataDirectory(), marked);
            } catch (Exception e) {
                throw new IllegalStateException("could not mark the counter file", e);
            }
        });
        session.queueIdCountsIfRaised(writer);
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed(), "the drain reached no region storage, so no opener guard fired");
        assertTrue(firstWriteOnDisk.get(), "guard: the first counter write put the number on disk");
        assertTrue(counterOnDisk(paths).contains(TEST_MARKER),
                "no number was assigned since the last counter write, so none is queued");
    }

    @Test
    void aDownloadWithNoMapWritesNoCounterFile(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        WorldPaths paths = new VersionAdapterImpl().worldPaths(temporary.resolve("save"));
        AsyncSaveWriter writer = session.bindWorldOpen(paths, stubArchive(),
                LiveCaptureSessionMapTallyTest::mapOnlyWriter);

        session.queueIdCountsIfRaised(writer);
        session.queueFinalIdCounts(writer);
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed(), "the drain reached no region storage, so no opener guard fired");
        assertFalse(Files.exists(paths.dataDirectory().resolve("maps").resolve("last_id.dat")),
                "no map number was used, so there is no counter to write");
        assertFalse(session.isPartialSave(0, 0), "and the finish reads clean");
    }

    @Test
    void anOffModeCounterTakesTheHighestServerNumberSeen(@TempDir Path temporary) throws Exception {
        assertEquals(900, offModeCounterOnDisk(temporary, 10, 900),
                "with the remap off the holders carry the server's numbers, so the counter must cover the highest");
    }

    @Test
    void anOffModeCounterKeepsTheFolderFloorAboveTheServerNumbers(@TempDir Path temporary) throws Exception {
        assertEquals(1000, offModeCounterOnDisk(temporary, 1000, 900),
                "the folder's own floor is above every server number seen, so the counter keeps it");
    }

    @Test
    void aResumedDownloadNeverLowersTheCounterOnDisk(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        WorldPaths paths = new VersionAdapterImpl().worldPaths(temporary.resolve("save"));
        CompoundTag prior = MapDataWriter.serializeIdCounts(500);
        prior.putInt(TEST_MARKER, 1);
        MapDataWriter.writeIdCounts(paths.dataDirectory(), prior);
        MapManifest manifest = session.loadManifest(temporary.resolve("absent-map-ids"), paths.dataDirectory());
        AsyncSaveWriter writer = session.bindWorldOpen(paths,
                new MapArchive(manifest, id -> null, (archiveId, dataTag) -> {}),
                LiveCaptureSessionMapTallyTest::mapOnlyWriter);

        session.queueIdCountsIfRaised(writer);
        session.queueFinalIdCounts(writer);
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed(), "the drain reached no region storage, so no opener guard fired");
        assertEquals(500, MapDataWriter.readIdCounts(paths.dataDirectory()),
                "the resume took no new number, so the counter stays at the one the folder already held");
        assertFalse(counterOnDisk(paths).contains(TEST_MARKER),
                "guard: the counter file was rewritten, so the value above is the resume's own write");
    }

    private static int offModeCounterOnDisk(Path temporary, int folderFloor, int serverMapId) throws Exception {
        LiveCaptureSession session = session(temporary);
        WorldPaths paths = new VersionAdapterImpl().worldPaths(temporary.resolve("save"));
        MapArchive archive = new MapArchive(MapManifest.empty(), id -> null, (archiveId, dataTag) -> {}, false,
                folderFloor);
        AsyncSaveWriter writer = session.bindWorldOpen(paths, archive,
                LiveCaptureSessionMapTallyTest::mapOnlyWriter);

        archive.archiveIdFor(serverMapId);
        session.queueFinalIdCounts(writer);
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed(), "the drain reached no region storage, so no opener guard fired");
        return MapDataWriter.readIdCounts(paths.dataDirectory());
    }

    /**
     * A directory where the staged sibling belongs fails the write before its move.
     */
    private static Path blockCounterStagedFile(WorldPaths paths) throws Exception {
        return Files.createDirectories(paths.dataDirectory().resolve("maps").resolve("last_id.dat.tmp"));
    }

    private static AtomicBoolean unblockOnTheWriter(LiveCaptureSession session, AsyncSaveWriter writer, Path staged) {
        AtomicBoolean staleAfterTheBlockedWrite = new AtomicBoolean();
        writer.submit(() -> {
            try {
                staleAfterTheBlockedWrite.set(idCountsStale(session));
                Files.delete(staged);
            } catch (Exception e) {
                throw new IllegalStateException("could not unblock the counter's staged file", e);
            }
        });
        return staleAfterTheBlockedWrite;
    }

    private static boolean idCountsStale(LiveCaptureSession session) throws Exception {
        Field flag = LiveCaptureSession.class.getDeclaredField("idCountsStale");
        flag.setAccessible(true);
        return flag.getBoolean(session);
    }

    private static CompoundTag counterOnDisk(WorldPaths paths) throws Exception {
        Path file = paths.dataDirectory().resolve("maps").resolve("last_id.dat");
        return NbtIo.readCompressed(file, NbtAccounter.uncompressedQuota()).getCompoundOrEmpty("data");
    }
}
