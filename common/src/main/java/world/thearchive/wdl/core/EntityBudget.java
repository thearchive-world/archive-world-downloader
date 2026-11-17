// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

/**
 * What the download's held entity records may take in memory, estimated from their counts and fixed weights, never
 * measured. A removal takes a record out only when the rules judge it a drop (a removal alone does not tell a death
 * from an entity leaving view), and a player standing still drains nothing, so a server minting new ids without end
 * would otherwise grow the held set without bound.
 */
public final class EntityBudget {
    /** The estimated weight of one held record, its per-UUID count entry included. */
    private static final long HELD_RECORD_BYTES = 1_024L;

    /** The estimated weight of one stored copy, its per-UUID count entry and the store's map entries included. */
    private static final long STORED_COPY_BYTES = 640L;

    private static final int HEAP_SHARE = 8;

    private final long budgetBytes;

    private EntityBudget(long budgetBytes) {
        this.budgetBytes = budgetBytes;
    }

    public static EntityBudget ofMaxHeap(long maxHeapBytes) {
        return new EntityBudget(maxHeapBytes / HEAP_SHARE);
    }

    public static EntityBudget ofBytes(long budgetBytes) {
        return new EntityBudget(budgetBytes);
    }

    public long budgetBytes() {
        return budgetBytes;
    }

    public long estimateBytes(int heldRecords, int storedCopies) {
        return heldRecords * HELD_RECORD_BYTES + storedCopies * STORED_COPY_BYTES;
    }

    public boolean reached(int heldRecords, int storedCopies) {
        return estimateBytes(heldRecords, storedCopies) >= budgetBytes;
    }
}
