// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;

/**
 * The entity ids of the players in view, with the downloader's own id held apart from a {@link #login} to the next. Its
 * creator fills it once before handing it over; from then on it is read and written on one thread.
 */
public final class PlayerEntityIds {
    private final IntOpenHashSet ids = new IntOpenHashSet();
    private boolean hasDownloader;
    private int downloaderId;

    /** Forgets every id, then holds {@code downloaderId} as the downloader's. */
    public void login(int downloaderId) {
        ids.clear();
        this.downloaderId = downloaderId;
        hasDownloader = true;
    }

    /** Forgets every id but the downloader's. */
    public void respawn() {
        ids.clear();
    }

    public void add(int id) {
        ids.add(id);
    }

    /** Forgets {@code id}, unless it is the downloader's. */
    public void remove(int id) {
        ids.remove(id);
    }

    public boolean contains(int id) {
        return (hasDownloader && id == downloaderId) || ids.contains(id);
    }
}
