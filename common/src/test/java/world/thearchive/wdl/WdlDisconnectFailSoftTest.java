// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class WdlDisconnectFailSoftTest {
    @Test
    void aThrowingConsumerDoesNotStopTheLeave() {
        assertDoesNotThrow(() -> Wdl.onDisconnectFailSoft(() -> {
            throw new IllegalStateException("x");
        }));
    }

    @Test
    void aConsumerRuns() {
        boolean[] ran = { false };
        Wdl.onDisconnectFailSoft(() -> ran[0] = true);
        assertTrue(ran[0]);
    }
}
