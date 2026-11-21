// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import org.jspecify.annotations.Nullable;

/**
 * What the stream knew of an item record when an event was built: its dimension, its last known position, its item key
 * ({@code null} when no stack was seen) and its stored server count ({@link ItemCounts#UNKNOWN} when not known). Two
 * keys are equal exactly when the merge rule takes the two stacks for the same item. It is immutable, so it may be
 * built on one thread and read on another.
 */
public final class ItemFacts {
    private final String dimension;
    private final double x;
    private final double y;
    private final double z;
    private final @Nullable Object key;
    private final int count;

    public ItemFacts(String dimension, double x, double y, double z, @Nullable Object key, int count) {
        this.dimension = dimension;
        this.x = x;
        this.y = y;
        this.z = z;
        this.key = key;
        this.count = count;
    }

    public String dimension() {
        return dimension;
    }

    public double x() {
        return x;
    }

    public double y() {
        return y;
    }

    public double z() {
        return z;
    }

    public @Nullable Object key() {
        return key;
    }

    public int count() {
        return count;
    }
}
