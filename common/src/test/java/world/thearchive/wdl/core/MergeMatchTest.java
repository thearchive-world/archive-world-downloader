// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

class MergeMatchTest {
    @Test
    void oneCandidateOfTheRiseIsChosen() {
        assertArrayEquals(new int[] { 1 },
                MergeMatch.choose(5, new int[] { 3, 5, 7 }, new boolean[] { false, false, false }));
    }

    @Test
    void severalThatAddUpAreChosen() {
        assertArrayEquals(new int[] { 0, 1 }, MergeMatch.choose(8, new int[] { 3, 5 }, new boolean[] { false, false }));
    }

    @Test
    void noSetThatAddsUpChoosesNothing() {
        assertNull(MergeMatch.choose(4, new int[] { 3, 5 }, new boolean[] { false, false }));
        assertNull(MergeMatch.choose(1, new int[0], new boolean[0]));
    }

    @Test
    void theSetWithTheMostHopperCountWins() {
        assertArrayEquals(new int[] { 1 }, MergeMatch.choose(4, new int[] { 4, 4 }, new boolean[] { false, true }));
    }

    @Test
    void aSetWithMoreHopperCountWinsOverAnEqualSize() {
        assertArrayEquals(new int[] { 1, 2 },
                MergeMatch.choose(4, new int[] { 4, 2, 2 }, new boolean[] { false, true, false }));
    }

    @Test
    void tiesGoToTheEarliestCandidates() {
        assertArrayEquals(new int[] { 0 },
                MergeMatch.choose(2, new int[] { 2, 2, 2 }, new boolean[] { false, false, false }));
        assertArrayEquals(new int[] { 0, 1 },
                MergeMatch.choose(2, new int[] { 1, 1, 2 }, new boolean[] { false, false, false }));
        assertArrayEquals(new int[] { 1 },
                MergeMatch.choose(2, new int[] { 1, 2, 2 }, new boolean[] { false, true, true }));
    }

    @Test
    void aRiseAboveEveryCandidateTogetherIsSkippedAtOnce() {
        assertNull(MergeMatch.choose(Integer.MAX_VALUE, new int[] { 1, 1, 1 }, new boolean[] { false, false, false }));
    }

    @Test
    void aRiseAmongManyEqualCandidatesDropsExactlyTheRise() {
        int[] counts = new int[60];
        boolean[] fromHopper = new boolean[60];
        Arrays.fill(counts, 1);
        for (int i = 20; i < 30; i++) {
            fromHopper[i] = true;
        }
        assertArrayEquals(new int[] { 20, 21, 22 }, MergeMatch.choose(3, counts, fromHopper));
    }
}
