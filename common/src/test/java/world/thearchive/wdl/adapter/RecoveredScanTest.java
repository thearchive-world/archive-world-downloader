// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static world.thearchive.wdl.testsupport.BlockEntityFixtures.blockEntity;
import static world.thearchive.wdl.testsupport.BlockEntityFixtures.unhostedBlockEntity;

import java.util.Arrays;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.level.dimension.DimensionType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.core.CapturedContainers;
import world.thearchive.wdl.core.OutlineClass;
import world.thearchive.wdl.core.OutlineClassifier;
import world.thearchive.wdl.core.RecoveredCoverage;
import world.thearchive.wdl.testsupport.BlockEntityFixtures;
import world.thearchive.wdl.testsupport.EntityFixtures;
import world.thearchive.wdl.testsupport.ItemFixtures;
import world.thearchive.wdl.testsupport.TestRegistries;

class RecoveredScanTest {
    private static final UUID CART_A = new UUID(0x1111_1111_1111_1111L, 0x2222_2222_2222_2222L);
    private static final UUID CART_B = new UUID(0x3333_3333_3333_3333L, 0x4444_4444_4444_4444L);

    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.bootstrap();
    }

    @Test
    void startsEmpty() {
        assertSame(RecoveredCoverage.EMPTY, new RecoveredScan().coverage(DimensionType.field_18954));
    }

    @Test
    void collectsPriorCapturedPositionsAndExcludesEmptyOnes() {
        RecoveredScan scan = new RecoveredScan();
        scan.record(DimensionType.field_18954, BlockEntityFixtures.malformedChunkTagWith(
                filledChest(10, 70, 20),
                emptyChest(11, 70, 20),
                lecternWithBook(12, 70, 20)));

        RecoveredCoverage coverage = scan.coverage(DimensionType.field_18954);
        assertTrue(coverage.contains(new BlockPos(10, 70, 20).asLong()), "a prior-captured chest is coverage");
        assertTrue(coverage.contains(new BlockPos(12, 70, 20).asLong()), "a prior-captured lectern is coverage");
        assertFalse(coverage.contains(new BlockPos(11, 70, 20).asLong()), "an empty re-walked chest is not coverage");
    }

    @Test
    void collectsTheChestSavedWithoutItsItemList() {
        RecoveredScan scan = new RecoveredScan();
        scan.record(DimensionType.field_18954,
                chunkWith(BlockEntityFixtures.seenEmptyChest(ChunkMerge.CHEST_ID, 10, 70, 20)));
        long[] cells = { new BlockPos(10, 70, 20).asLong() };
        RecoveredCoverage coverage = scan.coverage(DimensionType.field_18954);

        assertTrue(coverage.contains(cells[0]), "a chest an earlier download saw empty is coverage");
        assertEquals(OutlineClass.RECOVERED, OutlineClassifier.classify(cells, ChunkMerge.CHEST_ID, null, false,
                CapturedContainers.EMPTY, coverage), "it reads recovered as the chest it was saved as");
        assertEquals(OutlineClass.UNSAVED, OutlineClassifier.classify(cells, "minecraft:furnace", null, false,
                CapturedContainers.EMPTY, coverage), "and unsaved as another type, so its type was recorded");
    }

    @Test
    void excludesAnotherBlockEntityWithNoItemList() {
        CompoundTag shulkerBox = blockEntity("minecraft:shulker_box", 10, 70, 20);
        assertFalse(shulkerBox.contains("Items"), "guard: vanilla saves an empty shulker box without its item list");
        RecoveredScan scan = new RecoveredScan();
        scan.record(DimensionType.field_18954, chunkWith(shulkerBox));

        assertFalse(scan.coverage(DimensionType.field_18954).contains(new BlockPos(10, 70, 20).asLong()),
                "a block entity of another kind with no item list is not coverage");
    }

    @Test
    void excludesTheLootChestWithNoItemList() {
        CompoundTag lootChest = BlockEntityFixtures.seenEmptyChest(ChunkMerge.CHEST_ID, 10, 70, 20);
        lootChest.putString("LootTable", "minecraft:chests/simple_dungeon");
        RecoveredScan scan = new RecoveredScan();
        scan.record(DimensionType.field_18954, chunkWith(lootChest));

        assertFalse(scan.coverage(DimensionType.field_18954).contains(new BlockPos(10, 70, 20).asLong()),
                "a chest whose loot table has not been rolled is not coverage");
    }

    @Test
    void aPairAcrossTwoChunksIsRecoveredOnlyOnceBothAreScanned() {
        RecoveredScan scan = new RecoveredScan();
        long[] cells = { new BlockPos(15, 70, 20).asLong(), new BlockPos(16, 70, 20).asLong() };

        scan.record(DimensionType.field_18954, chunkWith(filledChest(15, 70, 20)));
        assertEquals(OutlineClass.UNSAVED, OutlineClassifier.classify(cells, ChunkMerge.CHEST_ID, null, false,
                CapturedContainers.EMPTY, scan.coverage(DimensionType.field_18954)),
                "with only the half holding the diamond scanned, the pair reads unsaved");
        scan.record(DimensionType.field_18954,
                chunkWith(BlockEntityFixtures.seenEmptyChest(ChunkMerge.CHEST_ID, 16, 70, 20)));
        assertEquals(OutlineClass.RECOVERED, OutlineClassifier.classify(cells, ChunkMerge.CHEST_ID, null, false,
                CapturedContainers.EMPTY, scan.coverage(DimensionType.field_18954)),
                "and recovered once the chunk holding the half seen empty is scanned too");
    }

    @Test
    void collectsPriorCapturedJukeboxAndBeehivePositions() {
        RecoveredScan scan = new RecoveredScan();
        scan.record(DimensionType.field_18954, BlockEntityFixtures.malformedChunkTagWith(
                jukeboxWithDisc(20, 70, 20),
                beehiveWithBees(21, 70, 20),
                emptyJukebox(22, 70, 20),
                emptyBeehive(23, 70, 20)));

        RecoveredCoverage coverage = scan.coverage(DimensionType.field_18954);
        assertTrue(coverage.contains(new BlockPos(20, 70, 20).asLong()), "a prior-captured jukebox disc is coverage");
        assertTrue(coverage.contains(new BlockPos(21, 70, 20).asLong()), "prior-captured beehive bees are coverage");
        assertFalse(coverage.contains(new BlockPos(22, 70, 20).asLong()), "an empty re-walked jukebox is not coverage");
        assertFalse(coverage.contains(new BlockPos(23, 70, 20).asLong()), "an empty re-walked beehive is not coverage");
    }

    @Test
    void accumulatesAcrossChunks() {
        RecoveredScan scan = new RecoveredScan();
        scan.record(DimensionType.field_18954, chunkWith(filledChest(10, 70, 20)));
        scan.record(DimensionType.field_18954, chunkWith(filledChest(99, 64, -40)));

        RecoveredCoverage coverage = scan.coverage(DimensionType.field_18954);
        assertTrue(coverage.contains(new BlockPos(10, 70, 20).asLong()), "the first chunk's coverage persists");
        assertTrue(coverage.contains(new BlockPos(99, 64, -40).asLong()), "the second chunk's coverage is added");
    }

    @Test
    void coverageIsScopedPerDimension() {
        RecoveredScan scan = new RecoveredScan();
        scan.record(DimensionType.field_18954, chunkWith(filledChest(10, 70, 20)));

        assertTrue(scan.coverage(DimensionType.field_18954).contains(new BlockPos(10, 70, 20).asLong()),
                "the overworld position is overworld coverage");
        assertFalse(scan.coverage(DimensionType.NETHER).contains(new BlockPos(10, 70, 20).asLong()),
                "the same coordinate in the nether is not coverage");
    }

    @Test
    void aContainerReplacedByAnotherTypeIsNotRecovered() {
        RecoveredScan scan = new RecoveredScan();
        scan.record(DimensionType.field_18954, chunkWith(filledChest(10, 70, 20)));
        long[] cells = { new BlockPos(10, 70, 20).asLong() };
        RecoveredCoverage coverage = scan.coverage(DimensionType.field_18954);

        assertEquals(OutlineClass.RECOVERED, OutlineClassifier.classify(cells, "minecraft:chest", null, false,
                CapturedContainers.EMPTY, coverage), "the chest the prior download saved reads recovered");
        assertEquals(OutlineClass.UNSAVED, OutlineClassifier.classify(cells, "minecraft:hopper", null, false,
                CapturedContainers.EMPTY, coverage),
                "a hopper now standing there is written empty, since the merge carries the chest's items only into a "
                        + "chest, so it keeps its unsaved rim");
        assertEquals(OutlineClass.RECOVERED, OutlineClassifier.classify(cells, null, null, false,
                CapturedContainers.EMPTY, coverage), "a live type that could not be read falls back to the position");
    }

    @Test
    void aChunkWithNoCoverageDoesNotRepublish() {
        RecoveredScan scan = new RecoveredScan();
        scan.record(DimensionType.field_18954, chunkWith(filledChest(10, 70, 20)));
        RecoveredCoverage afterFirst = scan.coverage(DimensionType.field_18954);
        scan.record(DimensionType.field_18954, chunkWith(emptyChest(11, 70, 20)));
        assertSame(afterFirst, scan.coverage(DimensionType.field_18954),
                "no new coverage means the same published snapshot");
    }

    @Test
    void collectsBookshelfSavedSlotMaskAndKeepsItOutOfTheBooleanSet() {
        RecoveredScan scan = new RecoveredScan();
        scan.record(DimensionType.field_18954, bookshelfChunk(bookshelf(30, 64, 30, 0, 2)));

        RecoveredCoverage coverage = scan.coverage(DimensionType.field_18954);
        assertEquals(0b101, coverage.bookshelfSavedSlots(new BlockPos(30, 64, 30).asLong()),
                "the saved bookshelf slots are a per-slot mask");
        assertFalse(coverage.contains(new BlockPos(30, 64, 30).asLong()),
                "a bookshelf never enters the boolean recovered set");
    }

    @Test
    void routesChestAndBookshelfIntoSeparateChannels() {
        RecoveredScan scan = new RecoveredScan();
        scan.record(DimensionType.field_18954,
                bookshelfChunk(filledChest(10, 70, 20), bookshelf(11, 70, 20, 1)));

        RecoveredCoverage coverage = scan.coverage(DimensionType.field_18954);
        assertTrue(coverage.contains(new BlockPos(10, 70, 20).asLong()), "the chest is boolean coverage");
        assertEquals(0, coverage.bookshelfSavedSlots(new BlockPos(10, 70, 20).asLong()),
                "the chest has no bookshelf mask");
        assertEquals(0b10, coverage.bookshelfSavedSlots(new BlockPos(11, 70, 20).asLong()),
                "the bookshelf has its mask");
        assertFalse(coverage.contains(new BlockPos(11, 70, 20).asLong()), "the bookshelf is not boolean coverage");
    }

    @Test
    void emptyBookshelfIsNotCoverage() {
        RecoveredScan scan = new RecoveredScan();
        scan.record(DimensionType.field_18954, bookshelfChunk(bookshelf(12, 64, 12)));
        assertSame(RecoveredCoverage.EMPTY, scan.coverage(DimensionType.field_18954),
                "an empty re-walked bookshelf records no coverage");
    }

    @Test
    void dropsAnItemsEntryWithNoSlotOrAnOutOfRangeSlot() {
        RecoveredScan scan = new RecoveredScan();
        CompoundTag bookshelf = bookshelf(13, 64, 13);
        ListTag items = new ListTag();
        items.add(ItemFixtures.malformedEntryWithoutSlot("minecraft:written_book"));
        items.add(ItemFixtures.entryAtSlot(6, "minecraft:written_book")); // the first out-of-range slot
        items.add(ItemFixtures.entryAtSlot(7, "minecraft:written_book"));
        bookshelf.put("Items", items);
        scan.record(DimensionType.field_18954, bookshelfChunk(bookshelf));
        assertSame(RecoveredCoverage.EMPTY, scan.coverage(DimensionType.field_18954),
                "a missing Slot must not phantom-mark slot 0 and an out-of-range Slot is dropped");
    }

    @Test
    void dropsBlockEntitiesWithoutIntCoordinates() {
        RecoveredScan scan = new RecoveredScan();
        CompoundTag chest = filledChest(14, 64, 14);
        chest.remove("x");
        scan.record(DimensionType.field_18954, BlockEntityFixtures.malformedChunkTagWith(chest));
        assertSame(RecoveredCoverage.EMPTY, scan.coverage(DimensionType.field_18954),
                "a block entity without int coordinates cannot be keyed and is dropped");
    }

    @Test
    void aBookshelfMaskGrowsThenRepublishesOnlyWhenItChanges() {
        RecoveredScan scan = new RecoveredScan();
        scan.record(DimensionType.field_18954, bookshelfChunk(bookshelf(40, 64, 40, 0)));
        RecoveredCoverage afterFirst = scan.coverage(DimensionType.field_18954);
        assertEquals(0b1, afterFirst.bookshelfSavedSlots(new BlockPos(40, 64, 40).asLong()),
                "the first mask is published");

        scan.record(DimensionType.field_18954, bookshelfChunk(bookshelf(40, 64, 40, 0)));
        assertSame(afterFirst, scan.coverage(DimensionType.field_18954),
                "re-recording the same mask does not republish");
    }

    @Test
    void enderRecoveredIsFalseUntilMarked() {
        assertFalse(new RecoveredScan().coverage(DimensionType.field_18954).enderRecovered(),
                "an unmarked scan reports no restored ender inventory");
    }

    @Test
    void markEnderRecoveredShowsInAnUnrecordedDimensionDefault() {
        RecoveredScan scan = new RecoveredScan();
        scan.markEnderRecovered();
        assertTrue(scan.coverage(DimensionType.NETHER).enderRecovered(),
                "the global ender fact is present even where no chunk recovered");
    }

    @Test
    void markEnderRecoveredIsFoldedIntoPublishedSnapshot() {
        RecoveredScan scan = new RecoveredScan();
        scan.markEnderRecovered();
        scan.record(DimensionType.field_18954, chunkWith(filledChest(10, 70, 20)));

        RecoveredCoverage coverage = scan.coverage(DimensionType.field_18954);
        assertTrue(coverage.contains(new BlockPos(10, 70, 20).asLong()), "the per-position coverage still publishes");
        assertTrue(coverage.enderRecovered(), "the global ender fact rides on the published snapshot too");
    }

    @Test
    void collectsPriorCapturedEntityUuidsAndExcludesEmptyOnes() {
        RecoveredScan scan = new RecoveredScan();
        scan.recordEntities(DimensionType.field_18954, entityChunkWith(filledVehicle(CART_A), emptyVehicle(CART_B)));

        RecoveredCoverage coverage = scan.coverage(DimensionType.field_18954);
        assertTrue(coverage.containsEntity(CART_A), "a prior-captured container entity is coverage");
        assertFalse(coverage.containsEntity(CART_B), "an empty re-walked container entity is not coverage");
    }

    @Test
    void recordsTheNestedPassengerContainerAsCoverage() {
        RecoveredScan scan = new RecoveredScan();
        scan.recordEntities(DimensionType.field_18954,
                entityChunkWith(EntityFixtures.entityCarrying(emptyVehicle(CART_A), filledVehicle(CART_B))));

        assertTrue(scan.coverage(DimensionType.field_18954).containsEntity(CART_B),
                "the filled mule nested under the minecart is recovered coverage");
    }

    @Test
    void entityCoverageCoexistsWithBlockCoverageInOneSnapshot() {
        RecoveredScan scan = new RecoveredScan();
        scan.record(DimensionType.field_18954, chunkWith(filledChest(10, 70, 20)));
        scan.recordEntities(DimensionType.field_18954, entityChunkWith(filledVehicle(CART_A)));

        RecoveredCoverage coverage = scan.coverage(DimensionType.field_18954);
        assertTrue(coverage.contains(new BlockPos(10, 70, 20).asLong()),
                "the block coverage survives the entity publish");
        assertTrue(coverage.containsEntity(CART_A), "the entity coverage is folded into the same snapshot");
    }

    @Test
    void anEntityChunkWithNoCapturedContainerDoesNotRepublish() {
        RecoveredScan scan = new RecoveredScan();
        scan.record(DimensionType.field_18954, chunkWith(filledChest(10, 70, 20)));
        RecoveredCoverage afterBlock = scan.coverage(DimensionType.field_18954);
        scan.recordEntities(DimensionType.field_18954, entityChunkWith(emptyVehicle(CART_B)));
        assertSame(afterBlock, scan.coverage(DimensionType.field_18954),
                "no new entity coverage means the same published snapshot");
    }

    private static CompoundTag filledVehicle(UUID uuid) {
        return EntityFixtures.containerVehicle("minecraft:chest_minecart", uuid, "minecraft:diamond");
    }

    private static CompoundTag emptyVehicle(UUID uuid) {
        return EntityFixtures.containerVehicle("minecraft:chest_minecart", uuid);
    }

    private static CompoundTag entityChunkWith(CompoundTag... entities) {
        // The scan reads the in-chunk Level.Entities at this band, so wrap the carrier in a Level compound.
        CompoundTag chunk = new CompoundTag();
        chunk.put("Level", EntityFixtures.entityChunkTagWith(entities));
        return chunk;
    }

    /**
     * A chiseled bookshelf's saved tag. No block on this band hosts the type, so it has no producer to take a shape
     * from.
     */
    private static CompoundTag bookshelf(int x, int y, int z, int... slots) {
        CompoundTag blockEntity = unhostedBlockEntity(ChunkMerge.CHISELED_BOOKSHELF_ID, x, y, z);
        String[] books = new String[slots.length];
        Arrays.fill(books, "minecraft:written_book");
        blockEntity.put("Items", ItemFixtures.itemsAtSlots(slots, books));
        return blockEntity;
    }

    private static CompoundTag bookshelfChunk(CompoundTag... blockEntities) {
        return BlockEntityFixtures.malformedChunkTagWith(blockEntities);
    }

    private static CompoundTag filledChest(int x, int y, int z) {
        CompoundTag blockEntity = blockEntity("minecraft:chest", x, y, z);
        blockEntity.put("Items", ItemFixtures.items("minecraft:diamond"));
        return blockEntity;
    }

    private static CompoundTag emptyChest(int x, int y, int z) {
        return blockEntity("minecraft:chest", x, y, z);
    }

    // No vanilla lectern exists at this band, but RecoveredScan still reads the field-based "Book"
    // (CapturedBlockField.BOOK), so a fieldless ender chest stands in as the carrier.
    private static CompoundTag lecternWithBook(int x, int y, int z) {
        CompoundTag blockEntity = blockEntity("minecraft:ender_chest", x, y, z);
        blockEntity.put("Book", ItemFixtures.itemTag(ItemFixtures.writtenBook(1)));
        blockEntity.putInt("Page", 0);
        return blockEntity;
    }

    private static CompoundTag jukeboxWithDisc(int x, int y, int z) {
        CompoundTag blockEntity = emptyJukebox(x, y, z);
        blockEntity.put("RecordItem", ItemFixtures.itemTag("minecraft:music_disc_cat"));
        blockEntity.putBoolean("IsPlaying", true);
        blockEntity.putLong("RecordStartTick", 0L);
        blockEntity.putLong("TickCount", 0L);
        return blockEntity;
    }

    private static CompoundTag emptyJukebox(int x, int y, int z) {
        return blockEntity("minecraft:jukebox", x, y, z);
    }

    private static CompoundTag beehiveWithBees(int x, int y, int z) {
        CompoundTag blockEntity = emptyBeehive(x, y, z);
        blockEntity.put("Bees", BlockEntityFixtures.bees(120));
        return blockEntity;
    }

    // No vanilla beehive exists at this band, but RecoveredScan still reads the field-based "Bees" occupant list
    // (CapturedBlockField.BEES), so a fieldless ender chest stands in as the carrier.
    private static CompoundTag emptyBeehive(int x, int y, int z) {
        return blockEntity("minecraft:ender_chest", x, y, z);
    }

    private static CompoundTag chunkWith(CompoundTag... blockEntities) {
        return BlockEntityFixtures.chunkTagWith(blockEntities);
    }
}
