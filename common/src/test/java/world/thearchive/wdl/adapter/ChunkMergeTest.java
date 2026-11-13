// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static world.thearchive.wdl.testsupport.BlockEntityFixtures.blockEntity;
import static world.thearchive.wdl.testsupport.BlockEntityFixtures.chunkTagWith;
import static world.thearchive.wdl.testsupport.BlockEntityFixtures.findByPos;
import static world.thearchive.wdl.testsupport.BlockEntityFixtures.unhostedBlockEntity;

import com.google.common.collect.ImmutableList;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.testsupport.BlockEntityFixtures;
import world.thearchive.wdl.testsupport.ItemFixtures;

class ChunkMergeTest {
    private static NBTTagCompound chest(int x, int y, int z, String... itemIds) {
        return container("minecraft:chest", x, y, z, itemIds);
    }

    /**
     * A second container type distinct from chest, so a same-position type change can be shown; furnace here. Not
     * trapped chest: at 1.12.2 the trapped chest hosts the same {@code TileEntityChest} class as a regular chest, so
     * its saved {@code "id"} is the identical {@code minecraft:chest}, not a distinct type a merge could tell apart.
     */
    private static NBTTagCompound furnace(int x, int y, int z, String... itemIds) {
        return container("minecraft:furnace", x, y, z, itemIds);
    }

    private static NBTTagCompound container(String id, int x, int y, int z, String... itemIds) {
        NBTTagCompound blockEntity = blockEntity(id, x, y, z);
        blockEntity.setTag("Items", ItemFixtures.items(itemIds));
        return blockEntity;
    }

    // No vanilla lectern exists at this band, but ChunkMerge still carries the field-based "Book"/"Page"
    // (CapturedBlockField.BOOK) forward for foreign or modded block entities, so a fieldless ender chest stands in as
    // the carrier. A synthetic Book is no producer's output, so a Book-bearing carrier goes through
    // malformedChunkTagWith, not the fidelity-checked chunkTagWith.
    private static NBTTagCompound lectern(int x, int y, int z, boolean withBook, int page) {
        NBTTagCompound blockEntity = blockEntity("minecraft:ender_chest", x, y, z);
        if (withBook) {
            blockEntity.setTag("Book", ItemFixtures.itemTag(ItemFixtures.writtenBook(page + 1)));
            blockEntity.setInteger("Page", page);
        }
        return blockEntity;
    }

    private static int itemCount(NBTTagCompound blockEntity) {
        return blockEntity.getTag("Items") instanceof NBTTagList ? ((NBTTagList) blockEntity.getTag("Items")).tagCount()
                : 0;
    }

    private static NBTTagCompound jukebox(int x, int y, int z) {
        return blockEntity("minecraft:jukebox", x, y, z);
    }

    private static NBTTagCompound jukeboxWithDisc(int x, int y, int z, String discId) {
        // BlockJukebox.TileEntityJukebox.writeToNBT adds only RecordItem to the base block-entity keys, and only when a
        // disc is present; the IsPlaying and tick sidecars are later additions.
        NBTTagCompound blockEntity = jukebox(x, y, z);
        blockEntity.setTag("RecordItem", ItemFixtures.itemTag(discId));
        return blockEntity;
    }

    // No vanilla beehive exists at this band, but ChunkMerge still carries the field-based "Bees" occupant list
    // (CapturedBlockField.BEES) for foreign or modded block entities, so a fieldless ender chest stands in as the
    // carrier.
    private static NBTTagCompound beehive(int x, int y, int z) {
        return blockEntity("minecraft:ender_chest", x, y, z);
    }

    private static NBTTagCompound beehiveWithBees(int x, int y, int z, int beeCount) {
        NBTTagCompound blockEntity = beehive(x, y, z);
        int[] ticksInHive = new int[beeCount];
        for (int i = 0; i < beeCount; i++) {
            ticksInHive[i] = 10 * (i + 1);
        }
        blockEntity.setTag("Bees", BlockEntityFixtures.bees(ticksInHive));
        return blockEntity;
    }

    private static String discId(NBTTagCompound blockEntity) {
        return blockEntity.getTag("RecordItem") instanceof NBTTagCompound
                ? ((NBTTagCompound) blockEntity.getTag("RecordItem")).getString("id")
                : "";
    }

    private static int beeCount(NBTTagCompound blockEntity) {
        return blockEntity.getTag("Bees") instanceof NBTTagList ? ((NBTTagList) blockEntity.getTag("Bees")).tagCount()
                : 0;
    }

    /**
     * The match is position plus block-entity type, which a same-type replacement satisfies exactly, so a chest broken
     * and replaced without ever being opened would otherwise inherit the archived contents of the chest that stood
     * there.
     */
    @Test
    void aPositionThatWasReplacedCarriesNothingForward() {
        NBTTagCompound onDisk = chunkTagWith(chest(3, 64, 7, "minecraft:diamond"));
        NBTTagCompound fresh = chunkTagWith(chest(3, 64, 7));
        LongSet replaced = ChunkMerge.capturedPositions(ImmutableList.of(new BlockPos(3, 64, 7)));

        assertEquals(0, ChunkMerge.merge(onDisk, fresh, ChunkMerge.occupancyMap(), LongSets.EMPTY_SET, replaced),
                "the block on disk is the one the placement replaced, so none of it is this block's");
        assertEquals(0, itemCount(findByPos(fresh, 3, 64, 7)),
                "and the chest now standing there stays as empty as the client saw it");
    }

    @Test
    void aPositionNoPlacementTouchedStillCarriesForward() {
        NBTTagCompound onDisk = chunkTagWith(chest(3, 64, 7, "minecraft:diamond"));
        NBTTagCompound fresh = chunkTagWith(chest(3, 64, 7));
        LongSet replaced = ChunkMerge.capturedPositions(ImmutableList.of(new BlockPos(9, 64, 9)));

        assertEquals(1, ChunkMerge.merge(onDisk, fresh, ChunkMerge.occupancyMap(), LongSets.EMPTY_SET, replaced),
                "a placement elsewhere in the chunk says nothing about this position");
        assertEquals(1, itemCount(findByPos(fresh, 3, 64, 7)),
                "so a re-walk keeps what an earlier visit archived here");
    }

    @Test
    void anEmptyFreshChestCarriesForwardTheOnDiskContents() {
        NBTTagCompound onDisk = chunkTagWith(chest(10, 70, 20, "minecraft:diamond", "minecraft:gold_ingot"));
        NBTTagCompound fresh = chunkTagWith(chest(10, 70, 20)); // re-walked, never re-opened: empty

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(1, mergeBacks, "one container carried forward");
        assertEquals(2, itemCount(findByPos(fresh, 10, 70, 20)), "the prior contents survive the re-walk");
    }

    @Test
    void aRecapturedRichChestKeepsTheFresherContents() {
        NBTTagCompound onDisk = chunkTagWith(chest(10, 70, 20, "minecraft:dirt"));
        NBTTagCompound fresh = chunkTagWith(chest(10, 70, 20, "minecraft:diamond", "minecraft:emerald"));

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(0, mergeBacks, "fresh is already rich, nothing carried back");
        assertEquals(2, itemCount(findByPos(fresh, 10, 70, 20)), "the fresher capture wins");
    }

    @Test
    void freshTerrainIsAuthoritativeForBlockEntitiesRemovedSinceThePriorSession() {
        NBTTagCompound onDisk = chunkTagWith(chest(10, 70, 20, "minecraft:diamond"));
        NBTTagCompound fresh = chunkTagWith();

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(0, mergeBacks);
        assertTrue(((NBTTagList) fresh.getCompoundTag("Level").getTag("TileEntities")).isEmpty(),
                "a removed container is not resurrected");
    }

    @Test
    void aLecternBookAndPageCarryForwardWhenFreshHasNone() {
        NBTTagCompound onDisk = BlockEntityFixtures.malformedChunkTagWith(lectern(5, 64, 5, true, 7));
        NBTTagCompound fresh = chunkTagWith(lectern(5, 64, 5, false, 0));

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(1, mergeBacks);
        NBTTagCompound merged = findByPos(fresh, 5, 64, 5);
        assertTrue(merged.getTag("Book") instanceof NBTTagCompound, "the prior book survives");
        assertEquals(7, (merged.hasKey("Page") ? merged.getInteger("Page") : -1), "and its page");
    }

    @Test
    void aJukeboxDiscCarriesForwardWhenFreshHasNone() {
        NBTTagCompound onDisk = chunkTagWith(jukeboxWithDisc(3, 65, 4, "minecraft:record_cat"));
        NBTTagCompound fresh = chunkTagWith(jukebox(3, 65, 4)); // re-walked, never re-interacted: no disc client-side

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(1, mergeBacks, "one jukebox disc carried forward");
        NBTTagCompound merged = findByPos(fresh, 3, 65, 4);
        assertEquals("minecraft:record_cat", discId(merged), "the prior disc survives the re-walk");
    }

    @Test
    void aReInsertedJukeboxDiscKeepsTheFresherDisc() {
        NBTTagCompound onDisk = chunkTagWith(jukeboxWithDisc(3, 65, 4, "minecraft:record_cat"));
        NBTTagCompound fresh = chunkTagWith(jukeboxWithDisc(3, 65, 4, "minecraft:record_13"));

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(0, mergeBacks, "a single-slot jukebox has no sibling to clobber; the fresher disc wins");
        assertEquals("minecraft:record_13", discId(findByPos(fresh, 3, 65, 4)), "the re-inserted disc is kept");
    }

    @Test
    void aTypeChangedJukeboxDiscIsNotGhostedIntoTheReplacementChest() {
        NBTTagCompound onDisk = chunkTagWith(jukeboxWithDisc(3, 65, 4, "minecraft:record_cat"));
        NBTTagCompound fresh = chunkTagWith(chest(3, 65, 4));

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(0, mergeBacks, "the disc must not ghost into a chest at the same position");
        assertFalse(findByPos(fresh, 3, 65, 4).getTag("RecordItem") instanceof NBTTagCompound,
                "the replacement chest has no disc");
    }

    @Test
    void aBeehiveOccupantsCarryForwardWhenFreshHasNone() {
        NBTTagCompound onDisk = BlockEntityFixtures.malformedChunkTagWith(beehiveWithBees(8, 72, 1, 3));
        NBTTagCompound fresh = chunkTagWith(beehive(8, 72, 1)); // re-walked: the client carries no occupants

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(1, mergeBacks, "one beehive's occupants carried forward");
        assertEquals(3, beeCount(findByPos(fresh, 8, 72, 1)), "the prior bees survive the re-walk");
    }

    @Test
    void aRePlacedBeehiveKeepsTheFresherOccupants() {
        NBTTagCompound onDisk = BlockEntityFixtures.malformedChunkTagWith(beehiveWithBees(8, 72, 1, 3));
        NBTTagCompound fresh = BlockEntityFixtures.malformedChunkTagWith(beehiveWithBees(8, 72, 1, 1));

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(0, mergeBacks, "the atomically captured fresh occupants win; no partial-list clobber");
        assertEquals(1, beeCount(findByPos(fresh, 8, 72, 1)), "the re-placed hive's occupants are kept");
    }

    @Test
    void anEmptyDiskBeesListIsNotCarried() {
        NBTTagCompound onDisk = BlockEntityFixtures.malformedChunkTagWith(beehiveWithBees(2, 64, 2, 0));
        NBTTagCompound fresh = chunkTagWith(beehive(2, 64, 2));

        assertEquals(0, ChunkMerge.merge(onDisk, fresh), "an empty disk bees list is not carried");
        assertEquals(0, beeCount(findByPos(fresh, 2, 64, 2)), "the re-walked hive stays empty");
    }

    @Test
    void bothEmptyStaysEmptyAndCountsNothing() {
        NBTTagCompound onDisk = chunkTagWith(chest(1, 64, 1));
        NBTTagCompound fresh = chunkTagWith(chest(1, 64, 1));

        assertEquals(0, ChunkMerge.merge(onDisk, fresh));
        assertFalse(findByPos(fresh, 1, 64, 1).getTag("Items") instanceof NBTTagList
                && !((NBTTagList) findByPos(fresh, 1, 64, 1).getTag("Items")).isEmpty());
    }

    @Test
    void onlyTheMatchingPositionCarriesForward() {
        NBTTagCompound onDisk = chunkTagWith(
                chest(1, 64, 1, "minecraft:diamond"),
                chest(2, 64, 2, "minecraft:gold_ingot"));
        NBTTagCompound fresh = chunkTagWith(chest(1, 64, 1), chest(2, 64, 2, "minecraft:emerald"));

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(1, mergeBacks, "only the empty re-captured chest carries forward");
        assertEquals(1, itemCount(findByPos(fresh, 1, 64, 1)), "the prior diamond carried back");
        assertEquals(1, itemCount(findByPos(fresh, 2, 64, 2)), "the rich one kept its fresh emerald");
    }

    @Test
    void aTypeChangedContainerIsNewAndEmptyNotGhosted() {
        NBTTagCompound onDisk = chunkTagWith(chest(10, 70, 20, "minecraft:diamond", "minecraft:gold_ingot"));
        NBTTagCompound fresh = chunkTagWith(furnace(10, 70, 20));

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(0, mergeBacks, "the chest's items must not ghost into a furnace at the same position");
        assertFalse(findByPos(fresh, 10, 70, 20).getTag("Items") instanceof NBTTagList
                && !((NBTTagList) findByPos(fresh, 10, 70, 20).getTag("Items")).isEmpty(),
                "the replacement furnace stays empty, not the chest's 27 slots");
    }

    @Test
    void aTypeChangedLecternBookIsNotGhostedIntoTheReplacementChest() {
        NBTTagCompound onDisk = BlockEntityFixtures.malformedChunkTagWith(lectern(5, 64, 5, true, 7));
        NBTTagCompound fresh = chunkTagWith(chest(5, 64, 5));

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(0, mergeBacks, "the lectern's book must not ghost into a chest at the same position");
        assertFalse(findByPos(fresh, 5, 64, 5).getTag("Book") instanceof NBTTagCompound,
                "the replacement chest has no book");
    }

    @Test
    void aRevisitReflectsPlacedBlockEntitiesAndCarriesTheSurvivingContainerForward() {
        NBTTagCompound onDisk = chunkTagWith(chest(10, 70, 20, "minecraft:diamond"));
        NBTTagCompound fresh = chunkTagWith(chest(10, 70, 20), furnace(11, 70, 20));

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(1, mergeBacks, "only the surviving chest carries forward");
        assertEquals(1, itemCount(findByPos(fresh, 10, 70, 20)), "the chest keeps its earlier-saved diamond");
        assertFalse(findByPos(fresh, 11, 70, 20).getTag("Items") instanceof NBTTagList
                && !((NBTTagList) findByPos(fresh, 11, 70, 20).getTag("Items")).isEmpty(),
                "the newly placed furnace is present and empty (the revisit change is reflected)");
    }

    @Test
    void onDiskLightNeverCarriesForward() {
        NBTTagCompound onDisk = chunkTagWith(chest(10, 70, 20, "minecraft:diamond"));
        onDisk.setBoolean("isLightOn", true);
        NBTTagList onDiskSections = new NBTTagList();
        NBTTagCompound onDiskSection = new NBTTagCompound();
        onDiskSection.setByte("Y", (byte) 0);
        onDiskSection.setByteArray("BlockLight", new byte[2048]);
        onDiskSections.appendTag(onDiskSection);
        onDisk.setTag("sections", onDiskSections);

        NBTTagCompound fresh = chunkTagWith(chest(10, 70, 20));
        NBTTagList freshSections = new NBTTagList();
        NBTTagCompound freshSection = new NBTTagCompound();
        freshSection.setByte("Y", (byte) 0);
        freshSections.appendTag(freshSection);
        fresh.setTag("sections", freshSections);

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(1, mergeBacks, "the chest must carry forward, proving merge ran its real path");
        assertFalse(fresh.getBoolean("isLightOn"), "on-disk isLightOn must not carry onto a gate-false fresh chunk");
        boolean anyLightCarried = false;
        for (NBTBase sectionTag : fresh.getTagList("sections", 10)) {
            NBTTagCompound section = (NBTTagCompound) sectionTag;
            if (section.hasKey("BlockLight", 7) || section.hasKey("SkyLight", 7)) {
                anyLightCarried = true;
            }
        }
        assertFalse(anyLightCarried, "on-disk light layers must not carry onto fresh sections");
    }

    @Test
    void aChunkWithNoFreshBlockEntitiesDoesNothing() {
        NBTTagCompound onDisk = chunkTagWith(chest(1, 64, 1, "minecraft:diamond"));
        NBTTagCompound fresh = new NBTTagCompound();

        assertEquals(0, ChunkMerge.merge(onDisk, fresh));
    }

    /**
     * A chiseled bookshelf's saved tag. No block on this band hosts the type, so it has no producer to take a shape
     * from.
     */
    private static NBTTagCompound bookshelf(int x, int y, int z, int... slots) {
        NBTTagCompound blockEntity = unhostedBlockEntity(ChunkMerge.CHISELED_BOOKSHELF_ID, x, y, z);
        String[] books = new String[slots.length];
        Arrays.fill(books, "minecraft:written_book");
        blockEntity.setTag("Items", ItemFixtures.itemsAtSlots(slots, books));
        return blockEntity;
    }

    private static NBTTagCompound bookshelfChunk(NBTTagCompound... blockEntities) {
        return BlockEntityFixtures.malformedChunkTagWith(blockEntities);
    }

    /**
     * The slots an Items list names, in list order and WITH duplicates. A set would hide the one corruption this axis
     * can produce: two entries for one slot, where vanilla's load does a last-write-wins set and the stale entry
     * therefore beats the fresher one.
     */
    private static List<Integer> slotsOf(NBTTagCompound blockEntity) {
        List<Integer> slots = new ArrayList<>();
        if (blockEntity.getTag("Items") instanceof NBTTagList) {
            NBTTagList items = (NBTTagList) blockEntity.getTag("Items");
            for (int i = 0; i < items.tagCount(); i++) {
                NBTTagCompound entry = (NBTTagCompound) items.get(i);
                slots.add((int) (entry.hasKey("Slot") ? entry.getByte("Slot") : (byte) -1));
            }
        }
        return slots;
    }

    private static List<Integer> sortedSlotsOf(NBTTagCompound blockEntity) {
        List<Integer> slots = new ArrayList<>(slotsOf(blockEntity));
        Collections.sort(slots);
        return slots;
    }

    private static NBTTagCompound brewingStand(int x, int y, int z, short brewTime, byte fuel) {
        NBTTagCompound blockEntity = blockEntity("minecraft:brewing_stand", x, y, z);
        blockEntity.setShort("BrewTime", brewTime);
        blockEntity.setByte("Fuel", fuel);
        return blockEntity;
    }

    /** A brewing stand as the client re-captures one it never opened: the keys present, at their defaults. */
    private static NBTTagCompound freshBrewingStand(int x, int y, int z) {
        return brewingStand(x, y, z, (short) 0, (byte) 0);
    }

    @Test
    void aBookshelfInsertUnionsWithTheBooksAlreadyOnDisk() {
        NBTTagCompound onDisk = bookshelfChunk(bookshelf(4, 64, 9, 0, 1, 2));
        NBTTagCompound fresh = bookshelfChunk(bookshelf(4, 64, 9, 3));

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(1, mergeBacks, "the shelf carried forward");
        assertEquals(ImmutableList.of(0, 1, 2, 3), sortedSlotsOf(findByPos(fresh, 4, 64, 9)),
                "the three books already on disk survive beside the fourth");
    }

    @Test
    void aBookshelfSlotCapturedTwiceKeepsTheFresherBook() {
        NBTTagCompound onDisk = bookshelfChunk(bookshelf(4, 64, 9, 0, 1));
        NBTTagCompound freshShelf = bookshelf(4, 64, 9);
        freshShelf.setTag("Items", ItemFixtures.itemsAtSlots(new int[] { 1 }, "minecraft:enchanted_book"));
        NBTTagCompound fresh = bookshelfChunk(freshShelf);

        int mergeBacks = ChunkMerge.merge(onDisk, fresh);

        assertEquals(1, mergeBacks, "slot 0 carried forward");
        assertEquals(ImmutableList.of(0, 1), sortedSlotsOf(findByPos(fresh, 4, 64, 9)),
                "both slots present, and exactly once each: a duplicated slot would let the stale disk book "
                        + "overwrite the fresher one, since vanilla's load is a last-write-wins set");
        NBTTagList merged = (NBTTagList) findByPos(fresh, 4, 64, 9).getTag("Items");
        boolean slot1IsFresherBook = false;
        for (NBTBase entryTag : merged) {
            NBTTagCompound entry = (NBTTagCompound) entryTag;
            if ((entry.hasKey("Slot") ? entry.getByte("Slot") : (byte) -1) == 1
                    && "minecraft:enchanted_book".equals(entry.getString("id"))) {
                slot1IsFresherBook = true;
            }
        }
        assertTrue(slot1IsFresherBook, "the slot captured this session keeps the fresher book");
    }

    @Test
    void anEmptyFreshBookshelfStillCarriesTheWholeDiskList() {
        NBTTagCompound onDisk = bookshelfChunk(bookshelf(4, 64, 9, 0, 1, 2));
        NBTTagCompound fresh = bookshelfChunk(bookshelf(4, 64, 9)); // re-walked, no insert this pass

        assertEquals(1, ChunkMerge.merge(onDisk, fresh));
        assertEquals(ImmutableList.of(0, 1, 2), sortedSlotsOf(findByPos(fresh, 4, 64, 9)),
                "a plain re-walk loses nothing");
    }

    @Test
    void anOnDiskBookshelfHoldingNoBooksCarriesNothingAndCountsNothing() {
        NBTTagCompound onDisk = bookshelfChunk(bookshelf(4, 64, 9));
        NBTTagCompound fresh = bookshelfChunk(bookshelf(4, 64, 9, 3));

        assertEquals(0, ChunkMerge.merge(onDisk, fresh), "an empty on-disk shelf carries nothing");
        assertEquals(Collections.singletonList(3), sortedSlotsOf(findByPos(fresh, 4, 64, 9)),
                "and the fresh insert stands alone");
    }

    @Test
    void aBookshelfOpenedThisWriteStillUnionsTheBooksAlreadyOnDisk() {
        NBTTagCompound onDisk = bookshelfChunk(bookshelf(4, 64, 9, 0, 1, 2));
        NBTTagCompound fresh = bookshelfChunk(bookshelf(4, 64, 9, 3));
        LongSet opened = ChunkMerge.capturedPositions(ImmutableList.of(new BlockPos(4, 64, 9)));

        assertEquals(1, ChunkMerge.merge(onDisk, fresh, ChunkMerge.occupancyMap(), opened, LongSets.EMPTY_SET),
                "the shelf carries forward even though this write captured a slot of it");
        assertEquals(ImmutableList.of(0, 1, 2, 3), sortedSlotsOf(findByPos(fresh, 4, 64, 9)),
                "the three books an earlier flush saved survive beside the fourth");
    }

    @Test
    void aFreshBlockEntityWithNoCompletePositionCarriesNothing() {
        NBTTagCompound onDisk = chunkTagWith(chest(10, 70, 20, "minecraft:diamond", "minecraft:gold_ingot"));
        NBTTagCompound positionless = chest(10, 70, 20);
        positionless.removeTag("y");
        NBTTagCompound fresh = BlockEntityFixtures.malformedChunkTagWith(positionless);

        assertEquals(0, ChunkMerge.merge(onDisk, fresh), "no position, no carry-forward");
        assertEquals(0,
                itemCount(((NBTTagList) fresh.getCompoundTag("Level").getTag("TileEntities")).getCompoundTagAt(0)),
                "and the on-disk contents are not written onto it");
    }

    @Test
    void aPartlyEmptiedChestDoesNotResurrectTheItemsTakenOutOfIt() {
        NBTTagCompound onDisk = chunkTagWith(chest(10, 70, 20, "minecraft:diamond", "minecraft:gold_ingot"));
        NBTTagCompound fresh = chunkTagWith(chest(10, 70, 20, "minecraft:dirt"));

        assertEquals(0, ChunkMerge.merge(onDisk, fresh), "nothing carried back into a re-opened chest");
        assertEquals(1, itemCount(findByPos(fresh, 10, 70, 20)), "only what the re-open saw is kept");
    }

    @Test
    void aChestOpenedThisWriteAndFoundEmptyIsWrittenEmpty() {
        NBTTagCompound onDisk = chunkTagWith(chest(10, 70, 20, "minecraft:diamond", "minecraft:gold_ingot"));
        NBTTagCompound fresh = chunkTagWith(BlockEntityFixtures.seenEmptyChest(ChunkMerge.CHEST_ID, 10, 70, 20));
        LongSet opened = ChunkMerge.capturedPositions(ImmutableList.of(new BlockPos(10, 70, 20)));

        assertEquals(0, ChunkMerge.merge(onDisk, fresh, ChunkMerge.occupancyMap(), opened, LongSets.EMPTY_SET),
                "an opened menu is ground truth for every slot, so nothing carries back over it");
        NBTTagCompound merged = findByPos(fresh, 10, 70, 20);
        assertFalse(merged.hasKey("Items"), "the chest stays saved without its item list");
        assertEquals(0, itemCount(merged), "so the items the player watched leave stay gone");
    }

    @Test
    void aChestSavedWithoutItsItemListIsSeenEmpty() {
        String id = ChunkMerge.CHEST_ID;
        assertTrue(ChunkMerge.isSeenEmptyChest(BlockEntityFixtures.seenEmptyChest(id, 0, 0, 0)),
                id + " saved without its item list is seen empty");
        assertFalse(ChunkMerge.isSeenEmptyChest(blockEntity(id, 0, 0, 0)),
                id + " as the client saves one it never opened, with an empty item list, is not");
        assertFalse(ChunkMerge.isSeenEmptyChest(container(id, 0, 0, 0, "minecraft:diamond")),
                id + " holding a diamond is not");
        NBTTagCompound lootChest = BlockEntityFixtures.seenEmptyChest(id, 0, 0, 0);
        lootChest.setString("LootTable", "minecraft:chests/simple_dungeon");
        assertFalse(ChunkMerge.isSeenEmptyChest(lootChest), id + " carrying a loot table is not");
        NBTTagCompound shulkerBox = blockEntity("minecraft:shulker_box", 0, 0, 0);
        assertFalse(shulkerBox.hasKey("Items"), "guard: vanilla saves an empty shulker box without its item list");
        assertFalse(ChunkMerge.isSeenEmptyChest(shulkerBox), "a block entity of another kind is not");
    }

    @Test
    void aSeenEmptyChestStaysSeenEmptyWhenWrittenAgainUnopened() {
        NBTTagCompound onDisk = chunkTagWith(BlockEntityFixtures.seenEmptyChest(ChunkMerge.CHEST_ID, 10, 70, 20));
        NBTTagCompound fresh = chunkTagWith(chest(10, 70, 20));

        assertEquals(0,
                ChunkMerge.merge(onDisk, fresh, ChunkMerge.occupancyMap(), LongSets.EMPTY_SET, LongSets.EMPTY_SET),
                "keeping the shape carries no contents, so the merge counts nothing");
        assertFalse(findByPos(fresh, 10, 70, 20).hasKey("Items"),
                "the chest an earlier write saw empty is written seen empty again");
    }

    @Test
    void aNeverOpenedChestKeepsItsEmptyItemList() {
        NBTTagCompound onDisk = chunkTagWith(chest(10, 70, 20));
        NBTTagCompound fresh = chunkTagWith(chest(10, 70, 20));

        ChunkMerge.merge(onDisk, fresh, ChunkMerge.occupancyMap(), LongSets.EMPTY_SET, LongSets.EMPTY_SET);

        assertEquals(new NBTTagList(), findByPos(fresh, 10, 70, 20).getTag("Items"),
                "a chest no write opened keeps the empty list the client saved it with");
    }

    @Test
    void aSeenEmptyChestThePlayerPlacedOverIsWrittenNeverOpened() {
        NBTTagCompound onDisk = chunkTagWith(BlockEntityFixtures.seenEmptyChest(ChunkMerge.CHEST_ID, 10, 70, 20));
        NBTTagCompound fresh = chunkTagWith(chest(10, 70, 20));
        LongSet replaced = ChunkMerge.capturedPositions(ImmutableList.of(new BlockPos(10, 70, 20)));

        ChunkMerge.merge(onDisk, fresh, ChunkMerge.occupancyMap(), LongSets.EMPTY_SET, replaced);

        assertEquals(new NBTTagList(), findByPos(fresh, 10, 70, 20).getTag("Items"),
                "the chest placed over the seen-empty one was never opened");
    }

    @Test
    void aSeenEmptyChestReplacedByAnotherKindIsWrittenNeverOpened() {
        NBTTagCompound onDisk = chunkTagWith(BlockEntityFixtures.seenEmptyChest(ChunkMerge.CHEST_ID, 10, 70, 20));
        NBTTagCompound furnace = blockEntity("minecraft:furnace", 10, 70, 20);
        assertEquals(new NBTTagList(), furnace.getTag("Items"),
                "guard: vanilla saves an empty furnace with its item list");
        NBTTagCompound fresh = chunkTagWith(furnace);

        ChunkMerge.merge(onDisk, fresh, ChunkMerge.occupancyMap(), LongSets.EMPTY_SET, LongSets.EMPTY_SET);

        assertEquals(new NBTTagList(), findByPos(fresh, 10, 70, 20).getTag("Items"),
                "a furnace now standing where the chest was seen empty was never opened");
    }

    @Test
    void aSeenEmptyChestOpenedThisWriteWithNothingLandedIsWrittenNeverOpened() {
        NBTTagCompound onDisk = chunkTagWith(BlockEntityFixtures.seenEmptyChest(ChunkMerge.CHEST_ID, 10, 70, 20));
        NBTTagCompound fresh = chunkTagWith(chest(10, 70, 20));
        LongSet opened = ChunkMerge.capturedPositions(ImmutableList.of(new BlockPos(10, 70, 20)));

        ChunkMerge.merge(onDisk, fresh, ChunkMerge.occupancyMap(), opened, LongSets.EMPTY_SET);

        assertEquals(new NBTTagList(), findByPos(fresh, 10, 70, 20).getTag("Items"),
                "an open whose fold failed decides the chest, not the disk");
    }

    @Test
    void aSeenEmptyChestWrittenAgainWithItemsKeepsThem() {
        NBTTagCompound onDisk = chunkTagWith(BlockEntityFixtures.seenEmptyChest(ChunkMerge.CHEST_ID, 10, 70, 20));
        NBTTagCompound fresh = chunkTagWith(chest(10, 70, 20, "minecraft:diamond"));

        ChunkMerge.merge(onDisk, fresh, ChunkMerge.occupancyMap(), LongSets.EMPTY_SET, LongSets.EMPTY_SET);

        assertEquals(1, itemCount(findByPos(fresh, 10, 70, 20)), "the diamond the chest now holds stays");
    }

    @Test
    void anOpenAtOnePositionSaysNothingAboutItsNeighbor() {
        NBTTagCompound onDisk = chunkTagWith(
                chest(1, 64, 1, "minecraft:diamond"),
                chest(2, 64, 2, "minecraft:emerald"));
        NBTTagCompound fresh = chunkTagWith(chest(1, 64, 1), chest(2, 64, 2));
        LongSet opened = ChunkMerge.capturedPositions(ImmutableList.of(new BlockPos(1, 64, 1)));

        assertEquals(1, ChunkMerge.merge(onDisk, fresh, ChunkMerge.occupancyMap(), opened, LongSets.EMPTY_SET),
                "one carry-forward, and it is the neighbor's rather than the opened chest's");
        assertEquals(0, itemCount(findByPos(fresh, 1, 64, 1)), "the chest this write saw empty stays empty");
        assertEquals(1, itemCount(findByPos(fresh, 2, 64, 2)),
                "and the chest it never opened keeps what an earlier write archived");
    }

    @Test
    void aReOpenedBrewingStandKeepsItsFresherState() {
        NBTTagCompound onDisk = chunkTagWith(brewingStand(6, 64, 6, (short) 220, (byte) 12));
        NBTTagCompound fresh = chunkTagWith(brewingStand(6, 64, 6, (short) 60, (byte) 0));
        LongSet reopened = ChunkMerge.capturedPositions(ImmutableList.of(new BlockPos(6, 64, 6)));

        assertEquals(0, ChunkMerge.merge(onDisk, fresh, ChunkMerge.occupancyMap(), reopened, LongSets.EMPTY_SET),
                "the fresh open is authoritative");
        NBTTagCompound merged = findByPos(fresh, 6, 64, 6);
        assertEquals((short) 60, merged.getShort("BrewTime"));
        assertEquals((byte) 0, (merged.hasKey("Fuel") ? merged.getByte("Fuel") : (byte) -1),
                "a re-open that saw the stand out of fuel keeps that, rather than inheriting the stale fuel");
    }

    @Test
    void aBrewingStandKeepsItsBrewTimeAndFuelAcrossAnyRewrite() {
        NBTTagCompound onDisk = chunkTagWith(brewingStand(7, 64, 7, (short) 220, (byte) 12));
        NBTTagCompound fresh = chunkTagWith(freshBrewingStand(7, 64, 7));

        assertEquals(1, ChunkMerge.merge(onDisk, fresh));
        NBTTagCompound merged = findByPos(fresh, 7, 64, 7);
        assertEquals((short) 220, (merged.hasKey("BrewTime") ? merged.getShort("BrewTime") : (short) -1),
                "a mid-brew stand does not restart");
        assertEquals((byte) 12, (merged.hasKey("Fuel") ? merged.getByte("Fuel") : (byte) -1),
                "and keeps its blaze powder");
    }

    @Test
    void aBookTakenOutBetweenVisitsIsNotWrittenBackIntoAnEmptySlot() {
        NBTTagCompound onDisk = bookshelfChunk(bookshelf(4, 64, 9, 0, 1, 2));
        NBTTagCompound fresh = bookshelfChunk(bookshelf(4, 64, 9, 3));
        Long2IntOpenHashMap occupancy = ChunkMerge.occupancyMap();
        occupancy.put(new BlockPos(4, 64, 9).toLong(), 0b1110); // slot 0 emptied since; 1, 2 and 3 occupied

        int mergeBacks = ChunkMerge.merge(onDisk, fresh, occupancy, LongSets.EMPTY_SET, LongSets.EMPTY_SET);

        assertEquals(1, mergeBacks, "the shelf still carries the slots that are still occupied");
        assertEquals(ImmutableList.of(1, 2, 3), sortedSlotsOf(findByPos(fresh, 4, 64, 9)),
                "slot 0 is dropped because the block-state says it is empty");
    }

    @Test
    void aBookshelfWithNoRecordedOccupancyKeepsEveryOnDiskSlot() {
        NBTTagCompound onDisk = bookshelfChunk(bookshelf(4, 64, 9, 0, 1, 2));
        NBTTagCompound fresh = bookshelfChunk(bookshelf(4, 64, 9, 3));

        assertEquals(1,
                ChunkMerge.merge(onDisk, fresh, ChunkMerge.occupancyMap(), LongSets.EMPTY_SET, LongSets.EMPTY_SET));
        assertEquals(ImmutableList.of(0, 1, 2, 3), sortedSlotsOf(findByPos(fresh, 4, 64, 9)));
    }

    @Test
    void aBookshelfNotNamedByTheOccupancyMapKeepsEveryOnDiskSlot() {
        // The unknown-occupancy fallback has to survive a map that names OTHER positions.
        NBTTagCompound onDisk = bookshelfChunk(bookshelf(4, 64, 9, 0, 1, 2));
        NBTTagCompound fresh = bookshelfChunk(bookshelf(4, 64, 9, 3));
        Long2IntOpenHashMap occupancy = ChunkMerge.occupancyMap();
        occupancy.put(new BlockPos(11, 70, 2).toLong(), 0b1);

        assertEquals(1, ChunkMerge.merge(onDisk, fresh, occupancy, LongSets.EMPTY_SET, LongSets.EMPTY_SET));
        assertEquals(ImmutableList.of(0, 1, 2, 3), sortedSlotsOf(findByPos(fresh, 4, 64, 9)),
                "an unrecorded position falls back to keeping every slot, not to keeping none");
    }

    @Test
    void aFreshStateCaptureIsNotOverwrittenEvenWhenItsPositionWasNotNamed() {
        // The defensive half of the scalar carry. Both state keys are non-default here, so nothing at all is left for
        // the carry to do and the count says so; with one of them at its default that key carries, and the count could
        // not tell the two halves apart.
        NBTTagCompound onDisk = chunkTagWith(brewingStand(6, 64, 6, (short) 220, (byte) 12));
        NBTTagCompound fresh = chunkTagWith(brewingStand(6, 64, 6, (short) 180, (byte) 7));

        assertEquals(0,
                ChunkMerge.merge(onDisk, fresh, ChunkMerge.occupancyMap(), LongSets.EMPTY_SET, LongSets.EMPTY_SET),
                "a block entity whose every field is its own capture is not a carry-forward");

        NBTTagCompound merged = findByPos(fresh, 6, 64, 6);
        assertEquals((short) 180, merged.getShort("BrewTime"), "the fresh non-default capture stands");
        assertEquals((byte) 7, (merged.hasKey("Fuel") ? merged.getByte("Fuel") : (byte) -1),
                "and so does the value it captured beside it");
    }

    @Test
    void hasCapturedContentRejectsOpenTimeStateAlone() {
        // A brewing stand carries state on every visit once opened; counting it as content would tell the resume
        // outline the container was recovered when nothing of its contents was.
        assertFalse(ChunkMerge.hasCapturedContent(brewingStand(0, 0, 0, (short) 20, (byte) 3)),
                "a brewing stand's ticks and fuel are not captured content");
    }

    @Test
    void hasCapturedContentRecognizesFilledContainerAndLecternBook() {
        assertTrue(ChunkMerge.hasCapturedContent(chest(0, 0, 0, "minecraft:diamond")), "a filled chest is content");
        assertTrue(ChunkMerge.hasCapturedContent(lectern(0, 0, 0, true, 3)), "a lectern with a book is content");
    }

    @Test
    void hasCapturedContentRejectsEmptyContainerOrBooklessLectern() {
        assertFalse(ChunkMerge.hasCapturedContent(chest(0, 0, 0)), "an empty chest is not content");
        assertFalse(ChunkMerge.hasCapturedContent(lectern(0, 0, 0, false, 0)), "a bookless lectern is not content");
    }

    @Test
    void hasCapturedContentRecognizesJukeboxDiscAndBeehiveBees() {
        assertTrue(ChunkMerge.hasCapturedContent(jukeboxWithDisc(0, 0, 0, "minecraft:record_cat")),
                "a jukebox with a disc is content");
        assertTrue(ChunkMerge.hasCapturedContent(beehiveWithBees(0, 0, 0, 2)), "a beehive with bees is content");
    }

    @Test
    void hasCapturedContentRejectsEmptyJukeboxOrBeehive() {
        assertFalse(ChunkMerge.hasCapturedContent(jukebox(0, 0, 0)), "an empty jukebox is not content");
        assertFalse(ChunkMerge.hasCapturedContent(beehive(0, 0, 0)), "an empty beehive is not content");
        assertFalse(ChunkMerge.hasCapturedContent(beehiveWithBees(0, 0, 0, 0)),
                "a beehive whose bees list is present but empty is not content");
    }
}
