// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import org.junit.jupiter.api.Test;

import world.thearchive.wdl.testsupport.Accepts;
import world.thearchive.wdl.testsupport.LogCapture;

class ContentsMarkerTest {
    @Test
    void aMarkerWhoseReadsThrowEscapesNothing() {
        assertEscapesNothing(LinkageError.class, () -> {
            throw new LinkageError("the open menu could not be read");
        });
        assertEscapesNothing(IllegalStateException.class, () -> {
            throw new IllegalStateException("the open menu could not be read");
        });
    }

    private static void assertEscapesNothing(Class<? extends Throwable> failure, ContentsSignal.Reads reads) {
        Accepts accepts = new Accepts(true);
        ContentsMarker marker = new ContentsMarker(new ContentsSignal(reads), accepts, 7);

        try (LogCapture log = LogCapture.attach(ContentsMarker.class.getName())) {
            assertDoesNotThrow(marker::run, "a marker never fails the client's packet handling");

            assertEquals(1, accepts.calls(), "the connection accepted, so the open menu was read");
            assertEquals(1, log.count(), "the failure is logged once");
            assertInstanceOf(failure, log.thrown(0));
        }
    }
}
