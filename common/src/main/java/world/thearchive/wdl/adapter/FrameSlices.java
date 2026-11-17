// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

final class FrameSlices {
    private static final int NO_HOLDER = 0;
    private static final int NO_SLICE = -1;

    private FrameSlices() {}

    static <P, V, E> List<List<PacketEntity<P, V, E>>> slices(List<PacketEntity<P, V, E>> frames, int size) {
        if (size < 1) {
            throw new IllegalArgumentException("a slice holds at least one frame: " + size);
        }
        int[] parents = new int[frames.size()];
        Map<Integer, Integer> indexById = new HashMap<>();
        for (int i = 0; i < parents.length; i++) {
            parents[i] = i;
            indexById.put(frames.get(i).id(), i);
        }
        for (int i = 0; i < parents.length; i++) {
            PacketEntity<P, V, E> frame = frames.get(i);
            for (int riderId : frame.passengers()) {
                link(parents, i, indexById.get(riderId));
            }
            if (frame.leashHolderId() != NO_HOLDER) {
                link(parents, i, indexById.get(frame.leashHolderId()));
            }
        }
        int[] groupSizes = new int[parents.length];
        for (int i = 0; i < parents.length; i++) {
            groupSizes[rootOf(parents, i)]++;
        }
        int[] sliceOfGroup = new int[parents.length];
        Arrays.fill(sliceOfGroup, NO_SLICE);
        List<List<PacketEntity<P, V, E>>> slices = new ArrayList<>();
        int lastSliceSize = 0;
        for (int i = 0; i < parents.length; i++) {
            int root = rootOf(parents, i);
            if (sliceOfGroup[root] == NO_SLICE) {
                if (slices.isEmpty() || lastSliceSize + groupSizes[root] > size) {
                    slices.add(new ArrayList<>());
                    lastSliceSize = 0;
                }
                sliceOfGroup[root] = slices.size() - 1;
                lastSliceSize += groupSizes[root];
            }
            slices.get(sliceOfGroup[root]).add(frames.get(i));
        }
        return slices;
    }

    private static void link(int[] parents, int index, @Nullable Integer other) {
        if (other != null) {
            parents[rootOf(parents, index)] = rootOf(parents, other);
        }
    }

    private static int rootOf(int[] parents, int index) {
        int root = index;
        while (parents[root] != root) {
            root = parents[root];
        }
        int next = index;
        while (parents[next] != root) {
            int parent = parents[next];
            parents[next] = root;
            next = parent;
        }
        return root;
    }
}
