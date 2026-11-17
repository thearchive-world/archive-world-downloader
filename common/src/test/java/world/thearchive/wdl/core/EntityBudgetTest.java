// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class EntityBudgetTest {
    @Test
    void theBudgetIsAnEighthOfTheMaximumHeap() {
        assertEquals(256L * 1024 * 1024, EntityBudget.ofMaxHeap(2048L * 1024 * 1024).budgetBytes());
        assertEquals(1024L * 1024 * 1024, EntityBudget.ofMaxHeap(8192L * 1024 * 1024).budgetBytes());
        assertEquals(Long.MAX_VALUE / 8, EntityBudget.ofMaxHeap(Long.MAX_VALUE).budgetBytes());
    }

    @Test
    void theEstimateWeighsHeldRecordsAndStoredCopiesApart() {
        EntityBudget budget = EntityBudget.ofBytes(1L);
        assertEquals(0L, budget.estimateBytes(0, 0));
        assertEquals(1_024L, budget.estimateBytes(1, 0));
        assertEquals(640L, budget.estimateBytes(0, 1));
        assertEquals(3 * 1_024L + 5 * 640L, budget.estimateBytes(3, 5));
    }

    @Test
    void theEstimateDoesNotOverflowAtTheLargestCounts() {
        EntityBudget budget = EntityBudget.ofBytes(1L);
        assertEquals(Integer.MAX_VALUE * 1_024L + Integer.MAX_VALUE * 640L,
                budget.estimateBytes(Integer.MAX_VALUE, Integer.MAX_VALUE));
    }

    @Test
    void theBudgetIsReachedExactlyAtItsSize() {
        EntityBudget budget = EntityBudget.ofBytes(1_024L + 640L);
        assertFalse(budget.reached(1, 0));
        assertFalse(budget.reached(0, 2));
        assertTrue(budget.reached(1, 1));
        assertTrue(budget.reached(2, 0));
    }
}
