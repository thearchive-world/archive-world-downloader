// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import java.util.UUID;

/** The id the server gave the player and the id this client's own singleplayer gives the same account. */
public final class PlayerIds {
    private final UUID serverId;
    private final UUID singleplayerId;

    public PlayerIds(UUID serverId, UUID singleplayerId) {
        this.serverId = serverId;
        this.singleplayerId = singleplayerId;
    }

    public UUID serverId() {
        return serverId;
    }

    public UUID singleplayerId() {
        return singleplayerId;
    }

    public boolean differ() {
        return !serverId.equals(singleplayerId);
    }
}
