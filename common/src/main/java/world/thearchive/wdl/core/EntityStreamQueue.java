// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.jspecify.annotations.Nullable;

/** An unbounded first-in first-out queue of stream events, appended to from more than one thread and polled by one. */
public final class EntityStreamQueue {
    private final Queue<EntityStreamEvent> events = new ConcurrentLinkedQueue<>();

    public void append(EntityStreamEvent event) {
        events.add(event);
    }

    @Nullable
    EntityStreamEvent poll() {
        return events.poll();
    }

    @Nullable
    EntityStreamEvent peek() {
        return events.peek();
    }
}
