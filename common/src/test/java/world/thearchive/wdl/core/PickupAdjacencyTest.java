// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PickupAdjacencyTest {
    private final PickupAdjacency adjacency = new PickupAdjacency();

    @Test
    void nothingIsTakenAtTheStart() {
        assertFalse(adjacency.takenRightBefore(0));
        assertFalse(adjacency.takenRightBefore(7));
    }

    @Test
    void aPlayersTakeIsTakenRightBefore() {
        adjacency.take(7, true);
        assertTrue(adjacency.takenRightBefore(7));
        assertFalse(adjacency.takenRightBefore(8));
    }

    @Test
    void aTakeByAnotherCollectorIsNot() {
        adjacency.take(7, false);
        assertFalse(adjacency.takenRightBefore(7));
    }

    @Test
    void aTakeByAnotherCollectorEndsAnEarlierPlayersTake() {
        adjacency.take(7, true);
        adjacency.take(8, false);
        assertFalse(adjacency.takenRightBefore(7));
        assertFalse(adjacency.takenRightBefore(8));
    }

    @Test
    void anotherPacketEndsIt() {
        adjacency.take(7, true);
        adjacency.other();
        assertFalse(adjacency.takenRightBefore(7));
    }

    @Test
    void aLaterTakeReplacesIt() {
        adjacency.take(7, true);
        adjacency.take(8, true);
        assertFalse(adjacency.takenRightBefore(7));
        assertTrue(adjacency.takenRightBefore(8));
    }

    @Test
    void readingDoesNotEndIt() {
        adjacency.take(7, true);
        assertTrue(adjacency.takenRightBefore(7));
        assertTrue(adjacency.takenRightBefore(7));
    }
}
