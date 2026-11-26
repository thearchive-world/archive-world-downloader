// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import java.util.UUID;

/** A mob of a listed kind that the start read found in view, by its entity id and UUID. */
public final class SeededMob {
    private final int id;
    private final UUID uuid;

    public SeededMob(int id, UUID uuid) {
        this.id = id;
        this.uuid = uuid;
    }

    public int id() {
        return id;
    }

    public UUID uuid() {
        return uuid;
    }
}
