// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.platform;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class LeaveEdgeTest {
    private final Object a = new Object();
    private final Object b = new Object();

    @Test
    void firesOnceWhenTheClientLevelClearsWithTheChannelClosed() {
        LeaveEdge<Object> edge = new LeaveEdge<>();

        assertTrue(edge.shouldFireAtUnload(a, true, false, false));
        assertFalse(edge.shouldFireAtUnload(a, true, false, false));
    }

    @Test
    void aRemovedEntityNeverFires() {
        LeaveEdge<Object> edge = new LeaveEdge<>();

        assertFalse(edge.shouldFireAtUnload(a, true, false, true));
        assertTrue(edge.shouldFireAtUnload(a, true, false, false));
    }

    @Test
    void anOpenChannelNeverFires() {
        LeaveEdge<Object> edge = new LeaveEdge<>();

        assertFalse(edge.shouldFireAtUnload(a, true, true, false));
    }

    @Test
    void anotherLevelNeverFires() {
        LeaveEdge<Object> edge = new LeaveEdge<>();

        assertFalse(edge.shouldFireAtUnload(a, false, false, false));
    }

    @Test
    void aNewListenerFiresAgain() {
        LeaveEdge<Object> edge = new LeaveEdge<>();

        assertTrue(edge.shouldFireAtUnload(a, true, false, false));
        assertTrue(edge.shouldFireAtUnload(b, true, false, false));
    }

    @Test
    void theBackstopFiresWhenTheEdgeMissed() {
        LeaveEdge<Object> edge = new LeaveEdge<>();

        assertFalse(edge.shouldFireAtTickEnd(a, x -> true));
        assertTrue(edge.shouldFireAtTickEnd(null, x -> false));
        assertFalse(edge.shouldFireAtTickEnd(null, x -> false));
    }

    @Test
    void theBackstopIsSilentAfterTheEdge() {
        LeaveEdge<Object> edge = new LeaveEdge<>();

        assertFalse(edge.shouldFireAtTickEnd(a, x -> true));
        assertTrue(edge.shouldFireAtUnload(a, true, false, false));
        assertFalse(edge.shouldFireAtTickEnd(a, x -> false));
        assertFalse(edge.shouldFireAtTickEnd(null, x -> false));
    }

    @Test
    void theBackstopIgnoresAnOpenConnection() {
        LeaveEdge<Object> edge = new LeaveEdge<>();

        assertFalse(edge.shouldFireAtTickEnd(a, x -> true));
        assertFalse(edge.shouldFireAtTickEnd(null, x -> true));
    }

    @Test
    void theBackstopFiresWhenTheListenerIsReplaced() {
        LeaveEdge<Object> edge = new LeaveEdge<>();

        assertFalse(edge.shouldFireAtTickEnd(a, x -> true));
        assertTrue(edge.shouldFireAtTickEnd(b, x -> x != a));
    }

    @Test
    void noListenerNoFire() {
        LeaveEdge<Object> edge = new LeaveEdge<>();

        assertFalse(edge.shouldFireAtTickEnd(null, x -> false));
    }

    @Test
    void theSameListenerTwiceNeverFires() {
        LeaveEdge<Object> edge = new LeaveEdge<>();

        assertFalse(edge.shouldFireAtTickEnd(a, x -> false));
        assertFalse(edge.shouldFireAtTickEnd(a, x -> false));
    }

    @Test
    void aFiredRecordIsDroppedOnceTheListenerGoes() {
        LeaveEdge<Object> edge = new LeaveEdge<>();

        assertTrue(edge.shouldFireAtUnload(a, true, false, false));
        assertFalse(edge.shouldFireAtTickEnd(a, x -> true));
        assertFalse(edge.shouldFireAtTickEnd(null, x -> false));
        assertFalse(edge.shouldFireAtTickEnd(a, x -> true));
        assertTrue(edge.shouldFireAtTickEnd(null, x -> false));
    }

    @Test
    void aRecordTheBackstopNeverSampledIsDroppedAtTheNextSample() {
        LeaveEdge<Object> edge = new LeaveEdge<>();

        assertTrue(edge.shouldFireAtUnload(a, true, false, false));
        assertFalse(edge.shouldFireAtTickEnd(null, x -> false));
        assertFalse(edge.shouldFireAtTickEnd(a, x -> true));
        assertTrue(edge.shouldFireAtTickEnd(null, x -> false));
    }

    @Test
    void equalButDistinctListenersAreDistinct() {
        Object first = new AlwaysEqual();
        Object second = new AlwaysEqual();

        LeaveEdge<Object> unloadThenUnload = new LeaveEdge<>();
        assertTrue(unloadThenUnload.shouldFireAtUnload(first, true, false, false));
        assertTrue(unloadThenUnload.shouldFireAtUnload(second, true, false, false));

        LeaveEdge<Object> replaced = new LeaveEdge<>();
        assertFalse(replaced.shouldFireAtTickEnd(first, x -> true));
        assertTrue(replaced.shouldFireAtTickEnd(second, x -> false));

        LeaveEdge<Object> firedForAnother = new LeaveEdge<>();
        assertFalse(firedForAnother.shouldFireAtTickEnd(second, x -> true));
        assertTrue(firedForAnother.shouldFireAtUnload(first, true, false, false));
        assertTrue(firedForAnother.shouldFireAtTickEnd(null, x -> false));

        LeaveEdge<Object> droppedAtAnotherListener = new LeaveEdge<>();
        assertTrue(droppedAtAnotherListener.shouldFireAtUnload(first, true, false, false));
        assertFalse(droppedAtAnotherListener.shouldFireAtTickEnd(second, x -> true));
        assertFalse(droppedAtAnotherListener.shouldFireAtTickEnd(first, x -> true));
        assertTrue(droppedAtAnotherListener.shouldFireAtTickEnd(null, x -> false));
    }

    private static final class AlwaysEqual {
        @Override
        public boolean equals(Object other) {
            return true;
        }

        @Override
        public int hashCode() {
            return 1;
        }
    }
}
