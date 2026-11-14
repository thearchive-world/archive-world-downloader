// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class DroppedEntitiesTest {
    private static final UUID A = new UUID(0L, 1L);
    private static final UUID B = new UUID(0L, 2L);
    private static final UUID C = new UUID(0L, 3L);

    @Test
    void anAddedUuidIsHeldUntilItIsRemoved() {
        DroppedEntities dropped = new DroppedEntities();
        assertFalse(dropped.contains(A));
        dropped.add(A);
        assertTrue(dropped.contains(A));
        assertEquals(1, dropped.size());
        dropped.remove(A);
        assertFalse(dropped.contains(A));
        assertEquals(0, dropped.size());
    }

    @Test
    void addingTwiceHoldsOneEntry() {
        DroppedEntities dropped = new DroppedEntities();
        dropped.add(A);
        dropped.add(A);
        assertEquals(1, dropped.size());
    }

    @Test
    void atCapacityTheEntryAddedLongestAgoIsForgotten() {
        DroppedEntities dropped = new DroppedEntities(2);
        dropped.add(A);
        dropped.add(B);
        assertTrue(dropped.contains(A));
        dropped.add(C);
        assertFalse(dropped.contains(A));
        assertTrue(dropped.contains(B));
        assertTrue(dropped.contains(C));
        assertEquals(2, dropped.size());
    }

    @Test
    void addingAtCapacityWhatIsHeldForgetsNothing() {
        DroppedEntities dropped = new DroppedEntities(2);
        dropped.add(A);
        dropped.add(B);
        dropped.add(A);
        assertTrue(dropped.contains(A));
        assertTrue(dropped.contains(B));
        assertEquals(2, dropped.size());
        dropped.add(C);
        assertFalse(dropped.contains(A));
        assertTrue(dropped.contains(B));
        assertTrue(dropped.contains(C));
    }

    @Test
    void theDefaultCapacityIsTheDocumentedOne() {
        assertEquals(100_000, DroppedEntities.CAPACITY);
        DroppedEntities dropped = new DroppedEntities();
        for (int i = 0; i <= DroppedEntities.CAPACITY; i++) {
            dropped.add(new UUID(7L, i));
        }
        assertEquals(DroppedEntities.CAPACITY, dropped.size());
        assertFalse(dropped.contains(new UUID(7L, 0L)));
        assertTrue(dropped.contains(new UUID(7L, 1L)));
    }
}
