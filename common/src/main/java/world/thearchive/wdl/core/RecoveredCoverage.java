// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntMaps;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import java.util.Collections;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The block keys are a primitive {@code LongSet} so {@link OutlineClassifier}'s {@link #contains} test neither boxes
 * nor allocates.
 */
public final class RecoveredCoverage {
    /** No prior-session coverage. */
    public static final RecoveredCoverage EMPTY = new RecoveredCoverage(LongSets.EMPTY_SET);

    /**
     * No per-position coverage but the shared player ender inventory was already saved by a prior download.
     */
    public static final RecoveredCoverage ENDER_ONLY = new RecoveredCoverage(LongSets.EMPTY_SET, Long2IntMaps.EMPTY_MAP,
            Collections.emptySet(), true);

    private final LongSet blockKeys;
    private final Long2IntMap bookshelfSavedSlots;
    private final Set<UUID> entityIds;
    private final boolean enderRecovered;
    private final Long2ObjectMap<String> blockTypes;

    public RecoveredCoverage(LongSet blockKeys) {
        this(blockKeys, Long2IntMaps.EMPTY_MAP, Collections.emptySet(), false);
    }

    public RecoveredCoverage(LongSet blockKeys, Long2IntMap bookshelfSavedSlots, Set<UUID> entityIds,
            boolean enderRecovered) {
        this(blockKeys, bookshelfSavedSlots, entityIds, enderRecovered, Long2ObjectMaps.emptyMap());
    }

    public RecoveredCoverage(LongSet blockKeys, Long2IntMap bookshelfSavedSlots, Set<UUID> entityIds,
            boolean enderRecovered, Long2ObjectMap<String> blockTypes) {
        this.blockKeys = LongSets.unmodifiable(blockKeys);
        this.bookshelfSavedSlots = Long2IntMaps.unmodifiable(bookshelfSavedSlots);
        this.entityIds = Collections.unmodifiableSet(entityIds);
        this.enderRecovered = enderRecovered;
        this.blockTypes = Long2ObjectMaps.unmodifiable(blockTypes);
    }

    public boolean contains(long blockKey) {
        return blockKeys.contains(blockKey);
    }

    public boolean containsEntity(UUID entityId) {
        return entityIds.contains(entityId);
    }

    public int bookshelfSavedSlots(long posKey) {
        return bookshelfSavedSlots.get(posKey);
    }

    public boolean enderRecovered() {
        return enderRecovered;
    }

    @Nullable
    String savedBlockType(long posKey) {
        return blockTypes.get(posKey);
    }
}
