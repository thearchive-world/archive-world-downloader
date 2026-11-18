// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PlayerEntityIdsTest {
    private final PlayerEntityIds players = new PlayerEntityIds();

    @Test
    void aNewSetHoldsNoId() {
        assertFalse(players.contains(0));
        assertFalse(players.contains(5));
    }

    @Test
    void aLoginHoldsTheDownloaderAndForgetsTheRest() {
        players.add(5);
        players.login(9);
        assertTrue(players.contains(9));
        assertFalse(players.contains(5));
    }

    @Test
    void aRespawnForgetsEveryIdButTheDownloaders() {
        players.login(9);
        players.add(5);
        assertTrue(players.contains(5));
        players.respawn();
        assertTrue(players.contains(9));
        assertFalse(players.contains(5));
    }

    @Test
    void aRemovedIdIsForgotten() {
        players.add(5);
        assertTrue(players.contains(5));
        players.remove(5);
        assertFalse(players.contains(5));
    }

    @Test
    void theDownloadersIdIsNeverRemoved() {
        players.login(9);
        players.remove(9);
        assertTrue(players.contains(9));
    }

    @Test
    void aSecondLoginReplacesTheDownloader() {
        players.login(9);
        players.login(4);
        players.add(9);
        players.remove(9);
        assertFalse(players.contains(9));
        assertTrue(players.contains(4));
    }

    @Test
    void idZeroIsAnId() {
        players.login(0);
        assertTrue(players.contains(0));
    }
}
