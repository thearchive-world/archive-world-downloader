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
import static world.thearchive.wdl.testsupport.BlockEntityFixtures.findByPosOrNull;

import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LecternBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.storage.IOWorker;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import world.thearchive.wdl.adapter.impl.LecternSinkImpl;
import world.thearchive.wdl.adapter.impl.VersionAdapterImpl;
import world.thearchive.wdl.compat.bobby.BobbyChunkFilter;
import world.thearchive.wdl.core.ChatCopy;
import world.thearchive.wdl.core.CoveredChunkIndex;
import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.OutlineClass;
import world.thearchive.wdl.core.OutlineClassifier;
import world.thearchive.wdl.core.RecaptureMode;
import world.thearchive.wdl.core.SaveProgress;
import world.thearchive.wdl.core.SavedChunkIndex;
import world.thearchive.wdl.core.SendRangeEstimator;
import world.thearchive.wdl.core.ToastCopy;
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
    private static final String KEPT = "an open the save cannot hold must not clear the rim";
    private static final String CLEARED = "an open the save holds clears the rim";
    private static final String ZERO = "an open the save cannot hold is not counted";
    private static final String ONE = "an open the save holds is counted once";
    private static final String PUT = "the open still puts its holder";
    private static final String NOTE_KEY = "wdl.chat.container_not_saved";

    private static RegistryAccess.Frozen registries;

    private final BlockPos chest = new BlockPos(6, 64, 11);
    private final BlockPos beside = chest.east();
    private final BlockPos apart = chest.south();

    @BeforeAll
    static void bootstrapVanilla() {
        registries = TestRegistries.frozen();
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
        assertEquals(List.of("minecraft:diamond"), itemsOnDisk(paths, pos),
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
        assertEquals(List.of(), itemsOnDisk(paths, pos),
                "the block on disk was the one the placement replaced, so nothing of it carries");

        writePrior(paths, pos, chestHolding("minecraft:emerald"));
        captureChunk(session, pos, snapshotWithEmptyChest());
        AsyncSaveWriter second = saveWriter(paths);
        session.flushBuffer(second, true, 0, 0, 0);
        assertFalse(second.finish().get(30, TimeUnit.SECONDS).failed(), "the second flush landed");
        assertEquals(List.of("minecraft:emerald"), itemsOnDisk(paths, pos),
                "and the visit after it carries forward what this download archived for the new block");
    }

    /**
     * The merge cannot tell this case from an ordinary revisit by the fresh side, which holds no item in either; only
     * the positions the flush derives from its own drained holders separate them, so a flush that stopped deriving
     * them, or handed over an empty list, would restore items the player watched leave.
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
        assertEquals(List.of(), itemsOnDisk(paths, pos),
                "the open saw an empty chest, so the flush must leave it empty rather than restore what the "
                        + "earlier write archived there");
    }

    @Test
    void aChestPlacedOverTheSavedOneReadsUnsavedAndIsWrittenEmpty(@TempDir Path saves, @TempDir Path configDirectory)
            throws Exception {
        LevelStorageSource source = LevelStorageSource.createDefault(saves);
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

        assertEquals(List.of(), itemsOnDisk(paths, pos),
                "the new chest is written without the replaced chest's contents");
        assertEquals(OutlineClass.UNSAVED, chestOutline(resumed),
                "a chest placed over a recovered one is saved empty, so its rim must read unsaved");
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the resume drains cleanly");
    }

    @Test
    void aChestPlacedOverTheSavedOneWhereTheChunkIsNotWrittenAgainReadsUnsaved(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LevelStorageSource source = LevelStorageSource.createDefault(saves);
        ChunkPos pos = new ChunkPos(chest);
        WorldPaths paths = seedEarlierDownload(source, saves, configDirectory, pos);
        LiveCaptureSession resumed = session(configDirectory, DownloadMode.RESUME, RecaptureMode.NEARBY);
        AsyncSaveWriter writer = openResume(resumed, source);
        captureChunk(resumed, pos, snapshotWithEmptyChest());
        queueResumeScan(resumed, writer, pos);
        freezeChunk(resumed, pos);
        resumed.flushBuffer(writer, true, 0, 0, 0);
        drain(writer);
        assertEquals(List.of("minecraft:diamond"), itemsOnDisk(paths, pos),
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
        assertEquals(List.of("minecraft:diamond"), itemsOnDisk(paths, pos),
                "a flush after the placement leaves the chest on disk as the earlier write left it");
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the resume drains cleanly");
    }

    @Test
    void aChestPlacedOverTheSavedOneWithRecaptureOffReadsUnsavedAndKeepsItsContents(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LevelStorageSource source = LevelStorageSource.createDefault(saves);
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

        assertEquals(List.of("minecraft:diamond"), itemsOnDisk(paths, pos),
                "with re-capture off nothing is replaced, so the one write carries the saved contents forward");
        assertEquals(OutlineClass.UNSAVED, chestOutline(resumed),
                "a chest placed with re-capture off must still read unsaved");
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the resume drains cleanly");
    }

    @Test
    void aChestPlacedBeforeTheResumeScanLandsReadsUnsaved(@TempDir Path saves, @TempDir Path configDirectory)
            throws Exception {
        LevelStorageSource source = LevelStorageSource.createDefault(saves);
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
        LevelStorageSource source = LevelStorageSource.createDefault(saves);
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

        assertEquals(List.of(), itemsOnDisk(paths, pos),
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

        assertEquals(List.of("minecraft:emerald"), itemsOnDisk(paths, pos),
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

        placeBlockAt(session, shelf, new ItemStack(Items.CHISELED_BOOKSHELF));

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
    void anOpenAfterThePlacementLandsOnDiskThoughTheCellWasReplaced(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LevelStorageSource source = LevelStorageSource.createDefault(saves);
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

        assertEquals(List.of("minecraft:emerald"), itemsOnDisk(paths, pos),
                "the open after the placement lands on the new chest");
    }

    @Test
    void anOpenAfterThePlacementWithRecaptureOffLandsOnTheChestTheChunkHolds(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LevelStorageSource source = LevelStorageSource.createDefault(saves);
        ChunkPos pos = new ChunkPos(chest);
        WorldPaths paths = seedEarlierDownload(source, saves, configDirectory, pos);
        LiveCaptureSession resumed = session(configDirectory, DownloadMode.RESUME, RecaptureMode.OFF);
        AsyncSaveWriter writer = openResume(resumed, source);
        captureChunk(resumed, pos, snapshotWithEmptyChest());

        placeBlockAt(resumed, chest);
        openCell(resumed, chest, "minecraft:emerald");
        resumed.flushBuffer(writer, true, 0, 0, 0);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the flush landed");

        assertEquals(List.of("minecraft:emerald"), itemsOnDisk(paths, pos),
                "the open after the placement lands on the chest the chunk's snapshot holds");
    }

    @Test
    void aSameKindChestPlacedInTheFrozenChunkAndOpenedIsCapturedCountedAndLandsOnDisk(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LevelStorageSource source = LevelStorageSource.createDefault(saves);
        ChunkPos pos = new ChunkPos(chest);
        WorldPaths paths = seedEarlierDownload(source, saves, configDirectory, pos);
        LiveCaptureSession resumed = session(configDirectory, DownloadMode.RESUME, RecaptureMode.NEARBY);
        AsyncSaveWriter writer = openResume(resumed, source);
        captureChunk(resumed, pos, snapshotWithEmptyChest());
        freezeChunk(resumed, pos);
        resumed.flushBuffer(writer, true, 0, 0, 0);
        drain(writer);
        assertEquals(List.of("minecraft:diamond"), itemsOnDisk(paths, pos), "guard: the chunk is written and frozen");

        placeBlockAt(resumed, chest);
        openCell(resumed, chest, "minecraft:emerald");
        assertEquals(OutlineClass.CAPTURED, chestOutline(resumed), CLEARED);
        assertEquals(1, containers(resumed), ONE);
        resumed.flushBuffer(writer, true, 0, 0, 0);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the flush landed");

        assertEquals(List.of("minecraft:emerald"), itemsOnDisk(paths, pos),
                "the open after the placement lands on the chest on disk");
    }

    @Test
    void anEmptyShulkerPlacedOverTheSavedOneReadsUnsavedAndIsWrittenWithAnEmptyItemList(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LevelStorageSource source = LevelStorageSource.createDefault(saves);
        ChunkPos pos = new ChunkPos(chest);
        CompoundTag saved = blockEntity("minecraft:shulker_box", chest.getX(), chest.getY(), chest.getZ());
        saved.put("Items", ItemFixtures.items("minecraft:diamond"));
        WorldPaths paths = seedEarlierDownload(source, saves, configDirectory, pos, saved);
        LiveCaptureSession resumed = session(configDirectory, DownloadMode.RESUME, RecaptureMode.EVERYWHERE);
        AsyncSaveWriter writer = openResume(resumed, source);
        captureChunk(resumed, pos, SyntheticChunks.withBlockEntityAt(registries, chest,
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
        LevelStorageSource source = LevelStorageSource.createDefault(saves);
        ChunkPos pos = new ChunkPos(chest);
        CompoundTag saved = blockEntity("minecraft:shulker_box", chest.getX(), chest.getY(), chest.getZ());
        saved.put("Items", ItemFixtures.items("minecraft:diamond"));
        WorldPaths paths = seedEarlierDownload(source, saves, configDirectory, pos, saved);
        LiveCaptureSession resumed = session(configDirectory, DownloadMode.RESUME, RecaptureMode.EVERYWHERE);
        AsyncSaveWriter writer = openResume(resumed, source);
        captureChunk(resumed, pos, SyntheticChunks.withBlockEntityAt(registries, chest,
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

    @Test
    void aChestPlacedIntoAnEmptyCellWithRecaptureOffKeepsItsRimAndIsNotCounted(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        ChunkPos pos = new ChunkPos(chest);
        LiveCaptureSession session = session(configDirectory, DownloadMode.NEW, RecaptureMode.OFF);
        WorldPaths paths = paths(saves.resolve("save"));
        bufferChunk(session, pos, snapshotWithoutBlockEntities());
        placeBlockAt(session, chest);
        assertEquals(OutlineClass.UNSAVED, chestOutline(session),
                "guard: the placed chest reads unsaved before the open");

        openCell(session, chest, "minecraft:emerald");

        assertEquals(OutlineClass.UNSAVED, chestOutline(session), KEPT);
        assertEquals(List.of("minecraft:emerald"), stashedItems(session, "containerStash", chest), PUT);
        assertEquals(0, containers(session), ZERO);
        AsyncSaveWriter writer = saveWriter(paths);
        session.flushBuffer(writer, true, 0, 0, 0);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the flush landed");
        assertNull(findByPosOrNull(chunkOnDisk(paths, pos), chest.getX(), chest.getY(), chest.getZ()),
                "guard: the chunk is on disk with no block entity at the cell");
        openCell(session, chest, "minecraft:diamond");
        assertEquals(OutlineClass.UNSAVED, chestOutline(session),
                "a re-open once the chunk is written still keeps the rim");
        assertFalse(session.isPartialSave(0, 0), "these opens do not make the download incomplete");
    }

    @Test
    void aChestPlacedIntoAnEmptyCellOfTheWrittenChunkWithRecaptureOffKeepsItsRim(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        assertAnEmptyCellOfTheWrittenChunkKeepsItsRim(saves, configDirectory, RecaptureMode.OFF);
    }

    @Test
    void aChestPlacedIntoAnEmptyCellOfTheFrozenNearbyChunkKeepsItsRim(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        assertAnEmptyCellOfTheWrittenChunkKeepsItsRim(saves, configDirectory, RecaptureMode.NEARBY);
    }

    private void assertAnEmptyCellOfTheWrittenChunkKeepsItsRim(Path saves, Path configDirectory,
            RecaptureMode recapture) throws Exception {
        LiveCaptureSession session = session(configDirectory, DownloadMode.NEW, recapture);
        AsyncSaveWriter writer = saveWriter(paths(saves.resolve("save")));
        writeChunk(session, writer, new ChunkPos(chest), snapshotWithoutBlockEntities());
        placeBlockAt(session, chest);
        assertEquals(OutlineClass.UNSAVED, chestOutline(session),
                "guard: the placed chest reads unsaved before the open");

        openCell(session, chest, "minecraft:emerald");

        assertEquals(OutlineClass.UNSAVED, chestOutline(session), KEPT);
        assertEquals(0, containers(session), ZERO);
        openCell(session, chest, "minecraft:diamond");
        assertEquals(OutlineClass.UNSAVED, chestOutline(session), "a re-open still keeps the rim");
    }

    @Test
    void anOpenWhereTheChunkIsNotYetCapturedWithRecaptureOffIsCapturedAndCounted(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        ChunkPos pos = new ChunkPos(chest);
        LiveCaptureSession session = session(configDirectory, DownloadMode.NEW, RecaptureMode.OFF);
        WorldPaths paths = paths(saves.resolve("save"));
        placeBlockAt(session, chest);

        openCell(session, chest, "minecraft:emerald");

        assertEquals(OutlineClass.CAPTURED, chestOutline(session), CLEARED);
        assertEquals(1, containers(session), ONE);
        bufferChunk(session, pos, snapshotWithEmptyChest());
        AsyncSaveWriter writer = saveWriter(paths);
        session.flushBuffer(writer, true, 0, 0, 0);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the flush landed");
        assertEquals(List.of("minecraft:emerald"), itemsOnDisk(paths, pos),
                "the first capture after the open lands its items");
    }

    @Test
    void anOpenInTheWrittenChunkWithRecaptureEverywhereIsCapturedAndCountedAndLeavesNoRecord(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LiveCaptureSession session = session(configDirectory, DownloadMode.NEW, RecaptureMode.EVERYWHERE);
        AsyncSaveWriter writer = saveWriter(paths(saves.resolve("save")));
        writeChunk(session, writer, new ChunkPos(chest), snapshotWithEmptyChest());
        assertEquals(Map.of(), writtenRecord(session), "the record is skipped under Everywhere");

        openCell(session, chest, "minecraft:emerald");

        assertEquals(OutlineClass.CAPTURED, chestOutline(session), CLEARED);
        assertEquals(1, containers(session), ONE);
    }

    @Test
    void aChestPlacedIntoAnEmptyCellOfTheBufferedChunkWithRecaptureEverywhereIsCapturedAndCounted(
            @TempDir Path saves, @TempDir Path configDirectory) throws Exception {
        LiveCaptureSession session = session(configDirectory, DownloadMode.NEW, RecaptureMode.EVERYWHERE);
        bufferChunk(session, new ChunkPos(chest), snapshotWithoutBlockEntities());
        placeBlockAt(session, chest);

        openCell(session, chest, "minecraft:emerald");

        assertEquals(OutlineClass.CAPTURED, chestOutline(session), CLEARED);
        assertEquals(1, containers(session), ONE);
    }

    @Test
    void aContainerOfAnotherKindPlacedOverAnOpenedChestWithRecaptureOffLeavesTheChestItsOpenTimeItems(
            @TempDir Path saves, @TempDir Path configDirectory) throws Exception {
        ChunkPos pos = new ChunkPos(chest);
        LiveCaptureSession session = session(configDirectory, DownloadMode.NEW, RecaptureMode.OFF);
        WorldPaths paths = paths(saves.resolve("save"));
        bufferChunk(session, pos, snapshotWithEmptyChest());
        openCell(session, chest, "minecraft:emerald");
        placeBlockAt(session, chest, new ItemStack(Items.BARREL));

        openBlock(session, "containerStash", chest, "minecraft:barrel", "b:" + chest.asLong(), "minecraft:diamond");

        assertEquals(OutlineClass.UNSAVED, outlineOf(session, "minecraft:barrel", chest), KEPT);
        AsyncSaveWriter writer = saveWriter(paths);
        session.flushBuffer(writer, true, 0, 0, 0);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the flush landed");
        assertEquals(List.of("minecraft:emerald"), itemsOnDisk(paths, pos),
                "the chest keeps the items its own open captured");
    }

    @Test
    void aContainerOfAnotherKindPlacedOverAnOpenedChestInTheFrozenNearbyChunkLeavesTheChestItsOpenTimeItems(
            @TempDir Path saves, @TempDir Path configDirectory) throws Exception {
        ChunkPos pos = new ChunkPos(chest);
        LiveCaptureSession session = session(configDirectory, DownloadMode.NEW, RecaptureMode.NEARBY);
        WorldPaths paths = paths(saves.resolve("save"));
        AsyncSaveWriter writer = saveWriter(paths);
        writeChunk(session, writer, pos, snapshotWithEmptyChest());
        openCell(session, chest, "minecraft:emerald");
        placeBlockAt(session, chest, new ItemStack(Items.BARREL));

        openBlock(session, "containerStash", chest, "minecraft:barrel", "b:" + chest.asLong(), "minecraft:diamond");

        assertEquals(OutlineClass.UNSAVED, outlineOf(session, "minecraft:barrel", chest), KEPT);
        session.flushBuffer(writer, true, 0, 0, 0);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the flush landed");
        assertEquals(List.of("minecraft:emerald"), itemsOnDisk(paths, pos),
                "the chest keeps the items its own open captured");
    }

    @Test
    void aNonLandingOpenStillPutsItsHolderAndTheNextStashReplacesIt(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LiveCaptureSession session = session(configDirectory, DownloadMode.NEW, RecaptureMode.OFF);
        bufferChunk(session, new ChunkPos(chest), snapshotWithoutBlockEntities());
        placeBlockAt(session, chest);
        openCell(session, chest, "minecraft:emerald");

        openCell(session, chest, "minecraft:diamond");

        assertEquals(List.of("minecraft:diamond"), stashedItems(session, "containerStash", chest),
                "a second stash of the open replaces the first");
        AsyncSaveWriter writer = saveWriter(paths(saves.resolve("save")));
        session.flushBuffer(writer, true, 0, 0, 0);
        drain(writer);
        assertNull(stashedItems(session, "containerStash", chest), "guard: the flush drains the held capture");
    }

    @Test
    void aHeldCaptureWithNoRecordedTypeIsReplacedByTheNonLandingOpen(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LiveCaptureSession session = session(configDirectory, DownloadMode.NEW, RecaptureMode.OFF);
        bufferChunk(session, new ChunkPos(chest), snapshotWithoutBlockEntities());
        stashContainer(session, chest, ItemFixtures.itemsHolder("minecraft:emerald"));
        placeBlockAt(session, chest);

        openCell(session, chest, "minecraft:diamond");

        assertEquals(List.of("minecraft:diamond"), stashedItems(session, "containerStash", chest),
                "a held capture with no recorded type is replaced");
    }

    @Test
    void anUntypedNonLandingOpenReplacesTheHeldCaptureOfAnotherKind(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LiveCaptureSession session = session(configDirectory, DownloadMode.NEW, RecaptureMode.NEARBY);
        AsyncSaveWriter writer = saveWriter(paths(saves.resolve("save")));
        writeChunk(session, writer, new ChunkPos(chest), snapshotWithEmptyChest());
        StashHolder heldFurnace = StashHolder.of(ItemFixtures.itemsHolder("minecraft:emerald"), "minecraft:furnace");
        stash(session, "containerStash").put(apart, heldFurnace);

        openBlock(session, "containerStash", apart, null, "b:" + apart.asLong(), "minecraft:diamond");

        assertEquals(0, containers(session), ZERO);
        assertEquals(List.of("minecraft:diamond"), stashedItems(session, "containerStash", apart),
                "an open with no live type replaces the held capture of another kind");
    }

    @Test
    void aContainerOfAnotherKindOpenedOverTheChestOfTheWrittenChunkKeepsItsRim(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LiveCaptureSession session = session(configDirectory, DownloadMode.NEW, RecaptureMode.NEARBY);
        AsyncSaveWriter writer = saveWriter(paths(saves.resolve("save")));
        writeChunk(session, writer, new ChunkPos(chest), snapshotWithEmptyChest());
        placeBlockAt(session, chest, new ItemStack(Items.FURNACE));

        openBlock(session, "containerStash", chest, "minecraft:furnace", "b:" + chest.asLong(), "minecraft:coal");

        assertEquals(OutlineClass.UNSAVED, outlineOf(session, "minecraft:furnace", chest), KEPT);
        assertEquals(0, containers(session), ZERO);
    }

    @Test
    void aCrafterOpenedOverTheChestOfTheWrittenChunkKeepsItsRim(@TempDir Path saves, @TempDir Path configDirectory)
            throws Exception {
        LiveCaptureSession session = session(configDirectory, DownloadMode.NEW, RecaptureMode.NEARBY);
        AsyncSaveWriter writer = saveWriter(paths(saves.resolve("save")));
        writeChunk(session, writer, new ChunkPos(chest), snapshotWithEmptyChest());
        placeBlockAt(session, chest, new ItemStack(Items.CRAFTER));

        openBlock(session, "containerStash", chest, "minecraft:crafter", "b:" + chest.asLong(), "minecraft:dirt");

        assertEquals(OutlineClass.UNSAVED, outlineOf(session, "minecraft:crafter", chest), KEPT);
        assertEquals(0, containers(session), ZERO);
    }

    @Test
    void aChestOpenedOverTheChestOfTheWrittenChunkIsCapturedAndCounted(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LiveCaptureSession session = session(configDirectory, DownloadMode.NEW, RecaptureMode.NEARBY);
        AsyncSaveWriter writer = saveWriter(paths(saves.resolve("save")));
        writeChunk(session, writer, new ChunkPos(chest), snapshotWithEmptyChest());

        openCell(session, chest, "minecraft:emerald");

        assertEquals(OutlineClass.CAPTURED, chestOutline(session), CLEARED);
        assertEquals(1, containers(session), ONE);
    }

    @Test
    void anUntypedOpenOverTheChestOfTheWrittenChunkIsCapturedAndCounted(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LiveCaptureSession session = session(configDirectory, DownloadMode.NEW, RecaptureMode.NEARBY);
        AsyncSaveWriter writer = saveWriter(paths(saves.resolve("save")));
        writeChunk(session, writer, new ChunkPos(chest), snapshotWithEmptyChest());

        openBlock(session, "containerStash", chest, null, "b:" + chest.asLong(), "minecraft:emerald");

        assertEquals(OutlineClass.CAPTURED, chestOutline(session), CLEARED);
        assertEquals(1, containers(session), ONE);
    }

    @Test
    void aChestPlacedBesideTheSavedChestOfTheFrozenChunkKeepsThePairRedAndCountsItOnce(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        ChunkPos pos = new ChunkPos(chest);
        LiveCaptureSession session = session(configDirectory, DownloadMode.NEW, RecaptureMode.NEARBY);
        WorldPaths paths = paths(saves.resolve("save"));
        AsyncSaveWriter writer = saveWriter(paths);
        writeChunk(session, writer, pos, snapshotWithEmptyChest());
        placeBlockAt(session, beside);
        String pairKey = "d:" + beside.asLong();

        openBlock(session, "containerStash", chest, "minecraft:chest", pairKey, "minecraft:emerald");
        openBlock(session, "containerStash", beside, "minecraft:chest", pairKey, "minecraft:diamond");

        assertEquals(OutlineClass.UNSAVED, outlineOf(session, "minecraft:chest", chest, beside),
                "a pair with a half the save cannot hold keeps its rim");
        assertEquals(1, containers(session), "the pair is counted once, from its saved half");
        assertEquals(OutlineClass.CAPTURED, outlineOf(session, "minecraft:chest", chest),
                "with the placed half broken, the saved chest reads saved");
        session.flushBuffer(writer, true, 0, 0, 0);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the flush landed");
        assertEquals(List.of("minecraft:emerald"), itemsOnDisk(paths, pos), "the saved half's items reach the disk");
    }

    @Test
    void aDoubleChestPlacedWholeInTheWrittenChunkKeepsItsRimAndIsNotCounted(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LiveCaptureSession session = session(configDirectory, DownloadMode.NEW, RecaptureMode.OFF);
        AsyncSaveWriter writer = saveWriter(paths(saves.resolve("save")));
        writeChunk(session, writer, new ChunkPos(chest), snapshotWithoutBlockEntities());
        placeBlockAt(session, chest);
        placeBlockAt(session, beside);
        String pairKey = "d:" + beside.asLong();

        openBlock(session, "containerStash", chest, "minecraft:chest", pairKey, "minecraft:emerald");
        openBlock(session, "containerStash", beside, "minecraft:chest", pairKey, "minecraft:diamond");

        assertEquals(OutlineClass.UNSAVED, outlineOf(session, "minecraft:chest", chest, beside), KEPT);
        assertEquals(0, containers(session), ZERO);
        assertEquals(List.of(List.of("minecraft:emerald"), List.of("minecraft:diamond")),
                Arrays.asList(stashedItems(session, "containerStash", chest),
                        stashedItems(session, "containerStash", beside)),
                PUT);
    }

    @Test
    void aChestAnotherPlayerJoinedToTheSavedOneReadsUnsavedOnEveryResume(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LevelStorageSource source = LevelStorageSource.createDefault(saves);
        ChunkPos pos = new ChunkPos(chest);
        WorldPaths paths = seedEarlierDownload(source, saves, configDirectory, pos);

        LiveCaptureSession first = session(configDirectory, DownloadMode.RESUME, RecaptureMode.EVERYWHERE);
        AsyncSaveWriter firstWriter = openResume(first, source);
        captureChunk(first, pos, snapshotWith(emptyChestAt(chest), emptyChestAt(beside)));
        queueResumeScan(first, firstWriter, pos);
        assertEquals(OutlineClass.UNSAVED, pairOutline(first), "the half nobody opened keeps the pair unsaved");
        first.flushBuffer(firstWriter, true, 0, 0, 0);
        drain(firstWriter);
        assertFalse(firstWriter.finish().get(30, TimeUnit.SECONDS).failed(), "the first resume drains cleanly");
        assertEquals(List.of("minecraft:diamond"), itemsOnDisk(paths, pos), "guard: the diamond is carried forward");
        assertTrue(savedWithEmptyItemList(paths, beside), "guard: the joined half is written as the client saw it");

        LiveCaptureSession second = session(configDirectory, DownloadMode.RESUME, RecaptureMode.EVERYWHERE);
        AsyncSaveWriter secondWriter = openResume(second, source);
        captureChunk(second, pos, snapshotWith(emptyChestAt(chest), emptyChestAt(beside)));
        queueResumeScan(second, secondWriter, pos);
        assertEquals(OutlineClass.UNSAVED, pairOutline(second),
                "the joined half the first resume wrote is on disk but was never opened");
        assertFalse(secondWriter.finish().get(30, TimeUnit.SECONDS).failed(), "the second resume drains cleanly");
    }

    @Test
    void aDoubleChestOpenedWithOneHalfEmptyReadsRecoveredOnEveryResume(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LevelStorageSource source = LevelStorageSource.createDefault(saves);
        ChunkPos pos = new ChunkPos(chest);
        String pairKey = "d:" + beside.asLong();
        WorldPaths paths = earlierDownload(source, saves, configDirectory,
                snapshotWith(emptyChestAt(chest), emptyChestAt(beside)), opened -> {
                    openBlock(opened, "containerStash", chest, "minecraft:chest", pairKey, "minecraft:diamond");
                    openBlock(opened, "containerStash", beside, "minecraft:chest", pairKey);
                });
        assertTrue(savedWithoutItemList(paths, beside), "guard: the empty half is saved without its item list");

        LiveCaptureSession first = session(configDirectory, DownloadMode.RESUME, RecaptureMode.EVERYWHERE);
        AsyncSaveWriter firstWriter = openResume(first, source);
        captureChunk(first, pos,
                snapshotWith(emptyChestAt(chest), emptyChestAt(beside), blockEntityAt(apart, "minecraft:furnace")));
        queueResumeScan(first, firstWriter, pos);
        assertEquals(OutlineClass.RECOVERED, pairOutline(first), "the pair was opened by the earlier download");
        first.flushBuffer(firstWriter, true, 0, 0, 0);
        drain(firstWriter);
        assertFalse(firstWriter.finish().get(30, TimeUnit.SECONDS).failed(), "the first resume drains cleanly");
        assertNotNull(findByPosOrNull(chunkOnDisk(paths, pos), apart.getX(), apart.getY(), apart.getZ()),
                "guard: the first resume wrote the chunk again");
        assertTrue(savedWithoutItemList(paths, beside), "the empty half stays saved without its item list");

        LiveCaptureSession second = session(configDirectory, DownloadMode.RESUME, RecaptureMode.EVERYWHERE);
        AsyncSaveWriter secondWriter = openResume(second, source);
        captureChunk(second, pos, snapshotWith(emptyChestAt(chest), emptyChestAt(beside)));
        queueResumeScan(second, secondWriter, pos);
        assertEquals(OutlineClass.RECOVERED, pairOutline(second), "the pair still reads saved on the second resume");
        assertFalse(secondWriter.finish().get(30, TimeUnit.SECONDS).failed(), "the second resume drains cleanly");
    }

    @Test
    void aChestOpenedAndFoundEmptyReadsRecoveredOnTheResume(@TempDir Path saves, @TempDir Path configDirectory)
            throws Exception {
        LevelStorageSource source = LevelStorageSource.createDefault(saves);
        ChunkPos pos = new ChunkPos(chest);
        earlierDownload(source, saves, configDirectory, snapshotWith(emptyChestAt(chest), emptyChestAt(apart)),
                opened -> openCell(opened, chest));

        LiveCaptureSession resumed = session(configDirectory, DownloadMode.RESUME, RecaptureMode.EVERYWHERE);
        AsyncSaveWriter writer = openResume(resumed, source);
        captureChunk(resumed, pos, snapshotWith(emptyChestAt(chest), emptyChestAt(apart)));
        queueResumeScan(resumed, writer, pos);

        assertEquals(OutlineClass.RECOVERED, chestOutline(resumed), "the chest opened and found empty reads saved");
        assertEquals(OutlineClass.UNSAVED, outlineOf(resumed, "minecraft:chest", apart),
                "control: the chest the earlier download never opened reads unsaved");
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the resume drains cleanly");
    }

    @Test
    void aChestPlacedBesideTheSavedOneAndNeverOpenedReadsUnsavedOnTheNextResume(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LevelStorageSource source = LevelStorageSource.createDefault(saves);
        ChunkPos pos = new ChunkPos(chest);
        WorldPaths paths = seedEarlierDownload(source, saves, configDirectory, pos);

        LiveCaptureSession first = session(configDirectory, DownloadMode.RESUME, RecaptureMode.EVERYWHERE);
        AsyncSaveWriter firstWriter = openResume(first, source);
        captureChunk(first, pos, snapshotWith(emptyChestAt(chest), emptyChestAt(beside)));
        placeBlockAt(first, beside);
        first.flushBuffer(firstWriter, true, 0, 0, 0);
        drain(firstWriter);
        assertFalse(firstWriter.finish().get(30, TimeUnit.SECONDS).failed(), "the first resume drains cleanly");
        assertTrue(savedWithEmptyItemList(paths, beside), "guard: the placed half is written as the client saw it");

        LiveCaptureSession second = session(configDirectory, DownloadMode.RESUME, RecaptureMode.EVERYWHERE);
        AsyncSaveWriter secondWriter = openResume(second, source);
        captureChunk(second, pos, snapshotWith(emptyChestAt(chest), emptyChestAt(beside)));
        queueResumeScan(second, secondWriter, pos);
        assertEquals(OutlineClass.UNSAVED, pairOutline(second), "the placed half was never opened");
        assertFalse(secondWriter.finish().get(30, TimeUnit.SECONDS).failed(), "the second resume drains cleanly");
    }

    @Test
    void anEmptyOpenInTheWrittenChunkLeavesTheChestOnDiskSeenEmpty(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LiveCaptureSession session = session(configDirectory, DownloadMode.NEW, RecaptureMode.NEARBY);
        WorldPaths paths = paths(saves.resolve("save"));
        AsyncSaveWriter writer = saveWriter(paths);
        writeChunk(session, writer, new ChunkPos(chest), snapshotWithEmptyChest());

        openCell(session, chest);
        session.flushBuffer(writer, true, 0, 0, 0);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the final flush landed");

        assertTrue(savedWithoutItemList(paths, chest), "the chest opened empty is saved without its item list");
    }

    @Test
    void aHalfEmptyPairFromAnEarlierVersionReadsUnsavedUntilOpenedOnce(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LevelStorageSource source = LevelStorageSource.createDefault(saves);
        ChunkPos pos = new ChunkPos(chest);
        WorldPaths paths = finishFirstDownload(source, saves, configDirectory);
        // An earlier version saved the empty half it opened with an empty item list.
        writeRegionChunk(paths, pos, BlockEntityFixtures.chunkTagWith(chestHolding("minecraft:diamond"),
                emptyChestAt(beside)));

        LiveCaptureSession first = session(configDirectory, DownloadMode.RESUME, RecaptureMode.EVERYWHERE);
        AsyncSaveWriter firstWriter = openResume(first, source);
        captureChunk(first, pos, snapshotWith(emptyChestAt(chest), emptyChestAt(beside)));
        queueResumeScan(first, firstWriter, pos);
        assertEquals(OutlineClass.UNSAVED, pairOutline(first), "nothing says who wrote the empty half's list");
        String pairKey = "d:" + beside.asLong();
        openBlock(first, "containerStash", chest, "minecraft:chest", pairKey, "minecraft:diamond");
        openBlock(first, "containerStash", beside, "minecraft:chest", pairKey);
        first.flushBuffer(firstWriter, true, 0, 0, 0);
        assertFalse(firstWriter.finish().get(30, TimeUnit.SECONDS).failed(), "the first resume drains cleanly");

        LiveCaptureSession second = session(configDirectory, DownloadMode.RESUME, RecaptureMode.EVERYWHERE);
        AsyncSaveWriter secondWriter = openResume(second, source);
        captureChunk(second, pos, snapshotWith(emptyChestAt(chest), emptyChestAt(beside)));
        queueResumeScan(second, secondWriter, pos);
        assertEquals(OutlineClass.RECOVERED, pairOutline(second), "one open of the pair settles it for good");
        assertFalse(secondWriter.finish().get(30, TimeUnit.SECONDS).failed(), "the second resume drains cleanly");
    }

    @Test
    void aSeenEmptyChestOpenedAgainWithItemsIsSavedWithThem(@TempDir Path saves, @TempDir Path configDirectory)
            throws Exception {
        LevelStorageSource source = LevelStorageSource.createDefault(saves);
        ChunkPos pos = new ChunkPos(chest);
        WorldPaths paths = earlierDownload(source, saves, configDirectory, snapshotWithEmptyChest(),
                opened -> openCell(opened, chest));
        assertTrue(savedWithoutItemList(paths, chest), "guard: the chest is saved without its item list");

        LiveCaptureSession resumed = session(configDirectory, DownloadMode.RESUME, RecaptureMode.EVERYWHERE);
        AsyncSaveWriter writer = openResume(resumed, source);
        captureChunk(resumed, pos, snapshotWithEmptyChest());
        openCell(resumed, chest, "minecraft:emerald");
        resumed.flushBuffer(writer, true, 0, 0, 0);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the resume drains cleanly");

        assertEquals(List.of("minecraft:emerald"), itemsOnDisk(paths, pos),
                "the chest another player filled since is saved with what the open saw");
    }

    @Test
    void aSeenEmptyChestSurvivesTheResumeWithContainerCaptureOff(@TempDir Path saves, @TempDir Path configDirectory)
            throws Exception {
        LevelStorageSource source = LevelStorageSource.createDefault(saves);
        ChunkPos pos = new ChunkPos(chest);
        WorldPaths paths = earlierDownload(source, saves, configDirectory, snapshotWithEmptyChest(),
                opened -> openCell(opened, chest));

        LiveCaptureSession resumed = session(DownloadMode.RESUME, RecaptureMode.EVERYWHERE,
                new HeadlessPlatformBridge(configDirectory), "captureContainers=false");
        AsyncSaveWriter writer = openResume(resumed, source);
        captureChunk(resumed, pos, snapshotWith(emptyChestAt(chest), blockEntityAt(apart, "minecraft:furnace")));
        resumed.flushBuffer(writer, true, 0, 0, 0);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the resume drains cleanly");

        assertNotNull(findByPosOrNull(chunkOnDisk(paths, pos), apart.getX(), apart.getY(), apart.getZ()),
                "guard: the resume wrote the chunk again");
        assertTrue(savedWithoutItemList(paths, chest), "the chest stays saved without its item list");
    }

    @Test
    void aPairWithOneHalfTheOpenCannotSaveKeepsItsRimAfterTheOpen(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LiveCaptureSession session = session(configDirectory, DownloadMode.NEW, RecaptureMode.NEARBY);
        AsyncSaveWriter writer = saveWriter(paths(saves.resolve("save")));
        writeChunk(session, writer, new ChunkPos(chest), snapshotWithEmptyChest());
        String pairKey = "d:" + beside.asLong();

        openBlock(session, "containerStash", chest, "minecraft:chest", pairKey, "minecraft:emerald");
        openBlock(session, "containerStash", beside, "minecraft:chest", pairKey, "minecraft:diamond");

        assertEquals(OutlineClass.UNSAVED, pairOutline(session), "the half the save cannot hold keeps the pair's rim");
        assertEquals(OutlineClass.CAPTURED, chestOutline(session), "the half the written chunk holds is saved");
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the download drains cleanly");
    }

    @Test
    void aCrafterOpenedOverTheSnapshotCrafterWithRecaptureOffIsCaptured(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LiveCaptureSession session = session(configDirectory, DownloadMode.NEW, RecaptureMode.OFF);
        bufferChunk(session, new ChunkPos(chest), snapshotWithBlockEntity(chest,
                Blocks.CRAFTER.defaultBlockState(), blockEntityAtChest("minecraft:crafter")));

        openBlock(session, "containerStash", chest, "minecraft:crafter", "b:" + chest.asLong(), "minecraft:dirt");

        assertEquals(OutlineClass.CAPTURED, outlineOf(session, "minecraft:crafter", chest), CLEARED);
        assertEquals(1, containers(session), ONE);
    }

    @Test
    void aCrafterOpenedOverTheSnapshotChestWithRecaptureOffKeepsItsRim(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LiveCaptureSession session = session(configDirectory, DownloadMode.NEW, RecaptureMode.OFF);
        bufferChunk(session, new ChunkPos(chest), snapshotWithEmptyChest());

        openBlock(session, "containerStash", chest, "minecraft:crafter", "b:" + chest.asLong(), "minecraft:dirt");

        assertEquals(OutlineClass.UNSAVED, outlineOf(session, "minecraft:crafter", chest), KEPT);
        assertEquals(0, containers(session), ZERO);
    }

    @Test
    void aLecternGivenItsBookInTheBufferedChunkWithRecaptureOffKeepsItsRimAndItsBookIsWritten(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        ChunkPos pos = new ChunkPos(chest);
        LiveCaptureSession session = session(configDirectory, DownloadMode.NEW, RecaptureMode.OFF);
        WorldPaths paths = paths(saves.resolve("save"));
        bufferChunk(session, pos, snapshotWithLectern(false));

        openLectern(session, chest);

        assertEquals(OutlineClass.UNSAVED, outlineOf(session, "minecraft:lectern", chest),
                "a lectern whose copy shows no book keeps its rim");
        assertEquals(0, containers(session), ZERO);
        AsyncSaveWriter writer = saveWriter(paths);
        session.flushBuffer(writer, true, 0, 0, 0);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the flush landed");
        CompoundTag lectern = findByPosOrNull(chunkOnDisk(paths, pos), chest.getX(), chest.getY(), chest.getZ());
        assertTrue(lectern != null && lectern.contains("Book"), "the book's data is still written");
    }

    @Test
    void aLecternWhoseCopyHasItsBookInTheBufferedChunkWithRecaptureOffIsCaptured(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LiveCaptureSession session = session(configDirectory, DownloadMode.NEW, RecaptureMode.OFF);
        bufferChunk(session, new ChunkPos(chest), snapshotWithLectern(true));

        openLectern(session, chest);

        assertEquals(OutlineClass.CAPTURED, outlineOf(session, "minecraft:lectern", chest), CLEARED);
        assertEquals(1, containers(session), ONE);
    }

    @Test
    void aLecternGivenItsBookInTheWrittenChunkKeepsItsRimAndItsBookIsWritten(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        ChunkPos pos = new ChunkPos(chest);
        LiveCaptureSession session = session(configDirectory, DownloadMode.NEW, RecaptureMode.NEARBY);
        WorldPaths paths = paths(saves.resolve("save"));
        AsyncSaveWriter writer = saveWriter(paths);
        writeChunk(session, writer, pos, snapshotWithLectern(false));

        openLectern(session, chest);

        assertEquals(OutlineClass.UNSAVED, outlineOf(session, "minecraft:lectern", chest),
                "a lectern whose copy shows no book keeps its rim");
        assertEquals(0, containers(session), ZERO);
        session.flushBuffer(writer, true, 0, 0, 0);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the flush landed");
        CompoundTag lectern = findByPosOrNull(chunkOnDisk(paths, pos), chest.getX(), chest.getY(), chest.getZ());
        assertTrue(lectern != null && lectern.contains("Book"), "the book's data is still written");
    }

    @Test
    void aLecternWhoseCopyHasItsBookInTheWrittenChunkIsCaptured(@TempDir Path saves, @TempDir Path configDirectory)
            throws Exception {
        LiveCaptureSession session = session(configDirectory, DownloadMode.NEW, RecaptureMode.NEARBY);
        AsyncSaveWriter writer = saveWriter(paths(saves.resolve("save")));
        writeChunk(session, writer, new ChunkPos(chest), snapshotWithLectern(true));

        openLectern(session, chest);

        assertEquals(OutlineClass.CAPTURED, outlineOf(session, "minecraft:lectern", chest), CLEARED);
        assertEquals(1, containers(session), ONE);
    }

    @Test
    void aNonLandingOpenSendsTheNoteOnceWhenTheScreenCloses(@TempDir Path saves, @TempDir Path configDirectory)
            throws Exception {
        RecordingBridge bridge = new RecordingBridge(configDirectory);
        LiveCaptureSession session = session(DownloadMode.NEW, RecaptureMode.OFF, bridge);
        bufferChunk(session, new ChunkPos(chest), snapshotWithoutBlockEntities());
        placeBlockAt(session, chest);

        openCell(session, chest, "minecraft:emerald");

        assertEquals(List.of(), bridge.sentKeys(), "the note waits for the screen to close");
        session.onContainerScreenClosed();
        assertEquals(List.of(NOTE_KEY), bridge.sentKeys(), "the close sends the note");
        openCell(session, chest, "minecraft:diamond");
        session.onContainerScreenClosed();
        assertEquals(1, bridge.sent.size(), "the note is shown once per download");
    }

    @Test
    void aLandingOpenSendsNoNote(@TempDir Path saves, @TempDir Path configDirectory) throws Exception {
        RecordingBridge bridge = new RecordingBridge(configDirectory);
        LiveCaptureSession session = session(DownloadMode.NEW, RecaptureMode.OFF, bridge);
        placeBlockAt(session, chest);

        openCell(session, chest, "minecraft:emerald");
        session.onContainerScreenClosed();

        assertEquals(List.of(), bridge.sentKeys(), "an open the save holds sends no note");
    }

    @Test
    void noNoteIsSentWithChatMessagesOff(@TempDir Path saves, @TempDir Path configDirectory) throws Exception {
        RecordingBridge bridge = new RecordingBridge(configDirectory);
        LiveCaptureSession session = session(DownloadMode.NEW, RecaptureMode.OFF, bridge, "showChatMessages=false");
        bufferChunk(session, new ChunkPos(chest), snapshotWithoutBlockEntities());
        placeBlockAt(session, chest);

        openCell(session, chest, "minecraft:emerald");
        session.onContainerScreenClosed();

        assertEquals(List.of(), bridge.sentKeys(), "the note follows Show Chat Messages");
    }

    @Test
    void theNoteIsSentOnceAcrossTheDimensionChange(@TempDir Path saves, @TempDir Path configDirectory)
            throws Exception {
        ChunkPos pos = new ChunkPos(chest);
        RecordingBridge bridge = new RecordingBridge(configDirectory);
        LiveCaptureSession session = session(DownloadMode.NEW, RecaptureMode.OFF, bridge);
        AsyncSaveWriter writer = openNewWorld(session, LevelStorageSource.createDefault(saves));
        bufferChunk(session, pos, snapshotWithoutBlockEntities());
        placeBlockAt(session, chest);
        openCell(session, chest, "minecraft:emerald");
        session.onContainerScreenClosed();
        assertEquals(List.of(NOTE_KEY), bridge.sentKeys(), "the close sends the note");

        session.rebindDimension(Level.NETHER, Level.NETHER);
        bufferChunk(session, pos, snapshotWithoutBlockEntities());
        placeBlockAt(session, chest);
        openCell(session, chest, "minecraft:diamond");
        session.onContainerScreenClosed();

        assertEquals(1, bridge.sent.size(), "the note is shown once per download, across dimensions");
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the download drains cleanly");
    }

    @Test
    void theRecordIsNotFilledWithContainerCaptureOff(@TempDir Path saves, @TempDir Path configDirectory)
            throws Exception {
        LiveCaptureSession session = session(DownloadMode.NEW, RecaptureMode.OFF,
                new HeadlessPlatformBridge(configDirectory), "captureContainers=false");
        AsyncSaveWriter writer = saveWriter(paths(saves.resolve("save")));

        writeChunk(session, writer, new ChunkPos(chest), snapshotWithEmptyChest());

        assertEquals(Map.of(), writtenRecord(session), "the record is skipped with container capture off");
    }

    @Test
    void aNearbyDimensionRoundTripKeepsTheRecordOfTheDimensionLeft(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        LiveCaptureSession session = session(configDirectory, DownloadMode.NEW, RecaptureMode.NEARBY);
        AsyncSaveWriter writer = openNewWorld(session, LevelStorageSource.createDefault(saves));
        bufferChunk(session, new ChunkPos(chest), snapshotWithEmptyChest());
        session.rebindDimension(Level.NETHER, Level.NETHER);
        session.rebindDimension(Level.OVERWORLD, Level.OVERWORLD);

        openCell(session, chest, "minecraft:emerald");

        assertEquals(OutlineClass.CAPTURED, chestOutline(session),
                "the leaving flush's record answers in the dimension left");
        assertEquals(1, containers(session), ONE);
        placeBlockAt(session, apart);
        openCell(session, apart, "minecraft:diamond");
        assertEquals(OutlineClass.UNSAVED, outlineOf(session, "minecraft:chest", apart), KEPT);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the download drains cleanly");
    }

    @Test
    void aContainerLeftUnsavedIsSavedWhenTheResumeOpensItAgain(@TempDir Path saves, @TempDir Path configDirectory)
            throws Exception {
        LevelStorageSource source = LevelStorageSource.createDefault(saves);
        ChunkPos pos = new ChunkPos(chest);
        WorldPaths paths = seedEmptyEarlierDownload(source, saves, configDirectory, pos);
        LiveCaptureSession resumed = session(configDirectory, DownloadMode.RESUME, RecaptureMode.OFF);
        AsyncSaveWriter writer = openResume(resumed, source);
        bufferChunk(resumed, pos, snapshotWithEmptyChest());

        openCell(resumed, chest, "minecraft:emerald");

        assertEquals(OutlineClass.CAPTURED, chestOutline(resumed), CLEARED);
        assertEquals(1, containers(resumed), ONE);
        resumed.flushBuffer(writer, true, 0, 0, 0);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the flush landed");
        assertEquals(List.of("minecraft:emerald"), itemsOnDisk(paths, pos), "the resumed open lands");
    }

    @Test
    void aChestPlacedInTheVoidChunkTheFlushDroppedIsCapturedAndCounted(@TempDir Path saves,
            @TempDir Path configDirectory) throws Exception {
        ChunkPos pos = new ChunkPos(chest);
        LiveCaptureSession session = session(DownloadMode.NEW, RecaptureMode.OFF,
                new HeadlessPlatformBridge(configDirectory), "skipVoidChunks=true");
        bufferChunk(session, pos, SyntheticChunks.withBlockAt(registries, chest, Blocks.AIR.defaultBlockState()));
        session.flushBuffer(saveWriter(paths(saves.resolve("save"))), true, 0, 0, 0);
        assertFalse(allCaptured(session).contains(pos.toLong()), "guard: the flush dropped the void chunk");
        placeBlockAt(session, chest);

        openCell(session, chest, "minecraft:emerald");

        assertEquals(OutlineClass.CAPTURED, chestOutline(session), CLEARED);
        assertEquals(1, containers(session), ONE);
    }

    @Test
    void aChunkCapturedAfterTheRebindToTheNetherIsWrittenInTheNethersFrame(@TempDir Path temporary) throws Exception {
        ChunkPos chunkPos = new ChunkPos(chest);
        LiveCaptureSession session = session(temporary);
        WorldPaths paths = paths(temporary.resolve("save"));
        session.rebindDimension(Level.NETHER, Level.NETHER);
        captureChunk(session, chunkPos, snapshotWithoutBlockEntities());

        AsyncSaveWriter writer = saveWriter(paths);
        session.flushBuffer(writer, true, 0, 0, 0);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the drain hit no hard error");

        CompoundTag onDisk = chunkOnDisk(paths, chunkPos);
        assertEquals(0, (onDisk.contains("yPos") ? onDisk.getInt("yPos") : Integer.MIN_VALUE),
                "a chunk captured in the nether is written in the nether's frame");
    }

    @Test
    void aChunkSubmittedInTheOverworldKeepsTheOverworldsFrameWhenTheDimensionChangesBeforeItIsEncoded(
            @TempDir Path saves, @TempDir Path configDirectory) throws Exception {
        ChunkPos chunkPos = new ChunkPos(chest);
        LiveCaptureSession session = session(configDirectory);
        AsyncSaveWriter writer = openNewWorld(session, LevelStorageSource.createDefault(saves));
        CountDownLatch release = new CountDownLatch(1);
        writer.submit(() -> {
            try {
                assertTrue(release.await(30, TimeUnit.SECONDS), "the test released the writer");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        captureChunk(session, chunkPos, snapshotWithoutBlockEntities());
        session.rebindDimension(Level.NETHER, Level.NETHER);
        release.countDown();
        session.flushBuffer(writer, true, 0, 0, 0);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the download drains cleanly");

        WorldPaths paths = new VersionAdapterImpl().worldPaths(saves.resolve("headless"));
        CompoundTag onDisk = chunkOnDisk(paths, chunkPos);
        assertEquals(-4, (onDisk.contains("yPos") ? onDisk.getInt("yPos") : Integer.MIN_VALUE),
                "a chunk submitted in the overworld is encoded in the overworld's frame");
    }

    @SuppressWarnings("unchecked")
    private static Map<BlockPos, StashHolder> stash(LiveCaptureSession session, String stashField) throws Exception {
        return (Map<BlockPos, StashHolder>) state(session, stashField);
    }

    private static void stashContainer(LiveCaptureSession session, BlockPos pos, CompoundTag holder)
            throws Exception {
        stash(session, "containerStash").put(pos, StashHolder.of(holder));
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

    private static void openCell(LiveCaptureSession session, BlockPos pos, String... itemIds) throws Exception {
        openBlock(session, "containerStash", pos, "minecraft:chest", "b:" + pos.asLong(), itemIds);
    }

    private static void openBlock(LiveCaptureSession session, String stashField, BlockPos pos,
            @Nullable String liveTypeId, String countKey, String... itemIds) throws Exception {
        session.stashOpenedBlock(stash(session, stashField), pos, ItemFixtures.itemsHolder(itemIds), liveTypeId,
                countKey);
    }

    private static void openLectern(LiveCaptureSession session, BlockPos pos) throws Exception {
        CompoundTag book = new LecternSinkImpl().captureBook(ItemFixtures.writtenBook(2), 1, registries);
        session.stashOpenedBlock(stash(session, "lecternStash"), pos, book, "minecraft:lectern",
                "l:" + pos.asLong());
    }

    private static @Nullable List<String> stashedItems(LiveCaptureSession session, String stashField, BlockPos pos)
            throws Exception {
        StashHolder held = stash(session, stashField).get(pos);
        return held == null ? null : itemIdsOf(held.unpack());
    }

    private static int containers(LiveCaptureSession session) {
        return session.counts().containers();
    }

    @SuppressWarnings("unchecked")
    private static Long2ObjectMap<String> writtenRecord(LiveCaptureSession session) throws Exception {
        return (Long2ObjectMap<String>) state(session, "writtenBlockEntityTypes");
    }

    private static LongSet allCaptured(LiveCaptureSession session) throws Exception {
        return (LongSet) state(session, "allCaptured");
    }

    private static void freezeChunk(LiveCaptureSession session, ChunkPos pos) throws Exception {
        allCaptured(session).add(pos.toLong());
    }

    /** Buffered as the real capture leaves a chunk: in the keep-hot map and in the set of chunks captured. */
    private static void bufferChunk(LiveCaptureSession session, ChunkPos pos, ChunkSnapshotSource snapshot)
            throws Exception {
        captureChunk(session, pos, snapshot);
        freezeChunk(session, pos);
    }

    private static void writeChunk(LiveCaptureSession session, AsyncSaveWriter writer, ChunkPos pos,
            ChunkSnapshotSource snapshot) throws Exception {
        bufferChunk(session, pos, snapshot);
        session.flushBuffer(writer, true, 0, 0, 0);
        drain(writer);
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
        return outlineOf(session, "minecraft:chest", chest);
    }

    private static ItemStack shulkerWithBlockEntityTag(CompoundTag blockEntityTag) {
        ItemStack shulker = new ItemStack(Items.SHULKER_BOX);
        shulker.getOrCreateTag().put("BlockEntityTag", blockEntityTag);
        return shulker;
    }

    private OutlineClass shulkerOutline(LiveCaptureSession session) {
        return outlineOf(session, "minecraft:shulker_box", chest);
    }

    private static OutlineClass outlineOf(LiveCaptureSession session, String liveTypeId, BlockPos... cells) {
        long[] blockKeys = new long[cells.length];
        for (int i = 0; i < cells.length; i++) {
            blockKeys[i] = cells[i].asLong();
        }
        return OutlineClassifier.classify(blockKeys, liveTypeId, null, false, session.capturedContainers(),
                session.recoveredCoverage());
    }

    private OutlineClass pairOutline(LiveCaptureSession session) {
        return outlineOf(session, "minecraft:chest", chest, beside);
    }

    private static WorldPaths earlierDownload(LevelStorageSource source, Path saves, Path configDirectory,
            ChunkSnapshotSource snapshot, Opens opens) throws Exception {
        LiveCaptureSession earlier = session(configDirectory, DownloadMode.NEW, RecaptureMode.EVERYWHERE);
        AsyncSaveWriter writer = openNewWorld(earlier, source);
        captureChunk(earlier, snapshot.chunkPos(), snapshot);
        opens.in(earlier);
        earlier.flushBuffer(writer, true, 0, 0, 0);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the earlier download drains cleanly");
        return new VersionAdapterImpl().worldPaths(saves.resolve("headless"));
    }

    private interface Opens {
        void in(LiveCaptureSession session) throws Exception;
    }

    private WorldPaths seedEarlierDownload(LevelStorageSource source, Path saves, Path configDirectory, ChunkPos pos)
            throws Exception {
        return seedEarlierDownload(source, saves, configDirectory, pos, chestHolding("minecraft:diamond"));
    }

    private WorldPaths seedEarlierDownload(LevelStorageSource source, Path saves, Path configDirectory, ChunkPos pos,
            CompoundTag saved) throws Exception {
        WorldPaths paths = finishFirstDownload(source, saves, configDirectory);
        writePrior(paths, pos, saved);
        assertEquals(List.of("minecraft:diamond"), itemsOnDisk(paths, pos),
                "guard: the region file standing in for an earlier download holds the container with its contents");
        return paths;
    }

    private WorldPaths seedEmptyEarlierDownload(LevelStorageSource source, Path saves, Path configDirectory,
            ChunkPos pos) throws Exception {
        WorldPaths paths = finishFirstDownload(source, saves, configDirectory);
        writeRegionChunk(paths, pos, BlockEntityFixtures.chunkTagWith());
        assertNull(findByPosOrNull(chunkOnDisk(paths, pos), chest.getX(), chest.getY(), chest.getZ()),
                "guard: the region file standing in for an earlier download holds no block entity at the cell");
        return paths;
    }

    private static WorldPaths finishFirstDownload(LevelStorageSource source, Path saves, Path configDirectory)
            throws Exception {
        LiveCaptureSession first = session(configDirectory, DownloadMode.NEW, RecaptureMode.EVERYWHERE);
        AsyncSaveWriter firstWriter = first.openWorld(source, saveRoot -> {});
        assertNotNull(firstWriter, "the first download must open its world");
        assertFalse(firstWriter.finish().get(30, TimeUnit.SECONDS).failed(), "the first download drains cleanly");
        return new VersionAdapterImpl().worldPaths(saves.resolve("headless"));
    }

    private static AsyncSaveWriter openNewWorld(LiveCaptureSession session, LevelStorageSource source) {
        AsyncSaveWriter writer = session.openWorld(source, saveRoot -> {});
        assertNotNull(writer, "the download must open its world");
        return writer;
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

    private static void stashLectern(LiveCaptureSession session, BlockPos pos, CompoundTag holder)
            throws Exception {
        stash(session, "lecternStash").put(pos, StashHolder.of(holder));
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

    private static int lecternStashSize(LiveCaptureSession session) throws Exception {
        return stash(session, "lecternStash").size();
    }

    /** A captured chunk holding one chest exactly as the client saves it, which is with no contents. */
    private ChunkSnapshotSource snapshotWithEmptyChest() {
        return snapshotWithBlockEntity(chest, Blocks.CHEST.defaultBlockState(), blockEntityAtChest("minecraft:chest"));
    }

    private static ChunkSnapshotSource snapshotWith(CompoundTag... blockEntities) {
        return SyntheticChunks.fullWithBlockEntities(registries, true, List.of(blockEntities));
    }

    private static CompoundTag emptyChestAt(BlockPos cell) {
        return blockEntityAt(cell, "minecraft:chest");
    }

    private static CompoundTag blockEntityAt(BlockPos cell, String blockEntityId) {
        return blockEntity(blockEntityId, cell.getX(), cell.getY(), cell.getZ());
    }

    private static ChunkSnapshotSource snapshotWithoutBlockEntities() {
        return SyntheticChunks.full(registries, true);
    }

    private static ChunkSnapshotSource snapshotWithBlockEntity(BlockPos pos, BlockState state,
            CompoundTag blockEntity) {
        return SyntheticChunks.withBlockEntityAt(registries, pos, state, blockEntity);
    }

    private ChunkSnapshotSource snapshotWithLectern(boolean hasBook) {
        return snapshotWithBlockEntity(chest, Blocks.LECTERN.defaultBlockState().setValue(LecternBlock.HAS_BOOK,
                hasBook), blockEntityAtChest("minecraft:lectern"));
    }

    private CompoundTag blockEntityAtChest(String blockEntityId) {
        return blockEntity(blockEntityId, chest.getX(), chest.getY(), chest.getZ());
    }

    private CompoundTag chestHolding(String... itemIds) {
        CompoundTag tag = blockEntityAtChest("minecraft:chest");
        tag.put("Items", ItemFixtures.items(itemIds));
        return tag;
    }

    private static void writePrior(WorldPaths paths, ChunkPos pos, CompoundTag blockEntity) throws Exception {
        writeRegionChunk(paths, pos, BlockEntityFixtures.chunkTagWith(blockEntity));
    }

    private static void writeRegionChunk(WorldPaths paths, ChunkPos pos, CompoundTag chunk) throws Exception {
        try (IOWorker storage = regionStorage(paths)) {
            storage.store(pos, chunk).join();
            storage.synchronize(true).join();
        }
    }

    private List<String> itemsOnDisk(WorldPaths paths, ChunkPos pos) throws Exception {
        return itemIdsOf(blockEntityOnDisk(paths, pos));
    }

    private static List<String> itemIdsOf(CompoundTag tag) {
        List<String> ids = new ArrayList<>();
        if (tag.get("Items") instanceof ListTag items) {
            for (int i = 0; i < items.size(); i++) {
                ids.add(((CompoundTag) items.get(i)).getString("id"));
            }
        }
        return ids;
    }

    private CompoundTag blockEntityOnDisk(WorldPaths paths, ChunkPos pos) throws Exception {
        return findByPos(chunkOnDisk(paths, pos), chest.getX(), chest.getY(), chest.getZ());
    }

    private static boolean savedWithoutItemList(WorldPaths paths, BlockPos cell) throws Exception {
        return !onDiskAt(paths, cell).contains("Items");
    }

    private static boolean savedWithEmptyItemList(WorldPaths paths, BlockPos cell) throws Exception {
        return new ListTag().equals(onDiskAt(paths, cell).get("Items"));
    }

    private static CompoundTag onDiskAt(WorldPaths paths, BlockPos cell) throws Exception {
        return findByPos(chunkOnDisk(paths, new ChunkPos(cell)), cell.getX(), cell.getY(), cell.getZ());
    }

    private static CompoundTag chunkOnDisk(WorldPaths paths, ChunkPos pos) throws Exception {
        try (IOWorker storage = regionStorage(paths)) {
            return storage.loadAsync(pos).join().orElseThrow(() -> new AssertionError("chunk not on disk"));
        }
    }

    private static IOWorker regionStorage(WorldPaths paths) {
        return paths.openRegionStorage(Level.OVERWORLD);
    }

    private static LiveCaptureSession session(Path configDirectory) {
        return session(configDirectory, DownloadMode.NEW, RecaptureMode.EVERYWHERE);
    }

    private static LiveCaptureSession session(Path configDirectory, DownloadMode mode, RecaptureMode recapture) {
        return session(mode, recapture, new HeadlessPlatformBridge(configDirectory));
    }

    /** Each setting is {@code key=value}, applied over the fixture's own. */
    private static LiveCaptureSession session(DownloadMode mode, RecaptureMode recapture,
            HeadlessPlatformBridge bridge, String... settings) {
        Properties properties = new Properties();
        properties.setProperty("captureEntities", "false");
        properties.setProperty("zipOnResume", "false");
        properties.setProperty("recaptureChunks", recapture.name());
        for (String setting : settings) {
            int separator = setting.indexOf('=');
            properties.setProperty(setting.substring(0, separator), setting.substring(separator + 1));
        }
        WdlConfig config = WdlConfig.parse(properties);
        return new LiveCaptureSession(new VersionAdapterImpl(), bridge,
                config, null, Level.OVERWORLD, Level.OVERWORLD, TestRegistries.frozen(),
                new DownloadTarget("headless", null, mode), new SavedChunkIndex(),
                new CoveredChunkIndex(), new SendRangeEstimator(), false, false, BobbyChunkFilter.INACTIVE,
                () -> {}, null);
    }

    private static WorldPaths paths(Path save) throws Exception {
        WorldPaths paths = new VersionAdapterImpl().worldPaths(save);
        Files.createDirectories(paths.regionDirectory(Level.OVERWORLD));
        Files.createDirectories(paths.entitiesDirectory(Level.OVERWORLD));
        return paths;
    }

    private static AsyncSaveWriter saveWriter(WorldPaths paths) {
        return new AsyncSaveWriter(
                dimension -> regionStorage(paths),
                paths::openEntitiesStorage,
                () -> {}, () -> {}, (chunksFailed, entityChunksFailed) -> {}, () -> null, () -> {}, new SaveProgress());
    }

    @SuppressWarnings("unchecked")
    private static void captureChunk(LiveCaptureSession session, ChunkPos pos, ChunkSnapshotSource snapshot)
            throws Exception {
        Field field = LiveCaptureSession.class.getDeclaredField("captured");
        field.setAccessible(true);
        ((Map<ChunkPos, ChunkSnapshotSource>) field.get(session)).put(pos, snapshot);
    }

    private static final class RecordingBridge extends HeadlessPlatformBridge {
        private final List<ChatCopy> sent = new ArrayList<>();

        private RecordingBridge(Path configDirectory) {
            super(configDirectory);
        }

        @Override
        public void sendChat(ChatCopy line) {
            sent.add(line);
        }

        @Override
        public void sendToast(ToastCopy toast) {}

        private List<String> sentKeys() {
            List<String> keys = new ArrayList<>();
            for (ChatCopy line : sent) {
                keys.add(line.translationKey());
            }
            return keys;
        }
    }
}
