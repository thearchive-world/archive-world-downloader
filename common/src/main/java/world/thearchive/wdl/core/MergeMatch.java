// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import java.util.Arrays;
import org.jspecify.annotations.Nullable;

/** Chooses which marked counts a stack's rise used up. */
public final class MergeMatch {
    private MergeMatch() {}

    /**
     * The indices into {@code counts}, in ascending order, of the set whose counts add up to exactly {@code rise} and
     * whose counts marked {@code fromHopper} add up to the most, ties going to the set whose lowest differing index is
     * lower; {@code null} when no set adds up. The rise is at least 1 and every count is above zero. The work is
     * bounded by the number of counts times the rise.
     */
    static int @Nullable [] choose(int rise, int[] counts, boolean[] fromHopper) {
        long total = 0L;
        for (int count : counts) {
            total += count;
        }
        if (rise > total) {
            return null;
        }
        int[] best = new int[rise + 1];
        Arrays.fill(best, -1);
        best[0] = 0;
        boolean[][] taken = new boolean[counts.length][rise + 1];
        for (int i = counts.length - 1; i >= 0; i--) {
            int count = counts[i];
            int hopperShare = fromHopper[i] ? count : 0;
            for (int sum = rise; sum >= count; sum--) {
                int rest = best[sum - count];
                if (rest >= 0 && rest + hopperShare >= best[sum]) {
                    best[sum] = rest + hopperShare;
                    taken[i][sum] = true;
                }
            }
        }
        if (best[rise] < 0) {
            return null;
        }
        int[] chosen = new int[counts.length];
        int size = 0;
        int sum = rise;
        for (int i = 0; i < counts.length; i++) {
            if (taken[i][sum]) {
                chosen[size++] = i;
                sum -= counts[i];
            }
        }
        return Arrays.copyOf(chosen, size);
    }
}
