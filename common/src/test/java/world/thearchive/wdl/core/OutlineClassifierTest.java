// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.google.common.collect.ImmutableSet;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OutlineClassifierTest {
    private static final UUID CART = UUID.fromString("00000000-0000-0000-0000-0000000000aa");

    private static CapturedContainers capturedType(long posKey, String typeId) {
        return capturedAndPlaced(typeId, new long[] { posKey });
    }

    private static CapturedContainers placed(long... placedKeys) {
        return new CapturedContainers(LongSets.EMPTY_SET, ImmutableSet.of(), false, new Long2IntOpenHashMap(),
                new Long2ObjectOpenHashMap<>(), new LongOpenHashSet(placedKeys));
    }

    private static CapturedContainers capturedAndPlaced(String typeId, long[] capturedKeys, long... placedKeys) {
        Long2ObjectMap<String> types = new Long2ObjectOpenHashMap<>();
        for (long capturedKey : capturedKeys) {
            types.put(capturedKey, typeId);
        }
        return new CapturedContainers(new LongOpenHashSet(capturedKeys), ImmutableSet.of(), false,
                new Long2IntOpenHashMap(), types, new LongOpenHashSet(placedKeys));
    }

    private static RecoveredCoverage savedAs(long posKey, String typeId) {
        Long2ObjectMap<String> types = new Long2ObjectOpenHashMap<>();
        types.put(posKey, typeId);
        return new RecoveredCoverage(new LongOpenHashSet(new long[] { posKey }), new Long2IntOpenHashMap(),
                ImmutableSet.of(), false, types);
    }

    private static RecoveredCoverage savedAs(Long2ObjectMap<String> types) {
        return new RecoveredCoverage(new LongOpenHashSet(types.keySet()), new Long2IntOpenHashMap(),
                ImmutableSet.of(), false, types);
    }

    private static Long2ObjectMap<String> types(long firstKey, String firstType, long secondKey, String secondType) {
        Long2ObjectMap<String> types = new Long2ObjectOpenHashMap<>();
        types.put(firstKey, firstType);
        types.put(secondKey, secondType);
        return types;
    }

    private static RecoveredCoverage shelfSavedAs(long posKey, int savedMask) {
        Long2IntMap savedSlots = new Long2IntOpenHashMap();
        savedSlots.put(posKey, savedMask);
        return new RecoveredCoverage(LongSets.EMPTY_SET, savedSlots, ImmutableSet.of(), false);
    }

    @Test
    void capturedByBlockMembership() {
        CapturedContainers captured = new CapturedContainers(new LongOpenHashSet(new long[] { 5L }), ImmutableSet.of(),
                false);
        assertEquals(OutlineClass.CAPTURED,
                OutlineClassifier.classify(new long[] { 5L }, null, null, false, captured, RecoveredCoverage.EMPTY));
    }

    @Test
    void capturedByEnderFlag() {
        CapturedContainers captured = new CapturedContainers(LongSets.EMPTY_SET, ImmutableSet.of(), true);
        assertEquals(OutlineClass.CAPTURED,
                OutlineClassifier.classify(new long[] { 9L }, null, null, true, captured, RecoveredCoverage.EMPTY));
    }

    @Test
    void enderChestNoRimWhenRestoredOnResume() {
        RecoveredCoverage restored = RecoveredCoverage.ENDER_ONLY;
        assertEquals(OutlineClass.CAPTURED, OutlineClassifier.classify(new long[] { 9L }, null, null, true,
                CapturedContainers.EMPTY, restored));
    }

    @Test
    void enderChestUnsavedWhenNeitherCapturedNorRestored() {
        assertEquals(OutlineClass.UNSAVED, OutlineClassifier.classify(new long[] { 9L }, null, null, true,
                CapturedContainers.EMPTY, RecoveredCoverage.EMPTY));
    }

    @Test
    void enderRecoveredDoesNotRimNonEnderContainers() {
        assertEquals(OutlineClass.UNSAVED, OutlineClassifier.classify(new long[] { 9L }, null, null, false,
                CapturedContainers.EMPTY, RecoveredCoverage.ENDER_ONLY));
    }

    @Test
    void capturedByEntityMembership() {
        CapturedContainers captured = new CapturedContainers(LongSets.EMPTY_SET, ImmutableSet.of(CART), false);
        assertEquals(OutlineClass.CAPTURED,
                OutlineClassifier.classify(new long[] {}, null, CART, false, captured, RecoveredCoverage.EMPTY));
    }

    @Test
    void recoveredWhenPriorSessionCoveredIt() {
        RecoveredCoverage recovered = new RecoveredCoverage(new LongOpenHashSet(new long[] { 7L }));
        assertEquals(OutlineClass.RECOVERED, OutlineClassifier.classify(new long[] { 7L }, null, null, false,
                CapturedContainers.EMPTY, recovered));
    }

    @Test
    void unsavedWhenNeitherCapturedNorRecovered() {
        assertEquals(OutlineClass.UNSAVED, OutlineClassifier.classify(new long[] { 3L }, null, null, false,
                CapturedContainers.EMPTY, RecoveredCoverage.EMPTY));
    }

    @Test
    void recoveredWhenPriorSessionCoveredTheEntity() {
        RecoveredCoverage recovered = new RecoveredCoverage(LongSets.EMPTY_SET, new Long2IntOpenHashMap(),
                ImmutableSet.of(CART),
                false);
        assertEquals(OutlineClass.RECOVERED, OutlineClassifier.classify(new long[] {}, null, CART, false,
                CapturedContainers.EMPTY, recovered));
    }

    @Test
    void capturedEntityTakesPrecedenceOverRecoveredEntity() {
        CapturedContainers captured = new CapturedContainers(LongSets.EMPTY_SET, ImmutableSet.of(CART), false);
        RecoveredCoverage recovered = new RecoveredCoverage(LongSets.EMPTY_SET, new Long2IntOpenHashMap(),
                ImmutableSet.of(CART),
                false);
        assertEquals(OutlineClass.CAPTURED,
                OutlineClassifier.classify(new long[] {}, null, CART, false, captured, recovered));
    }

    @Test
    void unsavedEntityWhenNeitherCapturedNorRecovered() {
        assertEquals(OutlineClass.UNSAVED, OutlineClassifier.classify(new long[] {}, null, CART, false,
                CapturedContainers.EMPTY, RecoveredCoverage.EMPTY));
    }

    @Test
    void capturedTakesPrecedenceOverRecovered() {
        CapturedContainers captured = new CapturedContainers(new LongOpenHashSet(new long[] { 4L }), ImmutableSet.of(),
                false);
        RecoveredCoverage recovered = new RecoveredCoverage(new LongOpenHashSet(new long[] { 4L }));
        assertEquals(OutlineClass.CAPTURED,
                OutlineClassifier.classify(new long[] { 4L }, null, null, false, captured, recovered));
    }

    @Test
    void aDoubleChestWithOneHalfCapturedIsUnsaved() {
        CapturedContainers captured = new CapturedContainers(new LongOpenHashSet(new long[] { 11L }), ImmutableSet.of(),
                false);
        assertEquals(OutlineClass.UNSAVED, OutlineClassifier.classify(new long[] { 11L, 12L }, null, null, false,
                captured, RecoveredCoverage.EMPTY));
    }

    @Test
    void aDoubleChestWithOneHalfSavedIsUnsaved() {
        RecoveredCoverage recovered = new RecoveredCoverage(new LongOpenHashSet(new long[] { 12L }));
        assertEquals(OutlineClass.UNSAVED, OutlineClassifier.classify(new long[] { 11L, 12L }, null, null, false,
                CapturedContainers.EMPTY, recovered));
    }

    @Test
    void aDoubleChestWithBothHalvesCapturedIsCaptured() {
        CapturedContainers captured = capturedAndPlaced("minecraft:chest", new long[] { 11L, 12L });
        assertEquals(OutlineClass.CAPTURED, OutlineClassifier.classify(new long[] { 11L, 12L }, "minecraft:chest",
                null, false, captured, RecoveredCoverage.EMPTY));
    }

    @Test
    void aDoubleChestWithBothHalvesSavedIsRecovered() {
        RecoveredCoverage recovered = savedAs(types(11L, "minecraft:chest", 12L, "minecraft:chest"));
        assertEquals(OutlineClass.RECOVERED, OutlineClassifier.classify(new long[] { 11L, 12L }, "minecraft:chest",
                null, false, CapturedContainers.EMPTY, recovered));
    }

    @Test
    void aDoubleChestWithOneHalfCapturedAndTheOtherSavedIsRecovered() {
        assertEquals(OutlineClass.RECOVERED, OutlineClassifier.classify(new long[] { 11L, 12L }, "minecraft:chest",
                null, false, capturedType(11L, "minecraft:chest"), savedAs(12L, "minecraft:chest")));
    }

    @Test
    void aDoubleChestWithOneHalfSavedAsAnotherTypeIsUnsaved() {
        RecoveredCoverage recovered = savedAs(types(11L, "minecraft:chest", 12L, "minecraft:barrel"));
        assertEquals(OutlineClass.UNSAVED, OutlineClassifier.classify(new long[] { 11L, 12L }, "minecraft:chest",
                null, false, CapturedContainers.EMPTY, recovered));
    }

    @Test
    void aDoubleChestWithOneHalfCapturedAsAnotherTypeIsUnsaved() {
        CapturedContainers captured = new CapturedContainers(new LongOpenHashSet(new long[] { 11L, 12L }),
                ImmutableSet.of(), false, new Long2IntOpenHashMap(),
                types(11L, "minecraft:chest", 12L, "minecraft:barrel"), LongSets.EMPTY_SET);
        assertEquals(OutlineClass.UNSAVED, OutlineClassifier.classify(new long[] { 11L, 12L }, "minecraft:chest",
                null, false, captured, RecoveredCoverage.EMPTY));
    }

    @Test
    void capturedBlockStaysCapturedWhenTheLiveTypeMatchesTheRecordedType() {
        CapturedContainers captured = capturedType(5L, "minecraft:barrel");
        assertEquals(OutlineClass.CAPTURED, OutlineClassifier.classify(new long[] { 5L }, "minecraft:barrel", null,
                false, captured, RecoveredCoverage.EMPTY));
    }

    @Test
    void capturedBlockRerimsWhenTheLiveTypeDiffersFromTheRecordedType() {
        CapturedContainers captured = capturedType(5L, "minecraft:barrel");
        assertEquals(OutlineClass.UNSAVED, OutlineClassifier.classify(new long[] { 5L }, "minecraft:chest", null,
                false, captured, RecoveredCoverage.EMPTY));
    }

    @Test
    void aCapturedBlockReplacedUnseenFallsToRecoveredWhenPriorSessionCoveredIt() {
        CapturedContainers captured = capturedType(5L, "minecraft:barrel");
        RecoveredCoverage recovered = new RecoveredCoverage(new LongOpenHashSet(new long[] { 5L }));
        assertEquals(OutlineClass.RECOVERED, OutlineClassifier.classify(new long[] { 5L }, "minecraft:chest", null,
                false, captured, recovered));
    }

    @Test
    void aSavedChestThePlayerPlacedOverIsUnsaved() {
        RecoveredCoverage recovered = savedAs(4L, "minecraft:chest");
        assertEquals(OutlineClass.RECOVERED,
                OutlineClassifier.classify(new long[] { 4L }, "minecraft:chest", null, false,
                        CapturedContainers.EMPTY, recovered));
        assertEquals(OutlineClass.UNSAVED, OutlineClassifier.classify(new long[] { 4L }, "minecraft:chest", null, false,
                placed(4L), recovered));
    }

    @Test
    void aDoubleChestWithItsPlacedHalfBesideTheSavedHalfIsUnsaved() {
        assertEquals(OutlineClass.UNSAVED, OutlineClassifier.classify(new long[] { 11L, 12L }, "minecraft:chest",
                null, false, placed(12L), savedAs(11L, "minecraft:chest")));
    }

    @Test
    void aDoubleChestWithItsFirstHalfPlacedBesideTheSavedHalfIsUnsaved() {
        assertEquals(OutlineClass.UNSAVED, OutlineClassifier.classify(new long[] { 11L, 12L }, "minecraft:chest",
                null, false, placed(11L), savedAs(12L, "minecraft:chest")));
    }

    @Test
    void aDoubleChestWithItsPlacedHalfBesideTheOpenedHalfIsUnsaved() {
        CapturedContainers captured = capturedAndPlaced("minecraft:chest", new long[] { 11L }, 12L);
        assertEquals(OutlineClass.UNSAVED, OutlineClassifier.classify(new long[] { 11L, 12L }, "minecraft:chest",
                null, false, captured, RecoveredCoverage.EMPTY));
    }

    @Test
    void aPlacedHalfOpenedBesideTheUnopenedHalfIsUnsaved() {
        CapturedContainers captured = capturedAndPlaced("minecraft:chest", new long[] { 12L }, 12L);
        assertEquals(OutlineClass.UNSAVED, OutlineClassifier.classify(new long[] { 11L, 12L }, "minecraft:chest",
                null, false, captured, savedAs(12L, "minecraft:chest")));
    }

    @Test
    void aDoubleChestWithItsPlacedHalfOverTheSavedHalfIsUnsaved() {
        RecoveredCoverage recovered = savedAs(types(11L, "minecraft:chest", 12L, "minecraft:chest"));
        assertEquals(OutlineClass.UNSAVED, OutlineClassifier.classify(new long[] { 11L, 12L }, "minecraft:chest",
                null, false, placed(12L), recovered));
    }

    @Test
    void aDoubleChestOpenedAfterItsHalfWasPlacedIsCaptured() {
        CapturedContainers captured = capturedAndPlaced("minecraft:chest", new long[] { 11L, 12L }, 12L);
        assertEquals(OutlineClass.CAPTURED, OutlineClassifier.classify(new long[] { 11L, 12L }, "minecraft:chest",
                null, false, captured, RecoveredCoverage.EMPTY));
    }

    @Test
    void aContainerThePlayerPlacedAndThenOpenedIsCaptured() {
        CapturedContainers captured = capturedAndPlaced("minecraft:chest", new long[] { 4L }, 4L);
        assertEquals(OutlineClass.CAPTURED, OutlineClassifier.classify(new long[] { 4L }, "minecraft:chest", null,
                false, captured, savedAs(4L, "minecraft:chest")));
    }

    @Test
    void aPlacedCellOpenedSinceThatChangedTypeIsNotRecovered() {
        CapturedContainers captured = capturedAndPlaced("minecraft:barrel", new long[] { 4L }, 4L);
        assertEquals(OutlineClass.UNSAVED, OutlineClassifier.classify(new long[] { 4L }, "minecraft:chest", null,
                false, captured, savedAs(4L, "minecraft:chest")));
    }

    @Test
    void aPlacedMarkOnAnotherCellLeavesTheSavedChestRecovered() {
        assertEquals(OutlineClass.RECOVERED, OutlineClassifier.classify(new long[] { 4L }, "minecraft:chest", null,
                false, placed(5L), savedAs(4L, "minecraft:chest")));
    }

    @Test
    void aPlacedEnderChestKeepsNoRimOnceTheInventoryIsCaptured() {
        CapturedContainers captured = new CapturedContainers(LongSets.EMPTY_SET, ImmutableSet.of(), true,
                new Long2IntOpenHashMap(), new Long2ObjectOpenHashMap<>(), new LongOpenHashSet(new long[] { 9L }));
        assertEquals(OutlineClass.CAPTURED, OutlineClassifier.classify(new long[] { 9L }, null, null, true, captured,
                RecoveredCoverage.EMPTY));
    }

    @Test
    void aSavedBookshelfThePlayerPlacedOverIsUnsaved() {
        RecoveredCoverage shelfSaved = shelfSavedAs(4L, 0b11);
        assertEquals(OutlineClass.RECOVERED,
                OutlineClassifier.classifyBookshelf(4L, 0b11, CapturedContainers.EMPTY, shelfSaved));
        assertEquals(OutlineClass.UNSAVED, OutlineClassifier.classifyBookshelf(4L, 0b11, placed(4L), shelfSaved));
    }

    @Test
    void aBookshelfThePlayerPlacedAndFilledIsCaptured() {
        Long2IntMap capturedSlots = new Long2IntOpenHashMap();
        capturedSlots.put(4L, 0b11);
        CapturedContainers captured = new CapturedContainers(LongSets.EMPTY_SET, ImmutableSet.of(), false,
                capturedSlots, new Long2ObjectOpenHashMap<>(), new LongOpenHashSet(new long[] { 4L }));
        assertEquals(OutlineClass.CAPTURED,
                OutlineClassifier.classifyBookshelf(4L, 0b11, captured, shelfSavedAs(4L, 0b11)));
    }

    @Test
    void aPlacedBookshelfWithOneSlotInsertedAndAnotherSavedEarlierIsUnsaved() {
        Long2IntMap capturedSlots = new Long2IntOpenHashMap();
        capturedSlots.put(4L, 0b01);
        CapturedContainers captured = new CapturedContainers(LongSets.EMPTY_SET, ImmutableSet.of(), false,
                capturedSlots, new Long2ObjectOpenHashMap<>(), new LongOpenHashSet(new long[] { 4L }));
        assertEquals(OutlineClass.UNSAVED,
                OutlineClassifier.classifyBookshelf(4L, 0b11, captured, shelfSavedAs(4L, 0b10)));
    }

    @Test
    void capturedBlockWithNoRecordedTypeFallsBackToBareMembership() {
        CapturedContainers captured = new CapturedContainers(new LongOpenHashSet(new long[] { 5L }), ImmutableSet.of(),
                false);
        assertEquals(OutlineClass.CAPTURED, OutlineClassifier.classify(new long[] { 5L }, "minecraft:chest", null,
                false, captured, RecoveredCoverage.EMPTY));
    }

    @Test
    void bookshelfEmptyDrawsNoRim() {
        assertEquals(OutlineClass.CAPTURED, OutlineClassifier.classifyBookshelf(0, 0, 0));
    }

    @Test
    void bookshelfCapturedWhenEveryOccupiedSlotCapturedThisSession() {
        assertEquals(OutlineClass.CAPTURED, OutlineClassifier.classifyBookshelf(0b111, 0b111, 0));
    }

    @Test
    void bookshelfUnsavedWhenAnOccupiedSlotIsUncaptured() {
        assertEquals(OutlineClass.UNSAVED, OutlineClassifier.classifyBookshelf(0b111, 0b011, 0));
    }

    @Test
    void bookshelfRecoveredWhenEveryOccupiedSlotSavedPriorAndUndisturbed() {
        assertEquals(OutlineClass.RECOVERED, OutlineClassifier.classifyBookshelf(0b111, 0, 0b111));
    }

    @Test
    void bookshelfUnsavedWhenOnlySomeOccupiedSlotsSavedPrior() {
        assertEquals(OutlineClass.UNSAVED, OutlineClassifier.classifyBookshelf(0b111, 0, 0b011));
    }

    @Test
    void bookshelfRecoveredWhenThisSessionAddedToTheSavedShelf() {
        assertEquals(OutlineClass.RECOVERED, OutlineClassifier.classifyBookshelf(0b111, 0b001, 0b111));
    }

    @Test
    void bookshelfRecoveredWhenAnInsertWasRemovedAgain() {
        assertEquals(OutlineClass.RECOVERED, OutlineClassifier.classifyBookshelf(0b110, 0b001, 0b111));
    }

    @Test
    void bookshelfUnsavedWhenOneSlotIsCoveredByNeitherMask() {
        assertEquals(OutlineClass.UNSAVED, OutlineClassifier.classifyBookshelf(0b111, 0b001, 0b011));
    }

    @Test
    void bookshelfIgnoresCapturedBitsForUnoccupiedSlots() {
        assertEquals(OutlineClass.CAPTURED, OutlineClassifier.classifyBookshelf(0b1, 0b100001, 0));
    }

    @Test
    void bookshelfIgnoresSavedBitsForUnoccupiedSlots() {
        assertEquals(OutlineClass.RECOVERED, OutlineClassifier.classifyBookshelf(0b1, 0, 0b100001));
    }

    @Test
    void bookshelfHandlesAllSixSlots() {
        assertEquals(OutlineClass.CAPTURED, OutlineClassifier.classifyBookshelf(0b111111, 0b111111, 0));
        assertEquals(OutlineClass.UNSAVED, OutlineClassifier.classifyBookshelf(0b100000, 0, 0));
        assertEquals(OutlineClass.CAPTURED, OutlineClassifier.classifyBookshelf(0b100000, 0b100000, 0));
    }

    @Test
    void bookshelfCapturedTakesPrecedenceOverRecovered() {
        assertEquals(OutlineClass.CAPTURED, OutlineClassifier.classifyBookshelf(0b111, 0b111, 0b111));
    }

    @Test
    void hueForMapsRecoveredToTheRecoveredHueAndTheRestToUnsaved() {
        OutlineConfig config = new OutlineConfig(true, 96, MarkerHue.RED, MarkerHue.VIOLET, MarkerHue.YELLOW, 1.0f,
                false);
        assertEquals(MarkerHue.VIOLET, OutlineClassifier.hueFor(OutlineClass.RECOVERED, config));
        assertEquals(MarkerHue.RED, OutlineClassifier.hueFor(OutlineClass.UNSAVED, config));
        assertEquals(MarkerHue.RED, OutlineClassifier.hueFor(OutlineClass.CAPTURED, config));
    }

    @Test
    void aReadyMarkOnAnUnsavedOrRecoveredRimGivesTheSkippedColor() {
        OutlineConfig config = new OutlineConfig(true, 96, MarkerHue.RED, MarkerHue.VIOLET, MarkerHue.WHITE, 1.0f,
                false);
        assertEquals(MarkerHue.WHITE, OutlineClassifier.rimHue(OutlineClass.UNSAVED, config, true));
        assertEquals(MarkerHue.WHITE, OutlineClassifier.rimHue(OutlineClass.RECOVERED, config, true));
    }

    @Test
    void aWaitingMarkGivesTodaysColor() {
        OutlineConfig config = new OutlineConfig(true, 96, MarkerHue.RED, MarkerHue.VIOLET, MarkerHue.WHITE, 1.0f,
                false);
        assertEquals(MarkerHue.RED, OutlineClassifier.rimHue(OutlineClass.UNSAVED, config, false));
        assertEquals(MarkerHue.VIOLET, OutlineClassifier.rimHue(OutlineClass.RECOVERED, config, false));
    }

    @Test
    void aCapturedContainerGetsNoRim() {
        OutlineConfig config = new OutlineConfig(true, 96, MarkerHue.RED, MarkerHue.VIOLET, MarkerHue.WHITE, 1.0f,
                false);
        assertNull(OutlineClassifier.rimHue(OutlineClass.CAPTURED, config, true));
        assertNull(OutlineClassifier.rimHue(OutlineClass.CAPTURED, config, false));
    }
}
