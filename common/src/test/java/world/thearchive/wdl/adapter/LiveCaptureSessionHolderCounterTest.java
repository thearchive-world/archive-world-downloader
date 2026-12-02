// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static world.thearchive.wdl.testsupport.BlockEntityFixtures.blockEntity;
import static world.thearchive.wdl.testsupport.BlockEntityFixtures.chunkTagWith;
import static world.thearchive.wdl.testsupport.BlockEntityFixtures.findByPos;
import static world.thearchive.wdl.testsupport.MapHolderFixtures.filledMap;
import static world.thearchive.wdl.testsupport.MapHolderFixtures.holderOf;
import static world.thearchive.wdl.testsupport.MapHolderFixtures.holderReferencing;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.storage.SimpleRegionStorage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import world.thearchive.wdl.adapter.impl.ContainerSinkImpl;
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
import world.thearchive.wdl.testsupport.EntityFixtures;
import world.thearchive.wdl.testsupport.HeadlessPlatformBridge;
import world.thearchive.wdl.testsupport.SyntheticChunks;
import world.thearchive.wdl.testsupport.TestRegistries;

class LiveCaptureSessionHolderCounterTest {
    private static final int SESSION_MAP_ID = 42;
    private static final UUID FRAME = UUID.fromString("5a0e7c31-2b94-4d68-8f13-6c9d2e4b7a05");

    private static RegistryAccess.Frozen registries;
    private final ContainerSink sink = new ContainerSinkImpl();
    private final ChunkPos chunk = new ChunkPos(0, 0);
    private final BlockPos chest = new BlockPos(2, 64, 13);

    @BeforeAll
    static void bootstrapVanilla() {
        registries = TestRegistries.frozen();
    }

    @Test
    void aChunkHolderSubmitFollowsTheCounterCoveringItsMap(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        WorldPaths paths = paths(temporary.resolve("save"));
        AtomicInteger counterAtRegionOpen = new AtomicInteger(Integer.MIN_VALUE);
        AsyncSaveWriter writer = session.bindWorldOpen(paths, imagelessArchive(),
                () -> recordingWriter(paths, counterAtRegionOpen, new AtomicInteger(Integer.MIN_VALUE)));
        captureChunk(session, chunk, SyntheticChunks.fullWithBlockEntities(registries, true,
                List.of(blockEntity("minecraft:chest", chest.getX(), chest.getY(), chest.getZ()))));
        stashContainer(session, chest, holderReferencing(sink, registries, SESSION_MAP_ID));

        session.flushBuffer(writer, true, 0, 0, 0);
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed(), "the drain hit no hard error");
        int archived = chestMapIdOnDisk(paths);
        assertTrue(counterAtRegionOpen.get() >= archived,
                "the chest's chunk went to disk carrying map " + archived + " while the counter file read "
                        + counterAtRegionOpen.get());
    }

    @Test
    void anEntityHolderSubmitFollowsTheCounterCoveringItsMap(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        WorldPaths paths = paths(temporary.resolve("save"));
        AtomicInteger counterAtEntitiesOpen = new AtomicInteger(Integer.MIN_VALUE);
        AsyncSaveWriter writer = session.bindWorldOpen(paths, imagelessArchive(),
                () -> recordingWriter(paths, new AtomicInteger(Integer.MIN_VALUE), counterAtEntitiesOpen));
        CompoundTag frame = EntityFixtures.entity("minecraft:item_frame", FRAME);
        frame.put("Item", ((ListTag) holderOf(sink, registries, filledMap(SESSION_MAP_ID)).get("Items"))
                .getCompound(0));
        bufferEntity(session, FRAME, chunk, frame);

        session.flushBuffer(writer, true, 0, 0, 0);
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed(), "the drain hit no hard error");
        assertEquals(1, result.entityChunksWritten(), "guard: the frame's entity chunk reached disk");
        int archived = frameMapIdOnDisk(paths);
        assertTrue(counterAtEntitiesOpen.get() >= archived,
                "the frame's entity chunk went to disk carrying map " + archived + " while the counter file read "
                        + counterAtEntitiesOpen.get());
    }

    @Test
    void aSweptHolderSubmitFollowsTheCounterCoveringItsMap(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        WorldPaths paths = paths(temporary.resolve("save"));
        try (SimpleRegionStorage storage = regionStorage(paths)) {
            storage.write(chunk, chunkTagWith(blockEntity("minecraft:chest", chest.getX(), chest.getY(),
                    chest.getZ()))).join();
            storage.synchronize(true).join();
        }
        AtomicInteger counterAtRegionOpen = new AtomicInteger(Integer.MIN_VALUE);
        AsyncSaveWriter writer = session.bindWorldOpen(paths, imagelessArchive(),
                () -> recordingWriter(paths, counterAtRegionOpen, new AtomicInteger(Integer.MIN_VALUE)));
        stashContainer(session, chest, holderReferencing(sink, registries, SESSION_MAP_ID));

        session.flushBuffer(writer, true, 0, 0, 0);
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed(), "the drain hit no hard error");
        assertEquals(1, result.mergedContainers(), "guard: the swept chest was folded into the chunk on disk");
        int archived = chestMapIdOnDisk(paths);
        assertTrue(counterAtRegionOpen.get() >= archived,
                "the swept chest went to disk carrying map " + archived + " while the counter file read "
                        + counterAtRegionOpen.get());
    }

    private static LiveCaptureSession session(Path configDirectory) {
        Properties properties = new Properties();
        properties.setProperty("captureEntities", "false");
        properties.setProperty("captureContainers", "false");
        WdlConfig config = WdlConfig.parse(properties);
        assertFalse(config.captureEntities(), "the fixture must not publish an entity capture");
        assertFalse(config.captureContainers(), "the fixture must not publish an interaction capture");
        assertTrue(config.remapMapIds(), "the holder's map takes an archive number only with the remap on");
        return new LiveCaptureSession(new VersionAdapterImpl(), new HeadlessPlatformBridge(configDirectory),
                config, null, Level.OVERWORLD, Level.OVERWORLD, TestRegistries.frozen(),
                new DownloadTarget("headless", null, DownloadMode.NEW), new SavedChunkIndex(),
                new CoveredChunkIndex(), new SendRangeEstimator(), false, false, BobbyChunkFilter.INACTIVE, true,
                () -> true,
                poll -> poll.player(0, 64, 0), () -> {}, null, new PlayerEntityIds());
    }

    private static MapArchive imagelessArchive() {
        return new MapArchive(MapManifest.empty(), id -> null, (archiveId, dataTag) -> {});
    }

    private static WorldPaths paths(Path save) throws Exception {
        WorldPaths paths = new VersionAdapterImpl().worldPaths(save);
        Files.createDirectories(paths.regionDirectory(Level.OVERWORLD));
        Files.createDirectories(paths.entitiesDirectory(Level.OVERWORLD));
        return paths;
    }

    private static AsyncSaveWriter recordingWriter(WorldPaths paths, AtomicInteger counterAtRegionOpen,
            AtomicInteger counterAtEntitiesOpen) {
        return new AsyncSaveWriter(
                dimension -> {
                    counterAtRegionOpen.set(MapDataWriter.readIdCounts(paths.dataDirectory()));
                    return regionStorage(paths);
                },
                dimension -> {
                    counterAtEntitiesOpen.set(MapDataWriter.readIdCounts(paths.dataDirectory()));
                    return entitiesStorage(paths);
                },
                () -> {},
                () -> {},
                (chunksFailed, entityChunksFailed) -> {},
                () -> null,
                () -> {},
                new SaveProgress());
    }

    private static SimpleRegionStorage regionStorage(WorldPaths paths) {
        return new SimpleRegionStorage(paths.regionStorageInfo(Level.OVERWORLD),
                paths.regionDirectory(Level.OVERWORLD), DataFixers.getDataFixer(), false, DataFixTypes.CHUNK);
    }

    private static SimpleRegionStorage entitiesStorage(WorldPaths paths) {
        return new SimpleRegionStorage(paths.entitiesStorageInfo(Level.OVERWORLD),
                paths.entitiesDirectory(Level.OVERWORLD), DataFixers.getDataFixer(), false,
                DataFixTypes.ENTITY_CHUNK);
    }

    private int chestMapIdOnDisk(WorldPaths paths) throws Exception {
        try (SimpleRegionStorage storage = regionStorage(paths)) {
            CompoundTag chunkTag = storage.read(chunk).join()
                    .orElseThrow(() -> new AssertionError("chunk not on disk"));
            CompoundTag chestTag = findByPos(chunkTag, chest.getX(), chest.getY(), chest.getZ());
            return mapIdOf(chestTag.getList("Items", Tag.TAG_COMPOUND).getCompound(0));
        }
    }

    private int frameMapIdOnDisk(WorldPaths paths) throws Exception {
        try (SimpleRegionStorage storage = entitiesStorage(paths)) {
            CompoundTag chunkTag = storage.read(chunk).join()
                    .orElseThrow(() -> new AssertionError("entity chunk not on disk"));
            ListTag entities = chunkTag.getList("Entities", Tag.TAG_COMPOUND);
            for (int i = 0; i < entities.size(); i++) {
                CompoundTag entity = entities.getCompound(i);
                if (FRAME.equals(EntityMerge.readUuid(entity))) {
                    return mapIdOf(entity.getCompound("Item"));
                }
            }
            throw new AssertionError("the frame is not in its entity chunk on disk");
        }
    }

    private static int mapIdOf(CompoundTag item) {
        CompoundTag components = item.getCompound("components");
        assertTrue(components.contains("minecraft:map_id"), "guard: the holder on disk carries a map number");
        return components.contains("minecraft:map_id", Tag.TAG_ANY_NUMERIC) ? components.getInt("minecraft:map_id")
                : -1;
    }

    private static void captureChunk(LiveCaptureSession session, ChunkPos pos, ChunkSnapshotSource snapshot)
            throws Exception {
        Map<ChunkPos, ChunkSnapshotSource> captured = state(session, "captured");
        captured.put(pos, snapshot);
    }

    private static void stashContainer(LiveCaptureSession session, BlockPos pos, CompoundTag holder)
            throws Exception {
        Map<BlockPos, StashHolder> stash = state(session, "containerStash");
        stash.put(pos, StashHolder.of(holder));
    }

    private static void bufferEntity(LiveCaptureSession session, UUID uuid, ChunkPos pos, CompoundTag tag)
            throws Exception {
        EntityBuffer buffer = state(session, "entityBuffer");
        buffer.accumulate(uuid, pos, tag);
    }

    @SuppressWarnings("unchecked")
    private static <T> T state(LiveCaptureSession session, String name) throws Exception {
        Field field = LiveCaptureSession.class.getDeclaredField(name);
        field.setAccessible(true);
        return (T) field.get(session);
    }
}
