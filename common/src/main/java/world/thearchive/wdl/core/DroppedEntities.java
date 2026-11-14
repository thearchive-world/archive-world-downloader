// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * The UUIDs of dropped entities, at most its capacity of them: adding beyond it forgets the entry added longest ago. It
 * is read and written on one thread.
 */
public final class DroppedEntities {
    static final int CAPACITY = 100_000;

    private final int capacity;
    private final Set<UUID> entries = new LinkedHashSet<>();

    public DroppedEntities() {
        this(CAPACITY);
    }

    DroppedEntities(int capacity) {
        this.capacity = capacity;
    }

    public void add(UUID uuid) {
        if (entries.contains(uuid)) {
            return;
        }
        if (entries.size() >= capacity) {
            Iterator<UUID> oldest = entries.iterator();
            oldest.next();
            oldest.remove();
        }
        entries.add(uuid);
    }

    void remove(UUID uuid) {
        entries.remove(uuid);
    }

    public boolean contains(UUID uuid) {
        return entries.contains(uuid);
    }

    int size() {
        return entries.size();
    }
}
