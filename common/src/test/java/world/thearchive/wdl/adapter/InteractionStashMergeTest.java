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
import com.mojang.authlib.GameProfile;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.block.BlockChest;
import net.minecraft.block.BlockJukebox;
import net.minecraft.block.BlockSnow;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.ChunkProviderClient;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.profiler.Profiler;
import net.minecraft.stats.StatisticsManager;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.impl.ContainerSinkImpl;
import world.thearchive.wdl.testsupport.SyntheticChunks;
import world.thearchive.wdl.testsupport.TestRegistries;

class InteractionStashMergeTest {
    private final ContainerSink sink = new ContainerSinkImpl();

    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.bootstrap();
    }

    private static InteractionCapture plainCapture(ContainerSink sink) {
        return plainCapture(sink, chunk -> true);
    }

    private static InteractionCapture plainCapture(ContainerSink sink,
            InteractionCapture.ChunkCaptureGate gate) {
        return new InteractionCapture(sink, gate, (posKey, slot, occupiedMask) -> {},
                (posKey, blockTypeId) -> {}, posKey -> {}, posKey -> {});
    }

    private NBTTagCompound itemsHolder(int slot, ItemStack stack) {
        ItemStack[] items = new ItemStack[27];
        items[slot] = stack;
        return sink.captureItems(items);
    }

    private static final class PlacementWorld extends WorldClient {
        private final Map<BlockPos, IBlockState> states = new HashMap<>();

        PlacementWorld(NetHandlerPlayClient connection) {
            super(connection, new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.DEFAULT),
                    0, EnumDifficulty.NORMAL, new Profiler());
        }

        @Override
        public IBlockState getBlockState(BlockPos pos) {
            return states.getOrDefault(pos, Blocks.AIR.getDefaultState());
        }
    }

    private static final class PlacementPlayer extends EntityPlayerSP {
        PlacementPlayer(WorldClient level, NetHandlerPlayClient connection) {
            super(null, level, connection, new StatisticsManager());
        }

        @Override
        public boolean isSpectator() {
            return false;
        }

        @Override
        public boolean isCreative() {
            return false;
        }
    }

    private static PlacementPlayer playerClickingStoneAt(BlockPos stone, BlockPos clicked, IBlockState clickedState) {
        NetHandlerPlayClient connection = new NetHandlerPlayClient(null, null, null,
                new GameProfile(UUID.randomUUID(), "wdl-test"));
        PlacementWorld level = new PlacementWorld(connection);
        level.states.put(stone, Blocks.STONE.getDefaultState());
        level.states.put(clicked, clickedState);
        return new PlacementPlayer(level, connection);
    }

    private long placedKeyFromClick(EntityPlayerSP player, BlockPos clicked, ItemStack stack) {
        long[] placedPos = { -1L };
        InteractionCapture capture = new InteractionCapture(sink, chunk -> true, (posKey, slot, occupied) -> {},
                (posKey, blockTypeId) -> {}, posKey -> placedPos[0] = posKey, posKey -> {});
        capture.recordPlace(player, new RayTraceResult(new Vec3d(clicked), EnumFacing.UP, clicked), stack);
        return placedPos[0];
    }

    @Test
    void aBrewingStandClickedOnStoneReachesThePlacedSetAtTheCellAgainstTheClickedFace() {
        BlockPos stone = new BlockPos(4, 70, 8);
        EntityPlayerSP player = playerClickingStoneAt(stone, stone, Blocks.STONE.getDefaultState());

        assertEquals(stone.up().toLong(), placedKeyFromClick(player, stone, new ItemStack(Items.BREWING_STAND)),
                "a brewing stand's item is an ItemBlockSpecial, and it places like any block");
    }

    @Test
    void everyStandingBlockSpecialItemReachesThePlacedSetAsAnOrdinaryBlockItemDoes() {
        BlockPos stone = new BlockPos(4, 70, 8);
        EntityPlayerSP player = playerClickingStoneAt(stone, stone, Blocks.STONE.getDefaultState());

        for (Item item : ImmutableList.of(Items.CAKE, Items.REPEATER, Items.COMPARATOR, Items.CAULDRON,
                Items.FLOWER_POT, Items.STRING, Item.getItemFromBlock(Blocks.CHEST))) {
            assertEquals(stone.up().toLong(), placedKeyFromClick(player, stone, new ItemStack(item)),
                    item + " places on the stone's top face");
        }
    }

    @Test
    void reedsAreAskedAboutTheirOwnBlockSoStoneWithNoWaterRefusesThem() {
        BlockPos stone = new BlockPos(4, 70, 8);
        EntityPlayerSP player = playerClickingStoneAt(stone, stone, Blocks.STONE.getDefaultState());

        assertEquals(-1L, placedKeyFromClick(player, stone, new ItemStack(Items.REEDS)),
                "reeds need water beside them, which only their own block's placement check knows");
    }

    @Test
    void aBrewingStandClickedOnOneSnowLayerReplacesThatLayer() {
        BlockPos stone = new BlockPos(4, 70, 8);
        BlockPos snow = stone.up();
        EntityPlayerSP player = playerClickingStoneAt(stone, snow,
                Blocks.SNOW_LAYER.getDefaultState().withProperty(BlockSnow.LAYERS, 1));

        assertEquals(snow.toLong(), placedKeyFromClick(player, snow, new ItemStack(Items.BREWING_STAND)),
                "one layer of snow is replaceable, so the stand takes its cell");
    }

    @Test
    void aBrewingStandClickedOnDeeperSnowGoesAgainstTheClickedFace() {
        BlockPos stone = new BlockPos(4, 70, 8);
        BlockPos snow = stone.up();
        EntityPlayerSP player = playerClickingStoneAt(stone, snow,
                Blocks.SNOW_LAYER.getDefaultState().withProperty(BlockSnow.LAYERS, 2));

        assertEquals(snow.up().toLong(), placedKeyFromClick(player, snow, new ItemStack(Items.BREWING_STAND)),
                "two layers of snow are not replaceable, so the stand goes on top");
    }

    @Test
    void aBrewingStandClickedIntoThePlayersOwnCellIsRefused() {
        BlockPos stone = new BlockPos(4, 70, 8);
        EntityPlayerSP player = playerClickingStoneAt(stone, stone, Blocks.STONE.getDefaultState());
        BlockPos cell = stone.up();
        player.setPosition(cell.getX() + 0.5D, cell.getY(), cell.getZ() + 0.5D);
        ((ChunkProviderClient) player.world.getChunkProvider()).loadChunk(cell.getX() >> 4, cell.getZ() >> 4)
                .addEntity(player);

        assertEquals(-1L, placedKeyFromClick(player, stone, new ItemStack(Items.BREWING_STAND)),
                "vanilla's collision check counts the player, and a refused click places nothing");
    }

    @Test
    void anItemThatPlacesNoBlockIsNotPredicted() {
        BlockPos stone = new BlockPos(4, 70, 8);
        EntityPlayerSP player = playerClickingStoneAt(stone, stone, Blocks.STONE.getDefaultState());

        assertEquals(-1L, placedKeyFromClick(player, stone, new ItemStack(Items.STICK)),
                "a stick is neither kind of block item");
    }

    @Test
    void jukeboxWithRecordKeepsTheRecordHolder() {
        NBTTagCompound holder = InteractionCapture.captureRecordItem(new ItemStack(Items.RECORD_CAT));
        InteractionCapture.HolderCandidate candidate = new InteractionCapture.HolderCandidate(
                InteractionCapture.InteractionKind.JUKEBOX, holder);

        IBlockState withRecord = Blocks.JUKEBOX.getDefaultState().withProperty(BlockJukebox.HAS_RECORD, true);
        Optional<NBTTagCompound> confirmed = InteractionCapture.confirm(withRecord, candidate);

        assertTrue(confirmed.isPresent(), "HAS_RECORD true confirms the inserted disc");
        assertSame(holder, confirmed.get());
    }

    @Test
    void jukeboxDiscardedWhenNoRecord() {
        NBTTagCompound holder = InteractionCapture.captureRecordItem(new ItemStack(Items.RECORD_11));
        InteractionCapture.HolderCandidate candidate = new InteractionCapture.HolderCandidate(
                InteractionCapture.InteractionKind.JUKEBOX, holder);

        IBlockState noRecord = Blocks.JUKEBOX.getDefaultState().withProperty(BlockJukebox.HAS_RECORD, false);
        assertTrue(!InteractionCapture.confirm(noRecord, candidate).isPresent(),
                "HAS_RECORD false (the disc was ejected or never accepted) discards the disc");
    }

    @Test
    void jukeboxDiscardedAgainstWrongBlockType() {
        NBTTagCompound holder = InteractionCapture.captureRecordItem(new ItemStack(Items.RECORD_CAT));
        InteractionCapture.HolderCandidate candidate = new InteractionCapture.HolderCandidate(
                InteractionCapture.InteractionKind.JUKEBOX, holder);

        assertTrue(!InteractionCapture.confirm(Blocks.STONE.getDefaultState(), candidate).isPresent(),
                "a jukebox prediction against a non-jukebox block discards, it does not throw");
    }

    @Test
    void openTimeHolderSupersedesPlaceCandidateAtTheSamePos() {
        BlockPos opened = new BlockPos(10, 70, 20);
        BlockPos placedOnly = new BlockPos(12, 70, 20);

        Map<BlockPos, NBTTagCompound> openTimeBundle = new LinkedHashMap<>();
        openTimeBundle.put(opened, itemsHolder(0, new ItemStack(Items.DIAMOND)));
        Map<BlockPos, NBTTagCompound> confirmedPlace = new LinkedHashMap<>();
        confirmedPlace.put(opened, itemsHolder(0, new ItemStack(Blocks.DIRT)));
        confirmedPlace.put(placedOnly, itemsHolder(0, new ItemStack(Items.GOLD_INGOT)));

        Map<BlockPos, NBTTagCompound> surviving = ContainerMerge.mergePlaceCandidates(openTimeBundle, confirmedPlace);

        assertFalse(surviving.containsKey(opened), "the open-time holder wins; the place candidate at that pos drops");
        assertTrue(surviving.containsKey(placedOnly), "a place-and-never-open pos still merges");
        assertEquals(1, surviving.size());
    }

    @Test
    void blockStateAtReadsThePlacedBlockFromTheSnapshotSection() {
        BlockPos placedPos = new BlockPos(5, -60, 7); // a deliberately negative-Y, non-zero-local-coordinate pos
        ChunkSnapshotSource snapshot = SyntheticChunks.withBlockAt(placedPos, Blocks.CHEST.getDefaultState());

        IBlockState read = InteractionCapture.blockStateAt(snapshot, placedPos);

        assertNotNull(read, "the section containing the pos is found");
        assertTrue(read.getBlock() instanceof BlockChest, "the placed block is read back from the section copy");
    }

    @Test
    void blockStateAtFailsClosedWhenNoSectionCoversTheY() {
        BlockPos placedPos = new BlockPos(5, -60, 7);
        ChunkSnapshotSource snapshot = SyntheticChunks.withBlockAt(placedPos, Blocks.CHEST.getDefaultState());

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
    void reconcileRoutesConfirmedJukeboxToHolderBundle() {
        BlockPos pos = new BlockPos(5, -60, 7);
        InteractionCapture.ChunkBundles bundles = InteractionCapture.reconcile(
                oneCandidate(pos, new InteractionCapture.HolderCandidate(InteractionCapture.InteractionKind.JUKEBOX,
                        InteractionCapture.captureRecordItem(new ItemStack(Items.RECORD_CAT)))),
                SyntheticChunks.withBlockAt(pos,
                        Blocks.JUKEBOX.getDefaultState().withProperty(BlockJukebox.HAS_RECORD, true)));
        assertTrue(bundles.holders().containsKey(pos), "a confirmed jukebox routes to the holder-merge bundle");
        assertTrue(bundles.items().isEmpty(), "and not to the Items bundle");
    }

    @Test
    void reconcileDropsAnUnconfirmedCandidate() {
        BlockPos pos = new BlockPos(5, -60, 7);
        InteractionCapture.ChunkBundles bundles = InteractionCapture.reconcile(
                oneCandidate(pos, new InteractionCapture.HolderCandidate(InteractionCapture.InteractionKind.JUKEBOX,
                        InteractionCapture.captureRecordItem(new ItemStack(Items.RECORD_CAT)))),
                SyntheticChunks.withBlockAt(pos, Blocks.STONE.getDefaultState()));

        assertTrue(bundles.items().isEmpty() && bundles.holders().isEmpty(),
                "the snapshot block does not confirm a jukebox, so the candidate is dropped from every bundle");
    }

    @Test
    void reconcileDropsCandidateWithNoCapturedSection() {
        BlockPos placed = new BlockPos(5, -60, 7);
        BlockPos elsewhere = new BlockPos(5, 5000, 7);
        InteractionCapture.ChunkBundles bundles = InteractionCapture.reconcile(
                oneCandidate(elsewhere, new InteractionCapture.HolderCandidate(
                        InteractionCapture.InteractionKind.JUKEBOX,
                        InteractionCapture.captureRecordItem(new ItemStack(Items.RECORD_CAT)))),
                SyntheticChunks.withBlockAt(placed,
                        Blocks.JUKEBOX.getDefaultState().withProperty(BlockJukebox.HAS_RECORD, true)));

        assertTrue(bundles.holders().isEmpty(), "no captured section covers the pos, so the gate fails closed");
    }

    @Test
    void aPlacementInAnUncapturableCellIsHeardButReplacesNothing() {
        long[] placedPos = { -1L };
        long[] replacedPos = { -1L };
        InteractionCapture capture = new InteractionCapture(sink, chunk -> false,
                (posKey, slot, occupied) -> {}, (posKey, blockTypeId) -> {}, posKey -> placedPos[0] = posKey,
                posKey -> replacedPos[0] = posKey);
        BlockPos pos = new BlockPos(9, 70, 9);

        capture.recordPlaceAt(pos, new ItemStack(Blocks.CHEST));

        assertEquals(pos.toLong(), placedPos[0], "the outline hears every placement, captured again or not");
        assertEquals(-1L, replacedPos[0], "but an uncapturable cell fires no replacement");
    }

    @Test
    void aPlacementInTheRecapturedCellIsHeardAndReplacesIt() {
        long[] placedPos = { -1L };
        long[] replacedPos = { -1L };
        InteractionCapture capture = new InteractionCapture(sink, chunk -> true,
                (posKey, slot, occupied) -> {}, (posKey, blockTypeId) -> {}, posKey -> placedPos[0] = posKey,
                posKey -> replacedPos[0] = posKey);
        BlockPos pos = new BlockPos(9, 70, 9);

        capture.recordPlaceAt(pos, new ItemStack(Blocks.CHEST));

        assertEquals(pos.toLong(), placedPos[0], "the outline hears the placement at its cell");
        assertEquals(pos.toLong(), replacedPos[0],
                "and a capturable cell fires the replacement too");
    }

    @Test
    void jukeboxInsertRecognizesPlayableDisc() {
        InteractionCapture capture = plainCapture(sink);
        IBlockState emptyJukebox = Blocks.JUKEBOX.getDefaultState().withProperty(BlockJukebox.HAS_RECORD, false);

        boolean recorded = capture.recordJukeboxInsert(emptyJukebox, new BlockPos(0, 70, 0),
                new ItemStack(Items.RECORD_CAT));

        assertTrue(recorded, "a playable disc into an empty jukebox is an insert");
        assertFalse(capture.pendingCandidateChunks().isEmpty(), "the disc insert candidate is stashed");
    }

    @Test
    void jukeboxClickHoldingPlaceableBlockIsNotInsert() {
        InteractionCapture capture = plainCapture(sink);
        IBlockState emptyJukebox = Blocks.JUKEBOX.getDefaultState().withProperty(BlockJukebox.HAS_RECORD, false);

        boolean recorded = capture.recordJukeboxInsert(emptyJukebox, new BlockPos(0, 70, 0),
                new ItemStack(Blocks.CHEST));

        assertFalse(recorded, "a chest clicked on a jukebox face is a placement, not a disc insert");
        assertTrue(capture.pendingCandidateChunks().isEmpty(), "no phantom jukebox candidate is stashed");
    }

    @Test
    void throwingRecognitionIsSwallowedFailSoft() {
        InteractionCapture capture = plainCapture(sink);
        assertDoesNotThrow(() -> capture.recordFailSoft(new BlockPos(0, 70, 0), () -> {
            throw new IllegalStateException("encode blew up");
        }));
    }

    @Test
    void theResidualDrainDropsEveryPendingCandidateAndNamesWhereItStood() {
        InteractionCapture capture = plainCapture(sink);
        BlockPos pos = new BlockPos(0, 70, 0);
        capture.recordJukeboxInsert(Blocks.JUKEBOX.getDefaultState().withProperty(BlockJukebox.HAS_RECORD, false),
                pos, new ItemStack(Items.RECORD_CAT));
        assertFalse(capture.pendingCandidateChunks().isEmpty(), "the disc insert is stashed");

        // A dimension rebind must drop every old-dimension candidate so none carries into the new ChunkPos space.
        List<BlockPos> dropped = capture.drainResidualPositions();

        assertEquals(ImmutableList.of(pos), dropped, "the residual names the position whose content is missing");
        assertTrue(capture.pendingCandidateChunks().isEmpty(), "and leaves nothing stashed");
    }

    @Test
    void aJukeboxInsertInAnUncapturableChunkIsNotStashed() {
        InteractionCapture capture = plainCapture(sink, chunk -> false);

        boolean recorded = capture.recordJukeboxInsert(
                Blocks.JUKEBOX.getDefaultState().withProperty(BlockJukebox.HAS_RECORD, false),
                new BlockPos(0, 70, 0), new ItemStack(Items.RECORD_CAT));

        assertFalse(recorded, "a disc into a chunk nothing will capture again is not recorded");
        assertTrue(capture.pendingCandidateChunks().isEmpty(), "so no doomed candidate is stashed");
    }

    @Test
    void aPlacementInAnUncapturableChunkStillSupersedesAnEarlierPredictionThere() {
        // Leaving a stale prediction at a cell a new block now occupies is how one block's contents get written onto
        // another.
        boolean[] capturable = { true };
        InteractionCapture capture = plainCapture(sink, chunk -> capturable[0]);
        BlockPos pos = new BlockPos(4, 70, 8);
        capture.recordJukeboxInsert(Blocks.JUKEBOX.getDefaultState().withProperty(BlockJukebox.HAS_RECORD, false),
                pos, new ItemStack(Items.RECORD_CAT));
        assertFalse(capture.pendingCandidateChunks().isEmpty(), "the first interaction is predicted");

        capturable[0] = false;
        capture.recordPlaceAt(pos, new ItemStack(Blocks.STONE));

        assertTrue(capture.pendingCandidateChunks().isEmpty(),
                "the stale prediction is dropped even though the new placement is not captured");
    }
}
