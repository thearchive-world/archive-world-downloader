// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

/**
 * The rules of an item's stored count: the last count the server sent for it, less what collectors that are not players
 * took since, and {@link #UNKNOWN} at zero or below.
 */
public final class ItemCounts {
    public static final int UNKNOWN = 0;
    /** The amount of a take that carries none. */
    public static final int NO_AMOUNT = -1;

    private ItemCounts() {}

    public static int fromServer(int count) {
        return Math.max(count, UNKNOWN);
    }

    /**
     * The stored count after a take of {@code amount} by a collector that is not a player: {@link #UNKNOWN} when the
     * stored count is unknown or the take carries no amount, and otherwise the stored count less the amount, unknown at
     * zero or below.
     */
    public static int afterTakeByOther(int stored, int amount) {
        if (stored == UNKNOWN || amount == NO_AMOUNT) {
            return UNKNOWN;
        }
        return Math.max(stored - amount, UNKNOWN);
    }

    /** Whether a take of {@code amount} agrees with {@code stored}, which it does whenever either side is unknown. */
    public static boolean takeMatches(int stored, int amount) {
        return stored == UNKNOWN || amount == NO_AMOUNT || stored == amount;
    }
}
