// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.client.User;
import org.junit.jupiter.api.Test;

class SingleplayerIdTest {
    private static User userWithId(String id) {
        return new User("Steve", id, "token", Optional.empty(), Optional.empty(), User.Type.MOJANG);
    }

    @Test
    void aParsableAccountIdIsUsedAsIs() {
        UUID expected = UUID.fromString("0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0");

        assertEquals(expected, SingleplayerId.of(userWithId("0f1e2d3c4b5a69788796a5b4c3d2e1f0")));
    }

    @Test
    void anUnparsableAccountIdFallsBackToTheNameDerivedId() {
        UUID expected = UUID.nameUUIDFromBytes("OfflinePlayer:Steve".getBytes(StandardCharsets.UTF_8));

        assertEquals(expected, SingleplayerId.of(userWithId("not-a-uuid")));
    }
}
