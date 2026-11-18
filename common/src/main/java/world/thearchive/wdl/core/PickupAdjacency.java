// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

/**
 * Whether the last packet reported through {@link #take} or {@link #other} was a player's take, and of which entity. It
 * is read and written on one thread.
 */
public final class PickupAdjacency {
    private boolean takenByPlayer;
    private int takenId;

    /** The current packet is a take of {@code collectedId}, by a player when {@code byPlayer}. */
    public void take(int collectedId, boolean byPlayer) {
        takenId = collectedId;
        takenByPlayer = byPlayer;
    }

    /** The current packet is not a take, so no take is right before the next packet. */
    public void other() {
        takenByPlayer = false;
    }

    public boolean takenRightBefore(int id) {
        return takenByPlayer && takenId == id;
    }
}
