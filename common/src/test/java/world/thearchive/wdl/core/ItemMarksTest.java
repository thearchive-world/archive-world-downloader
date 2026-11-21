// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class ItemMarksTest {
    private static final UUID A = new UUID(0L, 1L);
    private static final UUID B = new UUID(0L, 2L);
    private static final String HOME = "home";
    private static final String AWAY = "away";
    private static final String KEY = "pebble";
    private static final String OTHER_KEY = "feather";

    private final RecordingOutcomes outcomes = new RecordingOutcomes();
    private final ItemMarks marks = new ItemMarks(outcomes);

    private static ItemFacts at(double x, double y, double z, int count) {
        return new ItemFacts(HOME, x, y, z, KEY, count);
    }

    private static ItemFacts facts(String dimension, double x, double y, double z, @Nullable Object key, int count) {
        return new ItemFacts(dimension, x, y, z, key, count);
    }

    private void rise(int id, double x, double y, double z, int rise, long timeCount) {
        marks.rose(id, at(x, y, z, 10 + rise), 10, timeCount);
    }

    @Test
    void onlyKeyAndKnownCountMakeMark() {
        assertEquals(KEY, ItemMarks.markKey(at(0.0, 0.0, 0.0, 1)));
        assertNull(ItemMarks.markKey(at(0.0, 0.0, 0.0, ItemCounts.UNKNOWN)));
        assertNull(ItemMarks.markKey(facts(HOME, 0.0, 0.0, 0.0, null, 1)));
    }

    @Test
    void aCellIsFourBlocksWide() {
        assertEquals(-2, ItemMarks.cell(-4.01));
        assertEquals(-1, ItemMarks.cell(-4.0));
        assertEquals(-1, ItemMarks.cell(-0.5));
        assertEquals(0, ItemMarks.cell(0.0));
        assertEquals(0, ItemMarks.cell(3.99));
        assertEquals(1, ItemMarks.cell(4.0));
    }

    @Test
    void aRiseMatchedByOneRemovedItemAbsorbsIt() {
        marks.removed(5, 1L, A, at(0.5, 64.0, 0.5, 4), 1L);
        marks.rose(9, at(1.0, 64.0, 1.0, 6), 2, 1L);
        assertEquals(Collections.singletonList("absorbed 5/1 " + A), outcomes.calls);
        marks.close();
        assertEquals(Collections.singletonList("absorbed 5/1 " + A), outcomes.calls);
    }

    @Test
    void aRiseWithNoCandidateAbsorbsNothing() {
        rise(9, 0.5, 64.0, 0.5, 4, 1L);
        marks.removed(5, 1L, A, at(0.5, 64.0, 0.5, 4), 1L);
        rise(9, 0.5, 64.0, 0.5, 3, 1L);
        assertEquals(Collections.emptyList(), outcomes.calls);
    }

    @Test
    void aDifferentKeyIsNoCandidate() {
        marks.removed(5, 1L, A, facts(HOME, 0.5, 64.0, 0.5, OTHER_KEY, 4), 1L);
        rise(9, 0.5, 64.0, 0.5, 4, 1L);
        assertEquals(Collections.emptyList(), outcomes.calls);
    }

    @Test
    void anotherDimensionIsNoCandidate() {
        marks.removed(5, 1L, A, facts(AWAY, 0.5, 64.0, 0.5, KEY, 4), 1L);
        rise(9, 0.5, 64.0, 0.5, 4, 1L);
        marks.removed(6, 1L, B, at(0.5, 64.0, 0.5, 4), 1L);
        marks.rose(9, facts(AWAY, 0.5, 64.0, 0.5, KEY, 14), 10, 1L);
        assertEquals(Collections.singletonList("absorbed 5/1 " + A), outcomes.calls);
    }

    @Test
    void outOfReachIsNoCandidate() {
        marks.removed(5, 1L, A, at(3.1, 64.0, 0.5, 1), 1L);
        marks.removed(6, 1L, A, at(0.5, 64.0, -2.1, 1), 1L);
        marks.removed(7, 1L, A, at(0.5, 72.1, 0.5, 1), 1L);
        marks.removed(8, 1L, A, at(0.5, 55.9, 0.5, 1), 1L);
        rise(9, 0.5, 64.0, 0.5, 1, 1L);
        assertEquals(Collections.emptyList(), outcomes.calls);
    }

    @Test
    void theEdgeOfReachIsInReach() {
        marks.removed(5, 1L, A, at(3.0, 64.0, 0.5, 1), 1L);
        marks.removed(6, 1L, A, at(0.5, 64.0, -2.0, 2), 1L);
        marks.removed(7, 1L, A, at(0.5, 72.0, 0.5, 4), 1L);
        marks.removed(8, 1L, A, at(0.5, 56.0, 0.5, 8), 1L);
        rise(9, 0.5, 64.0, 0.5, 15, 1L);
        assertEquals(Arrays.asList("absorbed 5/1 " + A, "absorbed 6/1 " + A, "absorbed 7/1 " + A, "absorbed 8/1 " + A),
                outcomes.calls);
    }

    @Test
    void aCandidateInNeighboringCellIsInReach() {
        marks.removed(5, 1L, A, at(-1.5, 64.0, 3.5, 1), 1L);
        marks.removed(6, 1L, A, at(0.5, 64.0, 5.5, 2), 1L);
        marks.removed(7, 1L, A, at(-1.5, 64.0, 5.5, 4), 1L);
        rise(9, 0.5, 64.0, 3.5, 7, 1L);
        assertEquals(Arrays.asList("absorbed 5/1 " + A, "absorbed 6/1 " + A, "absorbed 7/1 " + A), outcomes.calls);
    }

    @Test
    void theEarliestMarkedOfEqualCandidatesIsAbsorbed() {
        marks.removed(5, 1L, A, at(2.0, 64.0, 1.0, 4), 1L);
        marks.removed(6, 1L, B, at(-0.5, 64.0, 1.0, 4), 1L);
        rise(9, 1.0, 64.0, 1.0, 4, 1L);
        assertEquals(Collections.singletonList("absorbed 5/1 " + A), outcomes.calls);
    }

    @Test
    void theRisingItemIsNoCandidateForItself() {
        marks.removed(5, 1L, A, at(0.5, 64.0, 0.5, 4), 1L);
        rise(5, 0.5, 64.0, 0.5, 4, 1L);
        assertEquals(Collections.emptyList(), outcomes.calls);
    }

    @Test
    void aMarkOlderThanTheLimitIsNoCandidate() {
        marks.removed(5, 1L, A, at(0.5, 64.0, 0.5, 4), 1L);
        marks.time(2L);
        assertEquals(Collections.emptyList(), outcomes.calls);
        marks.time(3L);
        assertEquals(Collections.singletonList("unused 5/1"), outcomes.calls);
        rise(9, 0.5, 64.0, 0.5, 4, 3L);
        assertEquals(Collections.singletonList("unused 5/1"), outcomes.calls);

        marks.removed(6, 1L, B, at(0.5, 64.0, 0.5, 4), 3L);
        rise(9, 0.5, 64.0, 0.5, 4, 5L);
        assertEquals(Arrays.asList("unused 5/1", "unused 6/1"), outcomes.calls);
    }

    @Test
    void aHopperEntryIsConsumedWithNothingAbsorbed() {
        marks.hopperTook(at(0.5, 64.0, 0.5, 4), 1L);
        rise(9, 0.5, 64.0, 0.5, 4, 1L);
        assertEquals(Collections.emptyList(), outcomes.calls);
        marks.removed(5, 1L, A, at(0.5, 64.0, 0.5, 4), 1L);
        rise(9, 0.5, 64.0, 0.5, 4, 1L);
        assertEquals(Collections.singletonList("absorbed 5/1 " + A), outcomes.calls);
    }

    @Test
    void anEntryAndAnItemOfTheSameCountUseTheEntry() {
        marks.removed(5, 1L, A, at(0.5, 64.0, 0.5, 4), 1L);
        marks.hopperTook(at(0.6, 64.0, 0.6, 4), 1L);
        rise(9, 0.5, 64.0, 0.5, 4, 1L);
        assertEquals(Collections.emptyList(), outcomes.calls);
        rise(9, 0.5, 64.0, 0.5, 4, 1L);
        assertEquals(Collections.singletonList("absorbed 5/1 " + A), outcomes.calls);
    }

    @Test
    void aHopperTakeWithoutCountLeavesNoEntry() {
        marks.hopperTook(at(0.5, 64.0, 0.5, ItemCounts.UNKNOWN), 1L);
        marks.hopperTook(facts(HOME, 0.5, 64.0, 0.5, null, 4), 1L);
        marks.removed(5, 1L, A, at(0.5, 64.0, 0.5, 4), 1L);
        rise(9, 0.5, 64.0, 0.5, 4, 1L);
        assertEquals(Collections.singletonList("absorbed 5/1 " + A), outcomes.calls);
    }

    @Test
    void twoStacksSharingCandidatesTakeEachOnce() {
        marks.removed(5, 1L, A, at(0.5, 64.0, 0.5, 4), 1L);
        rise(9, 0.5, 64.0, 0.5, 4, 1L);
        rise(10, 1.5, 64.0, 0.5, 4, 1L);
        assertEquals(Collections.singletonList("absorbed 5/1 " + A), outcomes.calls);
    }

    @Test
    void aSpawnOfTheIdForgetsItsEntry() {
        marks.removed(5, 1L, A, at(0.5, 64.0, 0.5, 4), 1L);
        marks.forget(5, 2L);
        rise(9, 0.5, 64.0, 0.5, 4, 1L);
        marks.close();
        assertEquals(Collections.emptyList(), outcomes.calls);

        marks.removed(6, 3L, B, at(0.5, 64.0, 0.5, 4), 1L);
        marks.forget(6, 2L);
        rise(9, 0.5, 64.0, 0.5, 4, 1L);
        assertEquals(Collections.singletonList("absorbed 6/3 " + B), outcomes.calls);
    }

    @Test
    void aDrainedCandidateIsForgotten() {
        marks.removed(5, 1L, A, at(0.5, 64.0, 0.5, 4), 1L);
        marks.forget(5, 1L);
        rise(9, 0.5, 64.0, 0.5, 4, 1L);
        marks.time(2L);
        marks.time(3L);
        marks.close();
        assertEquals(Collections.emptyList(), outcomes.calls);
    }

    @Test
    void theCountArrivingBeforeTheRemovalMatchesAnEarlierMark() {
        marks.removed(5, 1L, A, at(0.5, 64.0, 0.5, 4), 1L);
        rise(9, 0.5, 64.0, 0.5, 4, 1L);
        marks.removed(6, 1L, B, at(0.5, 64.0, 0.5, 4), 1L);
        marks.close();
        assertEquals(Arrays.asList("absorbed 5/1 " + A, "unused 6/1"), outcomes.calls);
    }

    @Test
    void aStepBackInGameTimeEndsEveryCandidate() {
        marks.removed(5, 1L, A, at(0.5, 64.0, 0.5, 4), 1L);
        marks.hopperTook(at(0.5, 64.0, 0.5, 4), 1L);
        marks.removed(6, 1L, B, at(0.5, 64.0, 0.5, 4), 1L);
        marks.time(1L + CountedGameTime.LIVE_COUNTS);
        assertEquals(Arrays.asList("unused 5/1", "unused 6/1"), outcomes.calls);
        rise(9, 0.5, 64.0, 0.5, 4, 1L + CountedGameTime.LIVE_COUNTS);
        marks.close();
        assertEquals(Arrays.asList("unused 5/1", "unused 6/1"), outcomes.calls);
    }

    @Test
    void aMarkMadeAfterStepBackEndsTwoCountedPacketsLater() {
        long afterStepBack = 1L + CountedGameTime.LIVE_COUNTS;
        marks.removed(5, 1L, A, at(0.5, 64.0, 0.5, 4), afterStepBack);
        marks.time(afterStepBack + 1L);
        assertEquals(Collections.emptyList(), outcomes.calls);
        marks.time(afterStepBack + 2L);
        assertEquals(Collections.singletonList("unused 5/1"), outcomes.calls);
    }

    @Test
    void aRemovalInsideTheWindowClosesItWithNothingDone() {
        marks.emptied(5, 1L, at(0.5, 64.0, 0.5, 30), 1L);
        marks.removed(5, 1L, A, at(0.5, 64.0, 0.5, ItemCounts.UNKNOWN), 1L);
        marks.time(2L);
        marks.time(3L);
        marks.close();
        assertEquals(Collections.emptyList(), outcomes.calls);

        marks.emptied(6, 1L, at(0.5, 64.0, 0.5, 30), 3L);
        marks.removed(6, 1L, B, at(0.5, 64.0, 0.5, 4), 3L);
        marks.time(4L);
        marks.time(5L);
        assertEquals(Collections.singletonList("unused 6/1"), outcomes.calls);
    }

    @Test
    void aWindowThatEndsRestoresTheStack() {
        marks.emptied(5, 1L, at(0.5, 64.0, 0.5, 30), 1L);
        marks.time(2L);
        assertEquals(Collections.emptyList(), outcomes.calls);
        marks.time(3L);
        assertEquals(Collections.singletonList("restore 5/1 " + KEY + " 30"), outcomes.calls);
        marks.close();
        assertEquals(Collections.singletonList("restore 5/1 " + KEY + " 30"), outcomes.calls);
    }

    @Test
    void aSecondEmptyingOfTheRecordReplacesItsWindow() {
        marks.emptied(5, 1L, at(0.5, 64.0, 0.5, 30), 1L);
        marks.emptied(5, 1L, at(0.5, 64.0, 0.5, 20), 1L);
        marks.time(2L);
        marks.time(3L);
        marks.close();
        assertEquals(Collections.singletonList("restore 5/1 " + KEY + " 20"), outcomes.calls);
    }

    @Test
    void anEmptyingWithoutCountOpensNoWindow() {
        marks.emptied(5, 1L, at(0.5, 64.0, 0.5, ItemCounts.UNKNOWN), 1L);
        marks.emptied(6, 1L, facts(HOME, 0.5, 64.0, 0.5, null, 30), 1L);
        marks.close();
        assertEquals(Collections.emptyList(), outcomes.calls);
    }

    @Test
    void closeRestoresEveryOpenWindowAndEndsEveryCandidate() {
        marks.removed(5, 1L, A, at(0.5, 64.0, 0.5, 4), 1L);
        marks.emptied(6, 1L, at(0.5, 64.0, 0.5, 30), 1L);
        marks.hopperTook(at(0.5, 64.0, 0.5, 2), 1L);
        marks.removed(7, 1L, B, at(0.5, 64.0, 0.5, 3), 1L);
        marks.close();
        List<String> expected = Arrays.asList("unused 5/1", "restore 6/1 " + KEY + " 30", "unused 7/1");
        assertEquals(expected, outcomes.calls);
        marks.close();
        rise(9, 0.5, 64.0, 0.5, 2, 1L);
        assertEquals(expected, outcomes.calls);
    }

    @Test
    void aCandidateEndedByCloseIsAbsorbedByNoLaterRise() {
        marks.removed(5, 1L, A, at(0.5, 64.0, 0.5, 4), 1L);
        marks.close();
        rise(9, 0.5, 64.0, 0.5, 4, 1L);
        assertEquals(Collections.singletonList("unused 5/1"), outcomes.calls);
    }

    @Test
    void aHopperEntryEndedByCloseIsUsedByNoLaterRise() {
        marks.hopperTook(at(0.5, 64.0, 0.5, 2), 1L);
        marks.close();
        marks.removed(5, 1L, A, at(0.5, 64.0, 0.5, 3), 1L);
        rise(9, 0.5, 64.0, 0.5, 5, 1L);
        marks.close();
        assertEquals(Collections.singletonList("unused 5/1"), outcomes.calls);
    }

    @Test
    void aSpawnOfTheIdClosesItsWindow() {
        marks.emptied(5, 1L, at(0.5, 64.0, 0.5, 30), 1L);
        marks.forget(5, 2L);
        marks.time(2L);
        marks.time(3L);
        marks.close();
        assertEquals(Collections.emptyList(), outcomes.calls);

        marks.emptied(6, 3L, at(0.5, 64.0, 0.5, 30), 3L);
        marks.forget(6, 2L);
        marks.close();
        assertEquals(Collections.singletonList("restore 6/3 " + KEY + " 30"), outcomes.calls);
    }

    private static final class RecordingOutcomes implements ItemMarks.Outcomes {
        final List<String> calls = new ArrayList<>();

        @Override
        public void absorbed(int id, long spawnNumber, UUID uuid) {
            calls.add("absorbed " + id + "/" + spawnNumber + " " + uuid);
        }

        @Override
        public void unused(int id, long spawnNumber) {
            calls.add("unused " + id + "/" + spawnNumber);
        }

        @Override
        public void restore(int id, long spawnNumber, Object key, int count) {
            calls.add("restore " + id + "/" + spawnNumber + " " + key + " " + count);
        }
    }
}
