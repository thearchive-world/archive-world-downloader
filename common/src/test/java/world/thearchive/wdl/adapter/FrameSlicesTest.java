// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FrameSlicesTest {
    private static final int[] NO_PASSENGERS = new int[0];
    private static final int NO_HOLDER = 0;

    private static PacketEntity<String, String, String> frame(int id, int[] passengers, int leashHolderId) {
        return new PacketEntity<String, String, String>(id, new UUID(0, id), 0L, new EntityPos(0, 0, 0, 0, 0),
                "spawn", Collections.<String>emptyList(), Collections.<String>emptyList(), passengers,
                leashHolderId);
    }

    private static PacketEntity<String, String, String> lone(int id) {
        return frame(id, NO_PASSENGERS, NO_HOLDER);
    }

    private static PacketEntity<String, String, String> vehicle(int id, int... riders) {
        return frame(id, riders, NO_HOLDER);
    }

    private static List<List<Integer>> idsOf(List<List<PacketEntity<String, String, String>>> slices) {
        List<List<Integer>> ids = new ArrayList<>();
        for (List<PacketEntity<String, String, String>> slice : slices) {
            List<Integer> sliceIds = new ArrayList<>();
            for (PacketEntity<String, String, String> frame : slice) {
                sliceIds.add(frame.id());
            }
            ids.add(sliceIds);
        }
        return ids;
    }

    private static List<Integer> sliceHolding(List<List<Integer>> slices, int id) {
        for (List<Integer> slice : slices) {
            if (slice.contains(id)) {
                return slice;
            }
        }
        throw new AssertionError("no slice holds " + id);
    }

    private static void assertEachOnce(List<List<Integer>> slices, Integer... expected) {
        List<Integer> all = new ArrayList<>();
        for (List<Integer> slice : slices) {
            all.addAll(slice);
        }
        Collections.sort(all);
        List<Integer> sortedExpected = new ArrayList<>(Arrays.asList(expected));
        Collections.sort(sortedExpected);
        assertEquals(sortedExpected, all);
    }

    @Test
    void anEmptyListHasNoSlices() {
        List<PacketEntity<String, String, String>> frames = new ArrayList<>();

        assertTrue(FrameSlices.slices(frames, 2).isEmpty());
    }

    @Test
    void framesAreCutIntoSlicesOfTheGivenSizeInOrder() {
        List<PacketEntity<String, String, String>> frames = Arrays.asList(lone(1), lone(2), lone(3), lone(4),
                lone(5));

        List<List<Integer>> slices = idsOf(FrameSlices.slices(frames, 2));

        assertEquals(Arrays.asList(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5)), slices);
    }

    @Test
    void aVehicleAndItsRidersStayInOneSlice() {
        List<PacketEntity<String, String, String>> frames = Arrays.asList(lone(1), lone(2), vehicle(3, 5), lone(4),
                lone(5));

        List<List<Integer>> slices = idsOf(FrameSlices.slices(frames, 2));

        assertTrue(sliceHolding(slices, 3).contains(5));
        assertEachOnce(slices, 1, 2, 3, 4, 5);
    }

    @Test
    void aRiderOfAnotherRiderStaysWithTheRootVehicle() {
        List<PacketEntity<String, String, String>> frames = Arrays.asList(vehicle(3, 5), vehicle(5, 6), lone(6));

        List<List<Integer>> slices = idsOf(FrameSlices.slices(frames, 1));

        assertEquals(Arrays.asList(Arrays.asList(3, 5, 6)), slices);
    }

    @Test
    void aLeashedMobAndItsHolderStayInOneSlice() {
        List<PacketEntity<String, String, String>> frames = Arrays.asList(frame(7, NO_PASSENGERS, 8), lone(9),
                lone(10), lone(8));

        List<List<Integer>> slices = idsOf(FrameSlices.slices(frames, 1));

        assertTrue(sliceHolding(slices, 7).contains(8));
        assertEachOnce(slices, 7, 8, 9, 10);
    }

    @Test
    void aGroupLargerThanTheSizeGetsItsOwnSlice() {
        List<PacketEntity<String, String, String>> frames = Arrays.asList(vehicle(1, 2, 3, 4), lone(2), lone(3),
                lone(4), lone(5));

        List<List<Integer>> slices = idsOf(FrameSlices.slices(frames, 2));

        assertEquals(Arrays.asList(Arrays.asList(1, 2, 3, 4), Arrays.asList(5)), slices);
    }

    @Test
    void separateGroupsAreNotMergedPastTheSize() {
        List<PacketEntity<String, String, String>> frames = Arrays.asList(vehicle(1, 2), lone(2), vehicle(3, 4),
                lone(4));

        List<List<Integer>> slices = idsOf(FrameSlices.slices(frames, 2));

        assertEquals(Arrays.asList(Arrays.asList(1, 2), Arrays.asList(3, 4)), slices);
    }

    @Test
    void aListThatFitsOneSliceKeepsItsOrder() {
        List<PacketEntity<String, String, String>> frames = Arrays.asList(lone(1), lone(2), vehicle(3, 1), lone(4));

        List<List<PacketEntity<String, String, String>>> slices = FrameSlices.slices(frames, 4);

        assertEquals(Arrays.asList(frames), slices);
    }

    @Test
    void aSizeBelowOneIsRefused() {
        List<PacketEntity<String, String, String>> frames = Arrays.asList(lone(1));

        assertThrows(IllegalArgumentException.class, () -> FrameSlices.slices(frames, 0));
    }
}
