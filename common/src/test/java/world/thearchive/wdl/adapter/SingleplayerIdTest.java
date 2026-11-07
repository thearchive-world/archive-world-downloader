// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.mojang.authlib.GameProfile;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SingleplayerIdTest {
    private static final UUID ID = UUID.fromString("0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0");

    @Test
    void aMatchingNameGivesTheProfileId() {
        assertEquals(ID, SingleplayerId.of(new GameProfile(ID, "Steve"), "Steve"));
    }

    @Test
    void aNameDifferingOnlyInCaseGivesTheProfileId() {
        assertEquals(ID, SingleplayerId.of(new GameProfile(ID, "Steve"), "steve"));
    }

    @Test
    void aMismatchedNameGivesTheOfflineIdForTheLoginName() {
        assertEquals(
                UUID.nameUUIDFromBytes("OfflinePlayer:Alex".getBytes(StandardCharsets.UTF_8)),
                SingleplayerId.of(new GameProfile(ID, "Steve"), "Alex"));
    }
}
