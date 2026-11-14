// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class EntityStreamEventTest {
    private static final UUID ID = new UUID(1L, 2L);

    @Test
    void aSpawnCarriesItsIdentityAndNothingTheStreamShowedLater() {
        EntityStreamEvent event = EntityStreamEvent.spawned(7, 3L, ID);
        assertEquals(EntityStreamEvent.Type.SPAWNED, event.type());
        assertEquals(7, event.id());
        assertEquals(3L, event.spawnNumber());
        assertEquals(ID, event.uuid());
        assertFalse(event.endSignal());
        assertFalse(event.burstSignal());
        assertTrue(Float.isNaN(event.health()));
    }

    @Test
    void aRemovalCarriesWhatTheStreamShowed() {
        EntityStreamEvent event = EntityStreamEvent.removed(8, 4L, ID, true, false, 0.0f);
        assertEquals(EntityStreamEvent.Type.REMOVED, event.type());
        assertEquals(8, event.id());
        assertEquals(4L, event.spawnNumber());
        assertEquals(ID, event.uuid());
        assertTrue(event.endSignal());
        assertFalse(event.burstSignal());
        assertEquals(0.0f, event.health());
        assertTrue(EntityStreamEvent.removed(8, 4L, ID, false, true, 2.5f).burstSignal());
        assertEquals(2.5f, EntityStreamEvent.removed(8, 4L, ID, false, true, 2.5f).health());
    }
}
