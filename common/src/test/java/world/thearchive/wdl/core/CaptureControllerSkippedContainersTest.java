// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

class CaptureControllerSkippedContainersTest {
    private static final long CHEST = 100L;

    private static class PlainSession implements CaptureController.Session {
        @Override
        public void captureTick() {}

        @Override
        public void finish() {}

        @Override
        public boolean isSaveComplete() {
            return false;
        }

        @Override
        public CaptureCounts counts() {
            return CaptureCounts.EMPTY;
        }

        @Override
        public CapturedContainers capturedContainers() {
            return CapturedContainers.EMPTY;
        }

        @Override
        public RecoveredCoverage recoveredCoverage() {
            return RecoveredCoverage.EMPTY;
        }

        @Override
        public CaptureToggles latchedToggles() {
            return CaptureToggles.from(WdlConfig.DEFAULTS);
        }

        @Override
        public SaveStage saveStage() {
            return SaveStage.NONE;
        }

        @Override
        public float saveProgress() {
            return 0.0f;
        }
    }

    private static final class MarkingSession extends PlainSession {
        final SkippedContainers marks = readyChestMarks();

        @Override
        public SkippedContainers skippedContainers() {
            return marks;
        }
    }

    @Test
    void skippedContainersAreTheSessionsWhileRecording() {
        CaptureController controller = new CaptureController();
        MarkingSession session = new MarkingSession();

        controller.start(() -> session);

        assertSame(session.marks, controller.skippedContainers());
    }

    @Test
    void skippedContainersAreEmptyWhenNotRecording() {
        CaptureController controller = new CaptureController();
        MarkingSession session = new MarkingSession();
        controller.start(() -> session);

        controller.stop();

        assertEquals(CaptureState.SAVING, controller.state(), "the session is still held while it saves");
        SkippedContainers marks = controller.skippedContainers();
        assertNotSame(session.marks, marks);
        assertFalse(marks.readyBlock(new long[] { CHEST }));
    }

    @Test
    void aSessionWithoutItsOwnMarksGivesAnEmptySet() {
        SkippedContainers marks = new PlainSession().skippedContainers();

        assertNotNull(marks);
        assertFalse(marks.readyBlock(new long[] { CHEST }));
    }

    private static SkippedContainers readyChestMarks() {
        SkippedContainers marks = new SkippedContainers(400L);
        marks.recordBlock(new long[] { CHEST });
        marks.promote(401L, 0L);
        return marks;
    }
}
