// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The marks the item rules hold: each removed item that a neighboring stack may still have absorbed (a candidate) and
 * each item a hopper took (an entry with no record behind it), which a rise is judged against, and each restore window,
 * opened when a take by a collector that is not a player emptied an item's stored count. Only facts with a key and a
 * known count make a mark. A mark is live while {@link CountedGameTime#live} holds for the time count it was made at;
 * one that stops being live leaves, a candidate as {@link Outcomes#unused}, a window as {@link Outcomes#restore} and a
 * hopper entry with nothing reported.
 *
 * <p>A rise of a stack uses up the live candidates and hopper entries of its key, in its dimension, within reach of its
 * position and other than its own record, whose counts add up to exactly the rise, as {@link MergeMatch} chooses them
 * in the order they were marked: a candidate as {@link Outcomes#absorbed}, a hopper entry with nothing reported. A
 * removal of a record closes the window its emptying opened with nothing done. The marks are read and written on one
 * thread, and each mark is taken out before its outcome is reported.
 */
public final class ItemMarks {
    static final double SIDEWAYS_REACH = 2.5;
    static final double VERTICAL_REACH = 8.0;
    private static final int CELL_BLOCKS = 4;

    /** What happens to a mark when it leaves. */
    interface Outcomes {
        void absorbed(int id, long spawnNumber, UUID uuid);

        /**
         * The candidate of {@code id} at {@code spawnNumber} left without a rise using it: it stopped being live, or
         * the marks closed.
         */
        void unused(int id, long spawnNumber);

        /**
         * The window of {@code id} at {@code spawnNumber} ended with the record not removed: write it from the stack
         * {@code key} names at {@code count}, its stored count before the take.
         */
        void restore(int id, long spawnNumber, Object key, int count);
    }

    private final Outcomes outcomes;
    private final Deque<Mark> marks = new ArrayDeque<>();
    private final Map<String, Map<Long, List<Entry>>> cells = new HashMap<>();
    private final Map<Integer, Candidate> candidates = new HashMap<>();
    private final Map<Integer, Window> windows = new HashMap<>();
    private long sequence;

    ItemMarks(Outcomes outcomes) {
        this.outcomes = outcomes;
    }

    static @Nullable Object markKey(ItemFacts facts) {
        return facts.count() == ItemCounts.UNKNOWN ? null : facts.key();
    }

    void removed(int id, long spawnNumber, UUID uuid, ItemFacts facts, long timeCount) {
        forget(id, spawnNumber);
        Object key = markKey(facts);
        if (key == null) {
            return;
        }
        Candidate candidate = new Candidate(id, spawnNumber, uuid, facts, key, timeCount);
        candidates.put(id, candidate);
        add(candidate);
    }

    void hopperTook(ItemFacts facts, long timeCount) {
        Object key = markKey(facts);
        if (key != null) {
            add(new HopperEntry(facts, key, timeCount));
        }
    }

    void rose(int id, ItemFacts facts, int previousCount, long timeCount) {
        time(timeCount);
        Object key = markKey(facts);
        Map<Long, List<Entry>> dimensionCells = cells.get(facts.dimension());
        if (key == null || dimensionCells == null) {
            return;
        }
        List<Entry> offered = new ArrayList<>();
        int maxCellX = cell(facts.x() + SIDEWAYS_REACH);
        int maxCellZ = cell(facts.z() + SIDEWAYS_REACH);
        for (int cellX = cell(facts.x() - SIDEWAYS_REACH); cellX <= maxCellX; cellX++) {
            for (int cellZ = cell(facts.z() - SIDEWAYS_REACH); cellZ <= maxCellZ; cellZ++) {
                List<Entry> entries = dimensionCells.get(RegionMath.chunkAsLong(cellX, cellZ));
                if (entries == null) {
                    continue;
                }
                for (Entry entry : entries) {
                    if (entry.offeredTo(id, key, facts, timeCount)) {
                        offered.add(entry);
                    }
                }
            }
        }
        offered.sort((first, second) -> Long.compare(first.sequence, second.sequence));
        int[] counts = new int[offered.size()];
        boolean[] fromHopper = new boolean[offered.size()];
        for (int i = 0; i < counts.length; i++) {
            counts[i] = offered.get(i).facts.count();
            fromHopper[i] = offered.get(i) instanceof HopperEntry;
        }
        int[] chosen = MergeMatch.choose(facts.count() - previousCount, counts, fromHopper);
        if (chosen == null) {
            return;
        }
        for (int index : chosen) {
            offered.get(index).useUp();
        }
    }

    void emptied(int id, long spawnNumber, ItemFacts facts, long timeCount) {
        Object key = markKey(facts);
        if (key == null) {
            return;
        }
        Window window = new Window(id, spawnNumber, key, facts.count(), timeCount);
        windows.put(id, window);
        marks.addLast(window);
    }

    void time(long timeCount) {
        Mark head;
        while ((head = marks.peekFirst()) != null && (head.done || !CountedGameTime.live(head.timeCount, timeCount))) {
            marks.pollFirst();
            if (!head.done) {
                head.expire();
            }
        }
    }

    /**
     * Takes out, with nothing reported, the candidate and the window of {@code id} whose spawn number is at most
     * {@code spawnNumber}.
     */
    void forget(int id, long spawnNumber) {
        Candidate candidate = candidates.get(id);
        if (candidate != null && candidate.spawnNumber <= spawnNumber) {
            candidate.takeOut();
        }
        closeWindow(id, spawnNumber);
    }

    /** Ends every mark in the order they were made, reporting each candidate and window as it leaves. */
    void close() {
        Mark mark;
        while ((mark = marks.pollFirst()) != null) {
            if (!mark.done) {
                mark.expire();
            }
        }
    }

    private void closeWindow(int id, long spawnNumber) {
        Window window = windows.get(id);
        if (window != null && window.spawnNumber <= spawnNumber) {
            window.takeOut();
        }
    }

    private void add(Entry entry) {
        entry.cellEntries.add(entry);
        marks.addLast(entry);
    }

    static int cell(double coordinate) {
        return Math.floorDiv((int) Math.floor(coordinate), CELL_BLOCKS);
    }

    private abstract static class Mark {
        final long timeCount;
        boolean done;

        Mark(long timeCount) {
            this.timeCount = timeCount;
        }

        /** Takes the mark out of every index, with nothing reported. */
        abstract void takeOut();

        abstract void expire();
    }

    private abstract class Entry extends Mark {
        final ItemFacts facts;
        final Object key;
        final long sequence = ItemMarks.this.sequence++;
        private final long cellKey;
        private final Map<Long, List<Entry>> dimensionCells;
        private final List<Entry> cellEntries;

        Entry(ItemFacts facts, Object key, long timeCount) {
            super(timeCount);
            this.facts = facts;
            this.key = key;
            cellKey = RegionMath.chunkAsLong(cell(facts.x()), cell(facts.z()));
            dimensionCells = cells.computeIfAbsent(facts.dimension(), absentDimension -> new HashMap<>());
            cellEntries = dimensionCells.computeIfAbsent(cellKey, absentCell -> new ArrayList<>());
        }

        boolean offeredTo(int risingId, Object risingKey, ItemFacts rising, long nowCount) {
            return CountedGameTime.live(timeCount, nowCount) && risingKey.equals(key)
                    && Math.abs(facts.x() - rising.x()) <= SIDEWAYS_REACH
                    && Math.abs(facts.z() - rising.z()) <= SIDEWAYS_REACH
                    && Math.abs(facts.y() - rising.y()) <= VERTICAL_REACH && !isRecord(risingId);
        }

        boolean isRecord(int id) {
            return false;
        }

        @Override
        void takeOut() {
            done = true;
            cellEntries.remove(this);
            if (cellEntries.isEmpty()) {
                dimensionCells.remove(cellKey);
            }
        }

        @Override
        void expire() {
            takeOut();
        }

        void useUp() {
            takeOut();
        }
    }

    private final class Candidate extends Entry {
        final int id;
        final long spawnNumber;
        final UUID uuid;

        Candidate(int id, long spawnNumber, UUID uuid, ItemFacts facts, Object key, long timeCount) {
            super(facts, key, timeCount);
            this.id = id;
            this.spawnNumber = spawnNumber;
            this.uuid = uuid;
        }

        @Override
        boolean isRecord(int risingId) {
            return id == risingId;
        }

        @Override
        void takeOut() {
            super.takeOut();
            candidates.remove(id);
        }

        @Override
        void expire() {
            takeOut();
            outcomes.unused(id, spawnNumber);
        }

        @Override
        void useUp() {
            takeOut();
            outcomes.absorbed(id, spawnNumber, uuid);
        }
    }

    private final class HopperEntry extends Entry {
        HopperEntry(ItemFacts facts, Object key, long timeCount) {
            super(facts, key, timeCount);
        }
    }

    private final class Window extends Mark {
        final int id;
        final long spawnNumber;
        final Object key;
        final int count;

        Window(int id, long spawnNumber, Object key, int count, long timeCount) {
            super(timeCount);
            this.id = id;
            this.spawnNumber = spawnNumber;
            this.key = key;
            this.count = count;
        }

        @Override
        void takeOut() {
            windows.remove(id);
        }

        @Override
        void expire() {
            if (windows.remove(id, this)) {
                outcomes.restore(id, spawnNumber, key, count);
            }
        }
    }
}
