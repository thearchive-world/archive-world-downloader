// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ItemCountsTest {
    @Test
    void aPositiveServerCountIsKept() {
        assertEquals(1, ItemCounts.fromServer(1));
        assertEquals(64, ItemCounts.fromServer(64));
    }

    @Test
    void aCountOfZeroOrBelowIsUnknown() {
        assertEquals(ItemCounts.UNKNOWN, ItemCounts.fromServer(0));
        assertEquals(ItemCounts.UNKNOWN, ItemCounts.fromServer(-1));
        assertEquals(ItemCounts.UNKNOWN, ItemCounts.fromServer(-128));
    }

    @Test
    void aTakeByAnotherLowersTheCount() {
        assertEquals(7, ItemCounts.afterTakeByOther(10, 3));
    }

    @Test
    void aTakeByAnotherThatEmptiesItClearsTheCount() {
        assertEquals(ItemCounts.UNKNOWN, ItemCounts.afterTakeByOther(3, 3));
        assertEquals(ItemCounts.UNKNOWN, ItemCounts.afterTakeByOther(3, 5));
    }

    @Test
    void aTakeWithNoAmountClearsTheCount() {
        assertEquals(ItemCounts.UNKNOWN, ItemCounts.afterTakeByOther(10, ItemCounts.NO_AMOUNT));
    }

    @Test
    void aTakeByAnotherOfAnUnknownCountStaysUnknown() {
        assertEquals(ItemCounts.UNKNOWN, ItemCounts.afterTakeByOther(ItemCounts.UNKNOWN, 3));
    }

    @Test
    void aTakeMatchesAnEqualCount() {
        assertTrue(ItemCounts.takeMatches(7, 7));
    }

    @Test
    void aTakeDoesNotMatchAnotherCount() {
        assertFalse(ItemCounts.takeMatches(10, 7));
    }

    @Test
    void aTakeMatchesWhenEitherSideIsUnknown() {
        assertTrue(ItemCounts.takeMatches(ItemCounts.UNKNOWN, 7));
        assertTrue(ItemCounts.takeMatches(10, ItemCounts.NO_AMOUNT));
    }
}
