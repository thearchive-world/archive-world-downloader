// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.JukeboxBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.impl.ContainerSinkImpl;
import world.thearchive.wdl.testsupport.BlockEntityFixtures;
import world.thearchive.wdl.testsupport.ItemFixtures;
import world.thearchive.wdl.testsupport.SyntheticChunks;
import world.thearchive.wdl.testsupport.TestRegistries;

class InteractionStashMergeTest {
    private static RegistryAccess registries;
    private final ContainerSink sink = new ContainerSinkImpl();

    @BeforeAll
    static void bootstrapVanilla() {
        registries = TestRegistries.frozen();
    }

    private static InteractionCapture plainCapture(ContainerSink sink, RegistryAccess registries) {
        return plainCapture(sink, registries, chunk -> true);
    }

    private static InteractionCapture plainCapture(ContainerSink sink, RegistryAccess registries,
            InteractionCapture.ChunkCaptureGate gate) {
        return new InteractionCapture(sink, registries, gate, (posKey, slot, occupiedMask) -> {},
                (posKey, blockTypeId) -> {}, posKey -> {}, posKey -> {});
    }

    private CompoundTag itemsHolder(int slot, ItemStack stack) {
        NonNullList<ItemStack> items = NonNullList.withSize(27, ItemStack.EMPTY);
        items.set(slot, stack);
        return sink.captureItems(items, registries);
    }

    private static NonNullList<ItemStack> readItems(CompoundTag holder, int size) {
        NonNullList<ItemStack> back = NonNullList.withSize(size, ItemStack.EMPTY);
        ContainerHelper.loadAllItems(holder, back);
        return back;
    }

    private static ItemStack shulkerHolding(ItemStack... contents) {
        ItemStack shulker = new ItemStack(Items.SHULKER_BOX);
        CompoundTag blockEntityTag = new CompoundTag();
        blockEntityTag.put("Items", ItemFixtures.items(contents));
        shulker.getOrCreateTag().put("BlockEntityTag", blockEntityTag);
        return shulker;
    }

    private static ItemStack beehiveWithBees(int... ticksInHive) {
        ItemStack hive = new ItemStack(Items.BEEHIVE);
        CompoundTag blockEntityTag = new CompoundTag();
        blockEntityTag.put("Bees", BlockEntityFixtures.bees(ticksInHive));
        hive.getOrCreateTag().put("BlockEntityTag", blockEntityTag);
        return hive;
    }

    @Test
    void shulkerWithBlockPresentKeepsTheItemsHolder() {
        CompoundTag holder = itemsHolder(2, new ItemStack(Items.EMERALD, 7));
        InteractionCapture.HolderCandidate candidate = new InteractionCapture.HolderCandidate(
                InteractionCapture.InteractionKind.SHULKER, holder);

        Optional<CompoundTag> confirmed = InteractionCapture.confirm(Blocks.SHULKER_BOX.defaultBlockState(), candidate);

        assertTrue(confirmed.isPresent(), "a shulker present at the pos confirms the placement");
        assertSame(holder, confirmed.get(), "the confirmed shulker holder is the captured Items holder unchanged");
        assertEquals(Items.EMERALD, readItems(confirmed.get(), 27).get(2).getItem());
    }

    @Test
    void jukeboxWithRecordKeepsTheRecordHolder() {
        CompoundTag holder = InteractionCapture.captureRecordItem(new ItemStack(Items.MUSIC_DISC_CAT));
        InteractionCapture.HolderCandidate candidate = new InteractionCapture.HolderCandidate(
                InteractionCapture.InteractionKind.JUKEBOX, holder);

        BlockState withRecord = Blocks.JUKEBOX.defaultBlockState().setValue(JukeboxBlock.HAS_RECORD, true);
        Optional<CompoundTag> confirmed = InteractionCapture.confirm(withRecord, candidate);

        assertTrue(confirmed.isPresent(), "HAS_RECORD true confirms the inserted disc");
        assertSame(holder, confirmed.get());
    }

    @Test
    void beehiveWithBlockPresentKeepsTheBeesHolder() {
        CompoundTag holder = InteractionCapture.captureBees(BlockEntityFixtures.bees(120));
        InteractionCapture.HolderCandidate candidate = new InteractionCapture.HolderCandidate(
                InteractionCapture.InteractionKind.BEEHIVE, holder);

        Optional<CompoundTag> confirmed = InteractionCapture.confirm(Blocks.BEEHIVE.defaultBlockState(), candidate);

        assertTrue(confirmed.isPresent(), "a beehive present at the pos confirms the placement");
        assertSame(holder, confirmed.get());
    }

    @Test
    void shulkerDiscardedWhenBlockAbsent() {
        CompoundTag holder = itemsHolder(0, new ItemStack(Items.DIAMOND));
        InteractionCapture.HolderCandidate candidate = new InteractionCapture.HolderCandidate(
                InteractionCapture.InteractionKind.SHULKER, holder);

        assertTrue(!InteractionCapture.confirm(Blocks.STONE.defaultBlockState(), candidate).isPresent(),
                "a prediction the synced block-state never confirms is discarded, never persisted");
        assertTrue(!InteractionCapture.confirm(Blocks.AIR.defaultBlockState(), candidate).isPresent(),
                "an air block at the pos (the placement never landed) also discards");
    }

    @Test
    void jukeboxDiscardedWhenNoRecord() {
        CompoundTag holder = InteractionCapture.captureRecordItem(new ItemStack(Items.MUSIC_DISC_11));
        InteractionCapture.HolderCandidate candidate = new InteractionCapture.HolderCandidate(
                InteractionCapture.InteractionKind.JUKEBOX, holder);

        BlockState noRecord = Blocks.JUKEBOX.defaultBlockState().setValue(JukeboxBlock.HAS_RECORD, false);
        assertTrue(!InteractionCapture.confirm(noRecord, candidate).isPresent(),
                "HAS_RECORD false (the disc was ejected or never accepted) discards the disc");
    }

    @Test
    void beehiveDiscardedWhenBlockAbsent() {
        CompoundTag holder = InteractionCapture.captureBees(BlockEntityFixtures.bees(60));
        InteractionCapture.HolderCandidate candidate = new InteractionCapture.HolderCandidate(
                InteractionCapture.InteractionKind.BEEHIVE, holder);

        assertTrue(!InteractionCapture.confirm(Blocks.STONE.defaultBlockState(), candidate).isPresent(),
                "no beehive at the pos discards the predicted occupants");
    }

    @Test
    void jukeboxDiscardedAgainstWrongBlockType() {
        CompoundTag holder = InteractionCapture.captureRecordItem(new ItemStack(Items.MUSIC_DISC_CAT));
        InteractionCapture.HolderCandidate candidate = new InteractionCapture.HolderCandidate(
                InteractionCapture.InteractionKind.JUKEBOX, holder);

        assertTrue(!InteractionCapture.confirm(Blocks.STONE.defaultBlockState(), candidate).isPresent(),
                "a jukebox prediction against a non-jukebox block discards, it does not throw");
    }

    @Test
    void openTimeHolderSupersedesPlaceCandidateAtTheSamePos() {
        BlockPos opened = new BlockPos(10, 70, 20);
        BlockPos placedOnly = new BlockPos(12, 70, 20);

        Map<BlockPos, CompoundTag> openTimeBundle = new LinkedHashMap<>();
        openTimeBundle.put(opened, itemsHolder(0, new ItemStack(Items.NETHERITE_INGOT)));
        Map<BlockPos, CompoundTag> confirmedPlace = new LinkedHashMap<>();
        confirmedPlace.put(opened, itemsHolder(0, new ItemStack(Items.DIRT)));
        confirmedPlace.put(placedOnly, itemsHolder(0, new ItemStack(Items.GOLD_INGOT)));

        Map<BlockPos, CompoundTag> surviving = ContainerMerge.mergePlaceCandidates(openTimeBundle, confirmedPlace);

        assertFalse(surviving.containsKey(opened), "the open-time holder wins; the place candidate at that pos drops");
        assertTrue(surviving.containsKey(placedOnly), "a place-and-never-open pos still merges");
        assertEquals(1, surviving.size());
    }

    @Test
    void blockStateAtReadsThePlacedBlockFromTheSnapshotSection() {
        BlockPos shulkerPos = new BlockPos(5, -60, 7); // a deliberately negative-Y, non-zero-local-coordinate pos
        ChunkSnapshotSource snapshot = SyntheticChunks.withBlockAt(registries, shulkerPos,
                Blocks.SHULKER_BOX.defaultBlockState());

        BlockState read = InteractionCapture.blockStateAt(snapshot, shulkerPos);

        assertNotNull(read, "the section containing the pos is found");
        assertTrue(read.getBlock() instanceof ShulkerBoxBlock, "the placed shulker is read back from the section copy");
    }

    @Test
    void blockStateAtFailsClosedWhenNoSectionCoversTheY() {
        BlockPos shulkerPos = new BlockPos(5, -60, 7);
        ChunkSnapshotSource snapshot = SyntheticChunks.withBlockAt(registries, shulkerPos,
                Blocks.SHULKER_BOX.defaultBlockState());

        assertNull(InteractionCapture.blockStateAt(snapshot, new BlockPos(5, 5000, 7)),
                "an out-of-range Y has no captured section, so the gate reads null and fails closed");
    }

    private static Map<BlockPos, InteractionCapture.Candidate> oneCandidate(BlockPos pos,
            InteractionCapture.Candidate candidate) {
        Map<BlockPos, InteractionCapture.Candidate> candidates = new LinkedHashMap<>();
        candidates.put(pos, candidate);
        return candidates;
    }

    @Test
    void reconcileRoutesConfirmedShulkerToItemsBundle() {
        BlockPos pos = new BlockPos(5, -60, 7);
        InteractionCapture.ChunkBundles bundles = InteractionCapture.reconcile(
                oneCandidate(pos, new InteractionCapture.HolderCandidate(
                        InteractionCapture.InteractionKind.SHULKER, itemsHolder(0, new ItemStack(Items.DIAMOND)))),
                SyntheticChunks.withBlockAt(registries, pos, Blocks.SHULKER_BOX.defaultBlockState()));
        assertTrue(bundles.items().containsKey(pos), "a confirmed shulker routes to the Items bundle");
        assertTrue(bundles.holders().isEmpty(), "and not to the holder-merge bundle");
    }

    @Test
    void reconcileRoutesConfirmedJukeboxToHolderBundle() {
        BlockPos pos = new BlockPos(5, -60, 7);
        InteractionCapture.ChunkBundles bundles = InteractionCapture.reconcile(
                oneCandidate(pos, new InteractionCapture.HolderCandidate(InteractionCapture.InteractionKind.JUKEBOX,
                        InteractionCapture.captureRecordItem(new ItemStack(Items.MUSIC_DISC_CAT)))),
                SyntheticChunks.withBlockAt(registries, pos,
                        Blocks.JUKEBOX.defaultBlockState().setValue(JukeboxBlock.HAS_RECORD, true)));
        assertTrue(bundles.holders().containsKey(pos), "a confirmed jukebox routes to the holder-merge bundle");
        assertTrue(bundles.items().isEmpty(), "and not to the Items bundle");
    }

    @Test
    void reconcileRoutesConfirmedBeehiveToHolderBundle() {
        BlockPos pos = new BlockPos(5, -60, 7);
        InteractionCapture.ChunkBundles bundles = InteractionCapture.reconcile(
                oneCandidate(pos, new InteractionCapture.HolderCandidate(InteractionCapture.InteractionKind.BEEHIVE,
                        InteractionCapture.captureBees(BlockEntityFixtures.bees(50)))),
                SyntheticChunks.withBlockAt(registries, pos, Blocks.BEEHIVE.defaultBlockState()));
        assertTrue(bundles.holders().containsKey(pos), "a confirmed beehive routes to the holder-merge bundle");
        assertTrue(bundles.items().isEmpty(), "and not to the Items bundle");
    }

    @Test
    void reconcileDropsAnUnconfirmedCandidate() {
        BlockPos pos = new BlockPos(5, -60, 7);
        InteractionCapture.ChunkBundles bundles = InteractionCapture.reconcile(
                oneCandidate(pos, new InteractionCapture.HolderCandidate(
                        InteractionCapture.InteractionKind.SHULKER, itemsHolder(0, new ItemStack(Items.DIAMOND)))),
                SyntheticChunks.withBlockAt(registries, pos, Blocks.STONE.defaultBlockState()));

        assertTrue(bundles.items().isEmpty() && bundles.holders().isEmpty(),
                "the snapshot block does not confirm a shulker, so the candidate is dropped from every bundle");
    }

    @Test
    void reconcileDropsCandidateWithNoCapturedSection() {
        BlockPos placed = new BlockPos(5, -60, 7);
        BlockPos elsewhere = new BlockPos(5, 5000, 7);
        InteractionCapture.ChunkBundles bundles = InteractionCapture.reconcile(
                oneCandidate(elsewhere, new InteractionCapture.HolderCandidate(
                        InteractionCapture.InteractionKind.SHULKER, itemsHolder(0, new ItemStack(Items.DIAMOND)))),
                SyntheticChunks.withBlockAt(registries, placed, Blocks.SHULKER_BOX.defaultBlockState()));

        assertTrue(bundles.items().isEmpty(), "no captured section covers the pos, so the gate fails closed");
    }

    @Test
    void placedShulkerNotifiesThePlacedContainerSink() {
        long[] sinkPos = { -1L };
        String[] sinkType = { null };
        InteractionCapture capture = new InteractionCapture(sink, registries, chunk -> true,
                (posKey, slot, occupied) -> {}, (posKey, blockTypeId) -> {
                    sinkPos[0] = posKey;
                    sinkType[0] = blockTypeId;
                }, posKey -> {}, posKey -> {});
        BlockPos pos = new BlockPos(4, 70, 8);
        ItemStack shulker = shulkerHolding(new ItemStack(Items.DIAMOND));

        capture.recordPlaceAt(pos, shulker);

        assertEquals(pos.asLong(), sinkPos[0],
                "a placed content-bearing shulker marks the outline captured-set at its pos on record");
        assertEquals("minecraft:shulker_box", sinkType[0],
                "and records its block-entity type so Gate 2 can re-rim a later cross-type replacement");
    }

    @Test
    void aPlacementInAnUncapturableCellIsHeardButReplacesNothing() {
        long[] placedPos = { -1L };
        long[] replacedPos = { -1L };
        InteractionCapture capture = new InteractionCapture(sink, registries, chunk -> false,
                (posKey, slot, occupied) -> {}, (posKey, blockTypeId) -> {}, posKey -> placedPos[0] = posKey,
                posKey -> replacedPos[0] = posKey);
        BlockPos pos = new BlockPos(9, 70, 9);

        capture.recordPlaceAt(pos, new ItemStack(Items.CHEST));

        assertEquals(pos.asLong(), placedPos[0], "the outline hears every placement, captured again or not");
        assertEquals(-1L, replacedPos[0], "but an uncapturable cell fires no replacement");
    }

    @Test
    void aPlacementInTheRecapturedCellIsHeardAndReplacesIt() {
        long[] placedPos = { -1L };
        long[] replacedPos = { -1L };
        InteractionCapture capture = new InteractionCapture(sink, registries, chunk -> true,
                (posKey, slot, occupied) -> {}, (posKey, blockTypeId) -> {}, posKey -> placedPos[0] = posKey,
                posKey -> replacedPos[0] = posKey);
        BlockPos pos = new BlockPos(9, 70, 9);

        capture.recordPlaceAt(pos, new ItemStack(Items.CHEST));

        assertEquals(pos.asLong(), placedPos[0], "the outline hears the placement at its cell");
        assertEquals(pos.asLong(), replacedPos[0],
                "and a capturable cell fires the replacement too");
    }

    @Test
    void placedBeehiveDoesNotNotifyThePlacedContainerSink() {
        long[] sinkPos = { -1L };
        InteractionCapture capture = new InteractionCapture(sink, registries, chunk -> true,
                (posKey, slot, occupied) -> {}, (posKey, blockTypeId) -> sinkPos[0] = posKey, posKey -> {},
                posKey -> {});
        BlockPos pos = new BlockPos(3, 70, 5);
        ItemStack hive = beehiveWithBees(120);

        capture.recordPlaceAt(pos, hive);

        assertEquals(-1L, sinkPos[0], "a placed beehive is not outlined, so it does not mark the captured-set");
    }

    @Test
    void jukeboxInsertRecognizesPlayableDisc() {
        InteractionCapture capture = plainCapture(sink, registries);
        BlockState emptyJukebox = Blocks.JUKEBOX.defaultBlockState().setValue(JukeboxBlock.HAS_RECORD, false);

        boolean recorded = capture.recordJukeboxInsert(emptyJukebox, new BlockPos(0, 70, 0),
                new ItemStack(Items.MUSIC_DISC_CAT));

        assertTrue(recorded, "a playable disc into an empty jukebox is an insert");
        assertFalse(capture.pendingCandidateChunks().isEmpty(), "the disc insert candidate is stashed");
    }

    @Test
    void jukeboxClickHoldingPlaceableBlockIsNotInsert() {
        InteractionCapture capture = plainCapture(sink, registries);
        BlockState emptyJukebox = Blocks.JUKEBOX.defaultBlockState().setValue(JukeboxBlock.HAS_RECORD, false);

        boolean recorded = capture.recordJukeboxInsert(emptyJukebox, new BlockPos(0, 70, 0),
                new ItemStack(Items.SHULKER_BOX));

        assertFalse(recorded, "a shulker clicked on a jukebox face is a placement, not a disc insert");
        assertTrue(capture.pendingCandidateChunks().isEmpty(), "no phantom jukebox candidate is stashed");
    }

    @Test
    void emptyHiveReplacementDropsStaleBeehivePrediction() {
        InteractionCapture capture = plainCapture(sink, registries);
        BlockPos pos = new BlockPos(3, 70, 5);
        ItemStack filled = beehiveWithBees(120);

        capture.recordPlaceAt(pos, filled);
        assertFalse(capture.pendingCandidateChunks().isEmpty(), "the occupied beehive placement is predicted");

        // The hive is broken and a fresh empty one re-placed at the same cell: an empty hive carries no occupants
        // to overwrite the stale prediction, and the type-only gate cannot tell them apart, so the stale occupants
        // must not survive the re-placement.
        capture.recordPlaceAt(pos, new ItemStack(Items.BEEHIVE));

        assertTrue(capture.pendingCandidateChunks().isEmpty(),
                "re-placing an empty beehive at the same pos clears the stale prediction");
    }

    @Test
    void throwingRecognitionIsSwallowedFailSoft() {
        InteractionCapture capture = plainCapture(sink, registries);
        assertDoesNotThrow(() -> capture.recordFailSoft(new BlockPos(0, 70, 0), () -> {
            throw new IllegalStateException("encode blew up");
        }));
    }

    @Test
    void theResidualDrainDropsEveryPendingCandidateAndNamesWhereItStood() {
        InteractionCapture capture = plainCapture(sink, registries);
        BlockPos pos = new BlockPos(0, 70, 0);
        capture.recordJukeboxInsert(Blocks.JUKEBOX.defaultBlockState().setValue(JukeboxBlock.HAS_RECORD, false),
                pos, new ItemStack(Items.MUSIC_DISC_CAT));
        assertFalse(capture.pendingCandidateChunks().isEmpty(), "the disc insert is stashed");

        // A dimension rebind must drop every old-dimension candidate so none carries into the new ChunkPos space.
        List<BlockPos> dropped = capture.drainResidualPositions();

        assertEquals(ImmutableList.of(pos), dropped, "the residual names the position whose content is missing");
        assertTrue(capture.pendingCandidateChunks().isEmpty(), "and leaves nothing stashed");
    }

    @Test
    void aJukeboxInsertInAnUncapturableChunkIsNotStashed() {
        InteractionCapture capture = plainCapture(sink, registries, chunk -> false);

        boolean recorded = capture.recordJukeboxInsert(
                Blocks.JUKEBOX.defaultBlockState().setValue(JukeboxBlock.HAS_RECORD, false),
                new BlockPos(0, 70, 0), new ItemStack(Items.MUSIC_DISC_CAT));

        assertFalse(recorded, "a disc into a chunk nothing will capture again is not recorded");
        assertTrue(capture.pendingCandidateChunks().isEmpty(), "so no doomed candidate is stashed");
    }

    @Test
    void anEmptyPlacedShulkerStaysPendingWithoutTheCapturedMark() {
        long[] sinkPos = { -1L };
        InteractionCapture capture = new InteractionCapture(sink, registries, chunk -> true,
                (posKey, slot, occupied) -> {}, (posKey, blockTypeId) -> sinkPos[0] = posKey, posKey -> {},
                posKey -> {});
        BlockPos pos = new BlockPos(4, 70, 8);

        capture.recordPlaceAt(pos, shulkerHolding());

        assertEquals(ImmutableSet.of(new ChunkPos(pos)), capture.pendingCandidateChunks(),
                "the save still takes the empty box's prediction");
        assertEquals(-1L, sinkPos[0], "but an empty box does not mark the outline captured");
    }

    @Test
    void anEmptyPlacedShulkerWithNoItemListIsNeitherPendingNorMarked() {
        long[] sinkPos = { -1L };
        InteractionCapture capture = new InteractionCapture(sink, registries, chunk -> true,
                (posKey, slot, occupied) -> {}, (posKey, blockTypeId) -> sinkPos[0] = posKey, posKey -> {},
                posKey -> {});
        BlockPos pos = new BlockPos(4, 70, 8);

        capture.recordPlaceAt(pos, new ItemStack(Items.SHULKER_BOX));

        assertTrue(capture.pendingCandidateChunks().isEmpty(), "a box with no item list makes no prediction");
        assertEquals(-1L, sinkPos[0], "and does not mark the outline captured");
    }

    @Test
    void aPlacedLootTableShulkerWithNoItemListIsNeitherPendingNorMarked() {
        long[] sinkPos = { -1L };
        InteractionCapture capture = new InteractionCapture(sink, registries, chunk -> true,
                (posKey, slot, occupied) -> {}, (posKey, blockTypeId) -> sinkPos[0] = posKey, posKey -> {},
                posKey -> {});
        BlockPos pos = new BlockPos(4, 70, 8);
        ItemStack shulker = new ItemStack(Items.SHULKER_BOX);
        CompoundTag blockEntityTag = new CompoundTag();
        blockEntityTag.putString("LootTable", "minecraft:chests/simple_dungeon");
        shulker.getOrCreateTag().put("BlockEntityTag", blockEntityTag);

        capture.recordPlaceAt(pos, shulker);

        assertTrue(capture.pendingCandidateChunks().isEmpty(), "a tag with no item list makes no prediction");
        assertEquals(-1L, sinkPos[0], "and does not mark the outline captured");
    }

    @Test
    void aFilledPlacedShulkerStaysPendingWithTheCapturedMark() {
        long[] sinkPos = { -1L };
        InteractionCapture capture = new InteractionCapture(sink, registries, chunk -> true,
                (posKey, slot, occupied) -> {}, (posKey, blockTypeId) -> sinkPos[0] = posKey, posKey -> {},
                posKey -> {});
        BlockPos pos = new BlockPos(4, 70, 8);
        ItemStack shulker = shulkerHolding(new ItemStack(Items.DIAMOND));

        capture.recordPlaceAt(pos, shulker);

        assertEquals(ImmutableSet.of(new ChunkPos(pos)), capture.pendingCandidateChunks(),
                "the save takes the filled box's prediction");
        assertEquals(pos.asLong(), sinkPos[0], "and the items it holds mark the outline captured");
    }

    @Test
    void aPlacedShulkerInAnUncapturableChunkIsNeitherStashedNorMarked() {
        long[] sinkPos = { -1L };
        InteractionCapture capture = new InteractionCapture(sink, registries, chunk -> false,
                (posKey, slot, occupied) -> {}, (posKey, blockTypeId) -> sinkPos[0] = posKey, posKey -> {},
                posKey -> {});
        BlockPos pos = new BlockPos(4, 70, 8);
        ItemStack shulker = shulkerHolding(new ItemStack(Items.DIAMOND));

        capture.recordPlaceAt(pos, shulker);

        assertTrue(capture.pendingCandidateChunks().isEmpty(), "no doomed placement candidate is stashed");
        assertEquals(-1L, sinkPos[0], "and the outline is not told the container is downloaded");
    }

    @Test
    void aPlacementInAnUncapturableChunkStillSupersedesAnEarlierPredictionThere() {
        // Leaving a stale prediction at a cell a new block now occupies is how one block's contents get written onto
        // another.
        boolean[] capturable = { true };
        InteractionCapture capture = plainCapture(sink, registries, chunk -> capturable[0]);
        BlockPos pos = new BlockPos(4, 70, 8);
        ItemStack shulker = shulkerHolding(new ItemStack(Items.DIAMOND));
        capture.recordPlaceAt(pos, shulker);
        assertFalse(capture.pendingCandidateChunks().isEmpty(), "the first placement is predicted");

        capturable[0] = false;
        capture.recordPlaceAt(pos, new ItemStack(Items.STONE));

        assertTrue(capture.pendingCandidateChunks().isEmpty(),
                "the stale shulker prediction is dropped even though the new placement is not captured");
    }
}
