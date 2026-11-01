// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static world.thearchive.wdl.testsupport.BlockEntityFixtures.blockEntity;
import static world.thearchive.wdl.testsupport.BlockEntityFixtures.findByPos;

import com.google.common.collect.ImmutableList;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.storage.IOWorker;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import world.thearchive.wdl.adapter.impl.VersionAdapterImpl;
import world.thearchive.wdl.compat.bobby.BobbyChunkFilter;
import world.thearchive.wdl.core.CoveredChunkIndex;
import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.OutlineClass;
import world.thearchive.wdl.core.OutlineClassifier;
import world.thearchive.wdl.core.RecaptureMode;
import world.thearchive.wdl.core.SaveProgress;
import world.thearchive.wdl.core.SavedChunkIndex;
import world.thearchive.wdl.core.SendRangeEstimator;
import world.thearchive.wdl.core.WdlConfig;
import world.thearchive.wdl.testsupport.BlockEntityFixtures;
import world.thearchive.wdl.testsupport.HeadlessPlatformBridge;
import world.thearchive.wdl.testsupport.ItemFixtures;
import world.thearchive.wdl.testsupport.SyntheticChunks;
import world.thearchive.wdl.testsupport.TestRegistries;

/**
 * A case about what the save writes runs through a real region file: the decision lives in which read-merge the flush
 * hands the writer, and a test that calls a merge itself passes whichever merge it chose, which is exactly what a
 * mis-wired call site does not change.
 */
class CarryForwardWiringTest {
    private final BlockPos chest = new BlockPos(6, 64, 11);

    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.bootstrap();
    }

    @Test
    void aPriorOnDiskIsCarriedForward(@TempDir Path temporary) throws Exception {
        ChunkPos pos = new ChunkPos(chest);
        LiveCaptureSession session = session(temporary);
        WorldPaths paths = paths(temporary.resolve("save"));

        writePrior(paths, pos, chestHolding("minecraft:diamond"));
        captureChunk(session, pos, snapshotWithEmptyChest());

        AsyncSaveWriter writer = saveWriter(paths);
        session.flushBuffer(writer, true, 0, 0, 0);
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed(), "the drain hit no hard error");
        assertEquals(ImmutableList.of("minecraft:diamond"), itemsOnDisk(paths, pos),
                "a re-walk through this world's own chunk carries its captured contents forward as before");
    }

    @Test
    void aReplacedPositionSuppressesOnceAndNotForever(@TempDir Path temporary) throws Exception {
        ChunkPos pos = new ChunkPos(chest);
        LiveCaptureSession session = session(temporary);
        WorldPaths paths = paths(temporary.resolve("save"));
        placeBlockAt(session, chest);

        writePrior(paths, pos, chestHolding("minecraft:diamond"));
        captureChunk(session, pos, snapshotWithEmptyChest());
        AsyncSaveWriter first = saveWriter(paths);
        session.flushBuffer(first, true, 0, 0, 0);
        assertFalse(first.finish().get(30, TimeUnit.SECONDS).failed(), "the first flush landed");
        assertEquals(ImmutableList.of(), itemsOnDisk(paths, pos),
                "the block on disk was the one the placement replaced, so nothing of it carries");

        writePrior(paths, pos, chestHolding("minecraft:emerald"));
        captureChunk(session, pos, snapshotWithEmptyChest());
        AsyncSaveWriter second = saveWriter(paths);
        session.flushBuffer(second, true, 0, 0, 0);
        assertFalse(second.finish().get(30, TimeUnit.SECONDS).failed(), "the second flush landed");
        assertEquals(ImmutableList.of("minecraft:emerald"), itemsOnDisk(paths, pos),
                "and the visit after it carries forward what this download archived for the new block");
    }

    /**
     * The merge cannot tell this case from an ordinary revisit, because both fresh sides carry the same empty
     * {@code "Items"}; only the positions the flush derives from its own drained holders separate them, so a flush that
     * stopped deriving them, or handed over an empty list, would restore items the player watched leave and no other
     * case here would move.
     */
    @Test
    void aContainerThisFlushCapturedEmptyIsLeftEmptyOnDisk(@TempDir Path temporary) throws Exception {
        ChunkPos pos = new ChunkPos(chest);
        LiveCaptureSession session = session(temporary);
        WorldPaths paths = paths(temporary.resolve("save"));

        writePrior(paths, pos, chestHolding("minecraft:diamond"));
        captureChunk(session, pos, snapshotWithEmptyChest());
        stashContainer(session, chest, BlockEntityFixtures.emptyContainerHolder(27, "minecraft:chest"));

        AsyncSaveWriter writer = saveWriter(paths);
        session.flushBuffer(writer, true, 0, 0, 0);
        AsyncSaveWriter.SaveResult result = writer.finish().get(30, TimeUnit.SECONDS);

        assertFalse(result.failed(), "the drain hit no hard error");
        assertEquals(ImmutableList.of(), itemsOnDisk(paths, pos),
                "the open saw an empty chest, so the flush must leave it empty rather than restore what the "
                        + "earlier write archived there");
    }

    @Test
    void aChestPlacedOverTheSavedOneReadsUnsavedAndIsWrittenEmpty(@TempDir Path saves, @TempDir Path configDirectory)
            throws Exception {
        LevelStorageSource source = new LevelStorageSource(saves, saves.resolve("backups"), DataFixers.getDataFixer());
        ChunkPos pos = new ChunkPos(chest);
        WorldPaths paths = seedEarlierDownload(source, saves, configDirectory, pos);
        LiveCaptureSession resumed = session(configDirectory, DownloadMode.RESUME, RecaptureMode.EVERYWHERE);
        AsyncSaveWriter writer = openResume(resumed, source);
        captureChunk(resumed, pos, snapshotWithEmptyChest());
        queueResumeScan(resumed, writer, pos);
        assertEquals(OutlineClass.RECOVERED, chestOutline(resumed),
                "control: the resume scan marks the saved chest recovered");

        placeBlockAt(resumed, chest);
        assertTrue(replacedBlockKeys(resumed).contains(chest.asLong()),
                "guard: the placement landed, so the cell is marked replaced before the flush consumes it");
        resumed.flushBuffer(writer, true, 0, 0, 0);
        drain(writer);

        assertEquals(ImmutableList.of(), itemsOnDisk(paths, pos),
                "the new chest is written without the replaced chest's contents");
        assertEquals(OutlineClass.UNSAVED, chestOutline(resumed),
                "a chest placed over a recovered one is saved empty, so its rim must read unsaved");
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the resume drains cleanly");
    }

    @Test
    void aChestPlacedOverTheSavedOneWhereTheChunkIsNotWrittenAgainReadsUnsaved(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LevelStorageSource source = new LevelStorageSource(saves, saves.resolve("backups"), DataFixers.getDataFixer());
        ChunkPos pos = new ChunkPos(chest);
        WorldPaths paths = seedEarlierDownload(source, saves, configDirectory, pos);
        LiveCaptureSession resumed = session(configDirectory, DownloadMode.RESUME, RecaptureMode.NEARBY);
        AsyncSaveWriter writer = openResume(resumed, source);
        captureChunk(resumed, pos, snapshotWithEmptyChest());
        queueResumeScan(resumed, writer, pos);
        freezeChunk(resumed, pos);
        resumed.flushBuffer(writer, true, 0, 0, 0);
        drain(writer);
        assertEquals(ImmutableList.of("minecraft:diamond"), itemsOnDisk(paths, pos),
                "guard: the flush before the placement carried the saved contents forward");
        assertEquals(OutlineClass.RECOVERED, chestOutline(resumed),
                "control: the saved chest reads recovered in the written chunk");

        placeBlockAt(resumed, chest);

        assertFalse(replacedBlockKeys(resumed).contains(chest.asLong()),
                "guard: the chunk is written and not captured again, so the placement replaced nothing");
        assertEquals(OutlineClass.UNSAVED, chestOutline(resumed),
                "a chest placed where the chunk is not written again must still read unsaved");
        resumed.flushBuffer(writer, true, 0, 0, 0);
        drain(writer);
        assertEquals(ImmutableList.of("minecraft:diamond"), itemsOnDisk(paths, pos),
                "a flush after the placement leaves the chest on disk as the earlier write left it");
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the resume drains cleanly");
    }

    @Test
    void aChestPlacedOverTheSavedOneWithRecaptureOffReadsUnsavedAndKeepsItsContents(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LevelStorageSource source = new LevelStorageSource(saves, saves.resolve("backups"), DataFixers.getDataFixer());
        ChunkPos pos = new ChunkPos(chest);
        WorldPaths paths = seedEarlierDownload(source, saves, configDirectory, pos);
        LiveCaptureSession resumed = session(configDirectory, DownloadMode.RESUME, RecaptureMode.OFF);
        AsyncSaveWriter writer = openResume(resumed, source);
        captureChunk(resumed, pos, snapshotWithEmptyChest());
        queueResumeScan(resumed, writer, pos);
        assertEquals(OutlineClass.RECOVERED, chestOutline(resumed),
                "control: the resume scan marks the saved chest recovered");

        placeBlockAt(resumed, chest);
        resumed.flushBuffer(writer, true, 0, 0, 0);
        drain(writer);

        assertEquals(ImmutableList.of("minecraft:diamond"), itemsOnDisk(paths, pos),
                "with re-capture off nothing is replaced, so the one write carries the saved contents forward");
        assertEquals(OutlineClass.UNSAVED, chestOutline(resumed),
                "a chest placed with re-capture off must still read unsaved");
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the resume drains cleanly");
    }

    @Test
    void aChestPlacedBeforeTheResumeScanLandsReadsUnsaved(@TempDir Path saves, @TempDir Path configDirectory)
            throws Exception {
        LevelStorageSource source = new LevelStorageSource(saves, saves.resolve("backups"), DataFixers.getDataFixer());
        ChunkPos pos = new ChunkPos(chest);
        seedEarlierDownload(source, saves, configDirectory, pos);
        LiveCaptureSession resumed = session(configDirectory, DownloadMode.RESUME, RecaptureMode.EVERYWHERE);
        AsyncSaveWriter writer = openResume(resumed, source);
        captureChunk(resumed, pos, snapshotWithEmptyChest());

        placeBlockAt(resumed, chest);
        queueResumeScan(resumed, writer, pos);

        assertTrue(resumed.recoveredCoverage().contains(chest.asLong()),
                "guard: the resume scan landed after the placement");
        assertEquals(OutlineClass.UNSAVED, chestOutline(resumed),
                "a scan landing after the placement must not make the placed chest read recovered");
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the resume drains cleanly");
    }

    @Test
    void aChestPlacedOpenedAndPlacedOverAgainReadsUnsaved(@TempDir Path saves, @TempDir Path configDirectory)
            throws Exception {
        LevelStorageSource source = new LevelStorageSource(saves, saves.resolve("backups"), DataFixers.getDataFixer());
        ChunkPos pos = new ChunkPos(chest);
        seedEarlierDownload(source, saves, configDirectory, pos);
        LiveCaptureSession resumed = session(configDirectory, DownloadMode.RESUME, RecaptureMode.EVERYWHERE);
        AsyncSaveWriter writer = openResume(resumed, source);
        captureChunk(resumed, pos, snapshotWithEmptyChest());
        queueResumeScan(resumed, writer, pos);
        assertEquals(OutlineClass.RECOVERED, chestOutline(resumed),
                "control: the resume scan marks the saved chest recovered");

        placeBlockAt(resumed, chest);
        openCell(resumed, chest, "minecraft:emerald");
        assertEquals(OutlineClass.CAPTURED, chestOutline(resumed), "opening the placed chest clears its rim");
        placeBlockAt(resumed, chest);

        assertEquals(OutlineClass.UNSAVED, chestOutline(resumed),
                "a chest placed over the one just opened must read unsaved again");
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the resume drains cleanly");
    }

    @Test
    void anOpenedChestReplacedWhereTheChunkIsWrittenAgainReadsUnsavedAndIsWrittenEmpty(@TempDir Path temporary)
            throws Exception {
        ChunkPos pos = new ChunkPos(chest);
        LiveCaptureSession session = session(temporary, DownloadMode.NEW, RecaptureMode.EVERYWHERE);
        WorldPaths paths = paths(temporary.resolve("save"));
        captureChunk(session, pos, snapshotWithEmptyChest());
        openCell(session, chest, "minecraft:emerald");
        assertEquals(OutlineClass.CAPTURED, chestOutline(session), "control: the open marks the chest captured");

        placeBlockAt(session, chest);
        AsyncSaveWriter writer = saveWriter(paths);
        session.flushBuffer(writer, true, 0, 0, 0);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the flush landed");

        assertEquals(ImmutableList.of(), itemsOnDisk(paths, pos),
                "the opened chest's contents are not written onto the chest placed over it");
        assertEquals(OutlineClass.UNSAVED, chestOutline(session),
                "the chest placed over the opened one must read unsaved");
    }

    @Test
    void anOpenedChestReplacedWhereTheChunkIsNotCapturedAgainReadsUnsavedAndKeepsTheOpenTimeContents(
            @TempDir Path temporary) throws Exception {
        ChunkPos pos = new ChunkPos(chest);
        LiveCaptureSession session = session(temporary, DownloadMode.NEW, RecaptureMode.NEARBY);
        WorldPaths paths = paths(temporary.resolve("save"));
        writePrior(paths, pos, chestHolding("minecraft:diamond"));
        captureChunk(session, pos, snapshotWithEmptyChest());
        freezeChunk(session, pos);
        AsyncSaveWriter writer = saveWriter(paths);
        session.flushBuffer(writer, true, 0, 0, 0);
        drain(writer);
        openCell(session, chest, "minecraft:emerald");
        assertEquals(OutlineClass.CAPTURED, chestOutline(session), "control: the open marks the chest captured");

        placeBlockAt(session, chest);
        assertFalse(replacedBlockKeys(session).contains(chest.asLong()),
                "guard: the chunk is written and not captured again, so the placement replaced nothing");
        session.flushBuffer(writer, true, 0, 0, 0);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the final flush landed");

        assertEquals(ImmutableList.of("minecraft:emerald"), itemsOnDisk(paths, pos),
                "the open-time contents are kept and land on the chest on disk");
        assertEquals(OutlineClass.UNSAVED, chestOutline(session),
                "the chest placed over the opened one must read unsaved");
    }

    @Test
    void aShulkerPlacedWithItemsReadsCaptured(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary, DownloadMode.NEW, RecaptureMode.EVERYWHERE);
        ItemStack shulker = new ItemStack(Items.SHULKER_BOX);
        CompoundTag blockEntityTag = new CompoundTag();
        blockEntityTag.put("Items", ItemFixtures.items(new ItemStack(Items.DIAMOND)));
        shulker.getOrCreateTag().put("BlockEntityTag", blockEntityTag);

        placeBlockAt(session, chest, shulker);

        assertEquals(OutlineClass.CAPTURED, shulkerOutline(session),
                "the predicted contents mark the placed shulker box captured");
    }

    @Test
    void aBookshelfPlacedWhereTheChunkIsNotWrittenAgainDropsItsInsertedSlots(@TempDir Path temporary)
            throws Exception {
        BlockPos shelf = new BlockPos(9, 64, 4);
        LiveCaptureSession session = session(temporary, DownloadMode.NEW, RecaptureMode.NEARBY);
        freezeChunk(session, new ChunkPos(shelf));
        bookshelfSlots(session).put(shelf.asLong(), 1);

        placeBlockAt(session, shelf, new ItemStack(Items.BOOKSHELF));

        assertFalse(replacedBlockKeys(session).contains(shelf.asLong()),
                "guard: the chunk is already captured and not captured again, so the placement replaced nothing");
        assertFalse(bookshelfSlots(session).containsKey(shelf.asLong()),
                "the slots inserted into the replaced shelf must not count as captured for the one placed over it");
    }

    @Test
    void aChestPlacedWhereTheNearbyChunkIsNotYetWrittenIsReplaced(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary, DownloadMode.NEW, RecaptureMode.NEARBY);

        placeBlockAt(session, chest);

        assertTrue(replacedBlockKeys(session).contains(chest.asLong()),
                "a chunk not yet written captures the new block, so the placement must replace the old one");
    }

    @Test
    void aChestPlacedWhereTheNearbyChunkIsCapturedWithItsFirstWritePendingIsReplaced(@TempDir Path temporary)
            throws Exception {
        ChunkPos pos = new ChunkPos(chest);
        LiveCaptureSession session = session(temporary, DownloadMode.NEW, RecaptureMode.NEARBY);
        captureChunk(session, pos, snapshotWithEmptyChest());
        freezeChunk(session, pos);

        placeBlockAt(session, chest);

        assertTrue(replacedBlockKeys(session).contains(chest.asLong()),
                "with its first write pending the chunk captures again, so the placement must replace the old block");
    }

    @Test
    void aSeededOpenAfterThePlacementLandsOnDiskThoughTheCellWasReplaced(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LevelStorageSource source = new LevelStorageSource(saves, saves.resolve("backups"), DataFixers.getDataFixer());
        ChunkPos pos = new ChunkPos(chest);
        WorldPaths paths = seedEarlierDownload(source, saves, configDirectory, pos);
        LiveCaptureSession resumed = session(configDirectory, DownloadMode.RESUME, RecaptureMode.EVERYWHERE);
        AsyncSaveWriter writer = openResume(resumed, source);
        captureChunk(resumed, pos, snapshotWithEmptyChest());

        placeBlockAt(resumed, chest);
        assertTrue(replacedBlockKeys(resumed).contains(chest.asLong()), "guard: the placement replaced the cell");
        openCell(resumed, chest, "minecraft:emerald");
        resumed.flushBuffer(writer, true, 0, 0, 0);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the flush landed");

        assertEquals(ImmutableList.of("minecraft:emerald"), itemsOnDisk(paths, pos),
                "the capture seeded as an open after the placement lands on the new chest");
    }

    @Test
    void aSeededOpenAfterThePlacementWithRecaptureOffLandsOnTheChestTheChunkHolds(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LevelStorageSource source = new LevelStorageSource(saves, saves.resolve("backups"), DataFixers.getDataFixer());
        ChunkPos pos = new ChunkPos(chest);
        WorldPaths paths = seedEarlierDownload(source, saves, configDirectory, pos);
        LiveCaptureSession resumed = session(configDirectory, DownloadMode.RESUME, RecaptureMode.OFF);
        AsyncSaveWriter writer = openResume(resumed, source);
        captureChunk(resumed, pos, snapshotWithEmptyChest());

        placeBlockAt(resumed, chest);
        openCell(resumed, chest, "minecraft:emerald");
        resumed.flushBuffer(writer, true, 0, 0, 0);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the flush landed");

        assertEquals(ImmutableList.of("minecraft:emerald"), itemsOnDisk(paths, pos),
                "the capture seeded as an open after the placement lands on the chest the chunk's snapshot holds");
    }

    @Test
    void aSeededOpenAfterThePlacementWhereTheChunkIsNotCapturedAgainLandsOnTheChestOnDisk(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LevelStorageSource source = new LevelStorageSource(saves, saves.resolve("backups"), DataFixers.getDataFixer());
        ChunkPos pos = new ChunkPos(chest);
        WorldPaths paths = seedEarlierDownload(source, saves, configDirectory, pos);
        LiveCaptureSession resumed = session(configDirectory, DownloadMode.RESUME, RecaptureMode.NEARBY);
        AsyncSaveWriter writer = openResume(resumed, source);
        captureChunk(resumed, pos, snapshotWithEmptyChest());
        freezeChunk(resumed, pos);
        resumed.flushBuffer(writer, true, 0, 0, 0);
        drain(writer);
        assertEquals(ImmutableList.of("minecraft:diamond"), itemsOnDisk(paths, pos),
                "guard: the chunk is written and frozen");

        placeBlockAt(resumed, chest);
        openCell(resumed, chest, "minecraft:emerald");
        resumed.flushBuffer(writer, true, 0, 0, 0);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the flush landed");

        assertEquals(ImmutableList.of("minecraft:emerald"), itemsOnDisk(paths, pos),
                "the capture seeded as an open after the placement lands on the chest on disk");
    }

    @Test
    void anEmptyShulkerPlacedOverTheSavedOneReadsUnsavedAndIsWrittenWithAnEmptyItemList(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LevelStorageSource source = new LevelStorageSource(saves, saves.resolve("backups"), DataFixers.getDataFixer());
        ChunkPos pos = new ChunkPos(chest);
        CompoundTag saved = blockEntity("minecraft:shulker_box", chest.getX(), chest.getY(), chest.getZ());
        saved.put("Items", ItemFixtures.items("minecraft:diamond"));
        WorldPaths paths = seedEarlierDownload(source, saves, configDirectory, pos, saved);
        LiveCaptureSession resumed = session(configDirectory, DownloadMode.RESUME, RecaptureMode.EVERYWHERE);
        AsyncSaveWriter writer = openResume(resumed, source);
        captureChunk(resumed, pos, SyntheticChunks.withBlockEntityAt(chest,
                Blocks.SHULKER_BOX.defaultBlockState(),
                blockEntity("minecraft:shulker_box", chest.getX(), chest.getY(), chest.getZ())));
        queueResumeScan(resumed, writer, pos);
        assertEquals(OutlineClass.RECOVERED, shulkerOutline(resumed),
                "control: the resume scan marks the saved shulker box recovered");
        CompoundTag blockEntityTag = new CompoundTag();
        blockEntityTag.put("Items", new ListTag());

        placeBlockAt(resumed, chest, shulkerWithBlockEntityTag(blockEntityTag));

        assertEquals(OutlineClass.UNSAVED, shulkerOutline(resumed),
                "an empty shulker box holds nothing the rim could vouch for, so it reads unsaved until opened");
        resumed.flushBuffer(writer, true, 0, 0, 0);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the flush landed");
        assertEquals(new ListTag(), blockEntityOnDisk(paths, pos).get("Items"),
                "the empty prediction writes an empty item list, which the box's own save would leave out");
    }

    @Test
    void anEmptyShulkerWithNoItemListPlacedOverTheSavedOneReadsUnsavedAndIsWrittenWithNoItemList(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LevelStorageSource source = new LevelStorageSource(saves, saves.resolve("backups"), DataFixers.getDataFixer());
        ChunkPos pos = new ChunkPos(chest);
        CompoundTag saved = blockEntity("minecraft:shulker_box", chest.getX(), chest.getY(), chest.getZ());
        saved.put("Items", ItemFixtures.items("minecraft:diamond"));
        WorldPaths paths = seedEarlierDownload(source, saves, configDirectory, pos, saved);
        LiveCaptureSession resumed = session(configDirectory, DownloadMode.RESUME, RecaptureMode.EVERYWHERE);
        AsyncSaveWriter writer = openResume(resumed, source);
        captureChunk(resumed, pos, SyntheticChunks.withBlockEntityAt(chest,
                Blocks.SHULKER_BOX.defaultBlockState(),
                blockEntity("minecraft:shulker_box", chest.getX(), chest.getY(), chest.getZ())));
        queueResumeScan(resumed, writer, pos);
        assertEquals(OutlineClass.RECOVERED, shulkerOutline(resumed),
                "control: the resume scan marks the saved shulker box recovered");

        placeBlockAt(resumed, chest, new ItemStack(Items.SHULKER_BOX));

        assertEquals(OutlineClass.UNSAVED, shulkerOutline(resumed),
                "a box with no item list holds nothing the rim could vouch for, so it reads unsaved until opened");
        resumed.flushBuffer(writer, true, 0, 0, 0);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the flush landed");
        assertNull(blockEntityOnDisk(paths, pos).get("Items"),
                "no prediction was made, so the box writes as its own save leaves it, with no item list");
    }

    @Test
    void aLootTableShulkerPlacedReadsUnsaved(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary, DownloadMode.NEW, RecaptureMode.EVERYWHERE);
        CompoundTag blockEntityTag = new CompoundTag();
        blockEntityTag.putString("LootTable", BuiltInLootTables.SIMPLE_DUNGEON.toString());
        blockEntityTag.putLong("LootTableSeed", 1L);
        blockEntityTag.put("Items", new ListTag());
        ItemStack shulker = shulkerWithBlockEntityTag(blockEntityTag);
        assertEquals(new ListTag(), shulker.getTagElement("BlockEntityTag").get("Items"),
                "guard: the box carries an empty item list beside its loot table");

        placeBlockAt(session, chest, shulker);

        assertEquals(OutlineClass.UNSAVED, shulkerOutline(session),
                "a loot table is not items the box holds, so it reads unsaved until opened");
    }

    @Test
    void aFilledShulkerPlacedWithRecaptureOffReadsUnsaved(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary, DownloadMode.NEW, RecaptureMode.OFF);
        CompoundTag blockEntityTag = new CompoundTag();
        blockEntityTag.put("Items", ItemFixtures.items(new ItemStack(Items.DIAMOND)));

        placeBlockAt(session, chest, shulkerWithBlockEntityTag(blockEntityTag));

        assertEquals(OutlineClass.UNSAVED, shulkerOutline(session),
                "with re-capture off no prediction is made, so the filled box reads unsaved until opened");
    }

    @SuppressWarnings("unchecked")
    private static void stashContainer(LiveCaptureSession session, BlockPos pos, CompoundTag holder)
            throws Exception {
        Field field = LiveCaptureSession.class.getDeclaredField("containerStash");
        field.setAccessible(true);
        ((Map<BlockPos, StashHolder>) field.get(session)).put(pos, StashHolder.of(holder));
    }

    /**
     * Land a placement in {@code pos} through the session's own recognizer rather than seeding its sets, which would
     * leave the lines that fill them unpinned.
     */
    private static void placeBlockAt(LiveCaptureSession session, BlockPos pos) throws Exception {
        placeBlockAt(session, pos, new ItemStack(Items.CHEST));
    }

    private static void placeBlockAt(LiveCaptureSession session, BlockPos pos, ItemStack stack) throws Exception {
        Field field = LiveCaptureSession.class.getDeclaredField("interactionCapture");
        field.setAccessible(true);
        InteractionCapture capture = (InteractionCapture) field.get(session);
        assertNotNull(capture, "the fixture must publish a recognizer, or the placement reaches nothing");
        capture.recordPlaceAt(pos, stack);
    }

    @SuppressWarnings("unchecked")
    private static void openCell(LiveCaptureSession session, BlockPos pos, String... itemIds) throws Exception {
        CompoundTag holder = ItemFixtures.itemsHolder(itemIds);
        holder.putString("wdl_block_entity_id", "minecraft:chest");
        stashContainer(session, pos, holder);
        ((LongSet) state(session, "capturedBlockKeys")).add(pos.asLong());
        ((Long2ObjectMap<String>) state(session, "capturedBlockTypes")).put(pos.asLong(), "minecraft:chest");
    }

    private static void freezeChunk(LiveCaptureSession session, ChunkPos pos) throws Exception {
        ((LongSet) state(session, "allCaptured")).add(pos.toLong());
    }

    private static LongSet replacedBlockKeys(LiveCaptureSession session) throws Exception {
        return (LongSet) state(session, "replacedBlockKeys");
    }

    private static Long2IntMap bookshelfSlots(LiveCaptureSession session) throws Exception {
        return (Long2IntMap) state(session, "bookshelfSlots");
    }

    private static Object state(LiveCaptureSession session, String name) throws Exception {
        Field field = LiveCaptureSession.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(session);
    }

    private OutlineClass chestOutline(LiveCaptureSession session) {
        return OutlineClassifier.classify(new long[] { chest.asLong() }, "minecraft:chest", null, false,
                session.capturedContainers(), session.recoveredCoverage());
    }

    private static ItemStack shulkerWithBlockEntityTag(CompoundTag blockEntityTag) {
        ItemStack shulker = new ItemStack(Items.SHULKER_BOX);
        shulker.getOrCreateTag().put("BlockEntityTag", blockEntityTag);
        return shulker;
    }

    private OutlineClass shulkerOutline(LiveCaptureSession session) {
        return OutlineClassifier.classify(new long[] { chest.asLong() }, "minecraft:shulker_box", null, false,
                session.capturedContainers(), session.recoveredCoverage());
    }

    private WorldPaths seedEarlierDownload(LevelStorageSource source, Path saves, Path configDirectory, ChunkPos pos)
            throws Exception {
        return seedEarlierDownload(source, saves, configDirectory, pos, chestHolding("minecraft:diamond"));
    }

    private WorldPaths seedEarlierDownload(LevelStorageSource source, Path saves, Path configDirectory, ChunkPos pos,
            CompoundTag saved) throws Exception {
        LiveCaptureSession first = session(configDirectory, DownloadMode.NEW, RecaptureMode.EVERYWHERE);
        AsyncSaveWriter firstWriter = first.openWorld(source, saveRoot -> {});
        assertNotNull(firstWriter, "the first download must open its world");
        assertFalse(firstWriter.finish().get(30, TimeUnit.SECONDS).failed(), "the first download drains cleanly");
        WorldPaths paths = new VersionAdapterImpl().worldPaths(saves.resolve("headless"));
        writePrior(paths, pos, saved);
        assertEquals(ImmutableList.of("minecraft:diamond"), itemsOnDisk(paths, pos),
                "guard: the region file standing in for an earlier download holds the container with its contents");
        return paths;
    }

    private static AsyncSaveWriter openResume(LiveCaptureSession resumed, LevelStorageSource source) {
        AsyncSaveWriter writer = resumed.openWorld(source, saveRoot -> {});
        assertNotNull(writer, "the resume must open the same world");
        return writer;
    }

    private static void queueResumeScan(LiveCaptureSession session, AsyncSaveWriter writer, ChunkPos pos)
            throws Exception {
        session.flushBuffer(writer, false, pos.x, pos.z, 0);
        drain(writer);
    }

    private static void drain(AsyncSaveWriter writer) throws Exception {
        CountDownLatch drained = new CountDownLatch(1);
        writer.submit(drained::countDown);
        assertTrue(drained.await(30, TimeUnit.SECONDS), "the writer drained its queue");
    }

    @SuppressWarnings("unchecked")
    private static void stashLectern(LiveCaptureSession session, BlockPos pos, CompoundTag holder)
            throws Exception {
        Field field = LiveCaptureSession.class.getDeclaredField("lecternStash");
        field.setAccessible(true);
        ((Map<BlockPos, StashHolder>) field.get(session)).put(pos, StashHolder.of(holder));
    }

    /**
     * A lectern captured at a cell and then built over keeps its book keyed to that position, and the merge gate
     * compares block-entity types, so a lectern placed there would inherit the book of the one it replaced.
     */
    @Test
    void aPlacementDropsTheLecternCapturedInThatCell(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        stashLectern(session, chest, new CompoundTag());

        placeBlockAt(session, chest);

        assertEquals(0, lecternStashSize(session),
                "the lectern the placement built over no longer describes anything at that cell");
    }

    @SuppressWarnings("unchecked")
    private static int lecternStashSize(LiveCaptureSession session) throws Exception {
        Field field = LiveCaptureSession.class.getDeclaredField("lecternStash");
        field.setAccessible(true);
        return ((Map<BlockPos, StashHolder>) field.get(session)).size();
    }

    /** A captured chunk holding one chest exactly as the client saves it, which is with no contents. */
    private ChunkSnapshotSource snapshotWithEmptyChest() {
        return SyntheticChunks.withBlockEntityAt(chest, Blocks.CHEST.defaultBlockState(),
                blockEntity("minecraft:chest", chest.getX(), chest.getY(), chest.getZ()));
    }

    private CompoundTag chestHolding(String... itemIds) {
        CompoundTag tag = blockEntity("minecraft:chest", chest.getX(), chest.getY(), chest.getZ());
        tag.put("Items", ItemFixtures.items(itemIds));
        return tag;
    }

    private static void writePrior(WorldPaths paths, ChunkPos pos, CompoundTag blockEntity) throws Exception {
        CompoundTag chunk = BlockEntityFixtures.chunkTagWith(blockEntity);
        try (IOWorker storage = regionStorage(paths)) {
            storage.store(pos, chunk).join();
            storage.synchronize().join();
        }
    }

    private List<String> itemsOnDisk(WorldPaths paths, ChunkPos pos) throws Exception {
        List<String> ids = new ArrayList<>();
        CompoundTag written = blockEntityOnDisk(paths, pos);
        if (written.get("Items") instanceof ListTag) {
            ListTag items = (ListTag) written.get("Items");
            for (int i = 0; i < items.size(); i++) {
                ids.add(((CompoundTag) items.get(i)).getString("id"));
            }
        }
        return ids;
    }

    private CompoundTag blockEntityOnDisk(WorldPaths paths, ChunkPos pos) throws Exception {
        try (IOWorker storage = regionStorage(paths)) {
            CompoundTag chunk = Optional.ofNullable(storage.load(pos))
                    .orElseThrow(() -> new AssertionError("chunk not on disk"));
            return findByPos(chunk, chest.getX(), chest.getY(), chest.getZ());
        }
    }

    private static IOWorker regionStorage(WorldPaths paths) {
        return paths.openRegionStorage(DimensionType.OVERWORLD);
    }

    private static LiveCaptureSession session(Path configDirectory) {
        return session(configDirectory, DownloadMode.NEW, RecaptureMode.EVERYWHERE);
    }

    private static LiveCaptureSession session(Path configDirectory, DownloadMode mode, RecaptureMode recapture) {
        Properties properties = new Properties();
        properties.setProperty("captureEntities", "false");
        properties.setProperty("zipOnResume", "false");
        properties.setProperty("recaptureChunks", recapture.name());
        WdlConfig config = WdlConfig.parse(properties);
        return new LiveCaptureSession(new VersionAdapterImpl(), new HeadlessPlatformBridge(configDirectory),
                config, null, DimensionType.OVERWORLD, DimensionType.OVERWORLD,
                new DownloadTarget("headless", null, mode), new SavedChunkIndex(),
                new CoveredChunkIndex(), new SendRangeEstimator(), false, false, BobbyChunkFilter.INACTIVE,
                () -> {});
    }

    private static WorldPaths paths(Path save) throws Exception {
        WorldPaths paths = new VersionAdapterImpl().worldPaths(save);
        Files.createDirectories(paths.regionDirectory(DimensionType.OVERWORLD));
        return paths;
    }

    private static AsyncSaveWriter saveWriter(WorldPaths paths) {
        return new AsyncSaveWriter(
                dimension -> regionStorage(paths),
                () -> {}, () -> {}, (chunksFailed, entityChunksFailed) -> {}, () -> null, new SaveProgress());
    }

    @SuppressWarnings("unchecked")
    private static void captureChunk(LiveCaptureSession session, ChunkPos pos, ChunkSnapshotSource snapshot)
            throws Exception {
        Field field = LiveCaptureSession.class.getDeclaredField("captured");
        field.setAccessible(true);
        ((Map<ChunkPos, ChunkSnapshotSource>) field.get(session)).put(pos, snapshot);
    }
}
