// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

/**
 * Counts the server's time packets that are far enough apart in game time to measure a mark against. The first time
 * packet counts. A later one whose game time is below the previous packet's, or more than {@link #JUMP_TICKS} above it,
 * ends every mark by adding {@link #LIVE_COUNTS} to the count and becomes the base without counting itself; any other
 * counts when its game time is at least {@link #MIN_TICKS_APART} past the base, the last packet that counted or ended
 * every mark. The counter is read and written on one thread.
 */
public final class CountedGameTime {
    static final long MIN_TICKS_APART = 20L;
    static final long JUMP_TICKS = 200L;
    static final long LIVE_COUNTS = 2L;

    private long count;
    private long base;
    private long previous;

    public void time(long gameTime) {
        if (count == 0L) {
            count = 1L;
            base = gameTime;
        } else if (gameTime < previous || gameTime - previous > JUMP_TICKS) {
            count += LIVE_COUNTS;
            base = gameTime;
        } else if (gameTime - base >= MIN_TICKS_APART) {
            count++;
            base = gameTime;
        }
        previous = gameTime;
    }

    public long count() {
        return count;
    }

    /**
     * Whether the mark that holds {@code markCount} is still live: the count has risen by less than
     * {@link #LIVE_COUNTS} since it was made.
     */
    public boolean live(long markCount) {
        return live(markCount, count);
    }

    /** Whether the mark that holds {@code markCount} is still live when the count is {@code nowCount}. */
    public static boolean live(long markCount, long nowCount) {
        return nowCount - markCount < LIVE_COUNTS;
    }
}
