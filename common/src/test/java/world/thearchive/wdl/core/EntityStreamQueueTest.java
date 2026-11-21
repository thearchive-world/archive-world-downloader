// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class EntityStreamQueueTest {
    @Test
    void eventsComeOutInTheOrderTheyWentIn() {
        EntityStreamQueue queue = new EntityStreamQueue();
        EntityStreamEvent first = EntityStreamEvent.spawned(1, 1L, new UUID(0L, 1L));
        EntityStreamEvent second = EntityStreamEvent.spawned(2, 2L, new UUID(0L, 2L));
        queue.append(first);
        queue.append(second);
        assertSame(first, queue.poll());
        assertSame(second, queue.poll());
        assertNull(queue.poll());
    }

    @Test
    void peekLeavesTheHeadInPlace() {
        EntityStreamQueue queue = new EntityStreamQueue();
        assertNull(queue.peek());
        EntityStreamEvent first = EntityStreamEvent.spawned(1, 1L, new UUID(0L, 1L));
        queue.append(first);
        queue.append(EntityStreamEvent.spawned(2, 2L, new UUID(0L, 2L)));
        assertSame(first, queue.peek());
        assertSame(first, queue.peek());
        assertSame(first, queue.poll());
    }
}
