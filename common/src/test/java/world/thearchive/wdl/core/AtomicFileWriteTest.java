// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.logging.LogRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import world.thearchive.wdl.testsupport.JulCapture;

class AtomicFileWriteTest {
    @RegisterExtension
    final JulCapture warnings = JulCapture.of(AtomicFileWrite.class);

    @Test
    void writesTheBytesAndCreatesTheMissingParent(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("nested").resolve("target.bin");

        AtomicFileWrite.write(file, new byte[] { 1, 2, 3 });

        assertArrayEquals(new byte[] { 1, 2, 3 }, Files.readAllBytes(file));
    }

    @Test
    void leavesNoStagedSiblingBehindOnSuccess(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("target.bin");

        AtomicFileWrite.write(file, new byte[] { 1 });
        AtomicFileWrite.write(file, new byte[] { 2 });

        assertArrayEquals(new byte[] { 2 }, Files.readAllBytes(file));
        assertFalse(Files.exists(directory.resolve("target.bin.tmp")),
                "the staged sibling is moved onto the file, never left beside it");
    }

    @Test
    void aWriteThatFailsAtTheStagedFileLeavesThePreviousContents(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("target.bin");
        AtomicFileWrite.write(file, "kept".getBytes(StandardCharsets.UTF_8));
        // A directory where the staged sibling belongs, so the write fails before it can reach the target.
        Files.createDirectory(directory.resolve("target.bin.tmp"));

        assertThrows(IOException.class, () -> AtomicFileWrite.write(file, "lost".getBytes(StandardCharsets.UTF_8)));

        assertEquals("kept", new String(Files.readAllBytes(file), StandardCharsets.UTF_8),
                "a write that failed before the move never reached the file it was replacing");
    }

    @Test
    void anExhaustedMoveThrowsAfterTenAttemptsAndLeavesTheTargetUnchanged(@TempDir Path directory)
            throws IOException {
        Path target = directory.resolve("target.bin");
        Files.createDirectory(target);
        Files.write(target.resolve("held.bin"), new byte[] { 7 });

        IOException thrown = assertThrows(IOException.class, () -> AtomicFileWrite.write(target, new byte[] { 1 }));

        assertTrue(Files.isDirectory(target), "a move that never succeeded leaves the target as it was");
        assertArrayEquals(new byte[] { 7 }, Files.readAllBytes(target.resolve("held.bin")));
        List<LogRecord> attempts = warnings.drainAll("failed to move");
        assertEquals(10, attempts.size(), "every one of the ten attempts is tried and logged");
        for (LogRecord attempt : attempts) {
            assertNull(attempt.getThrown(), "each attempt is logged once, without a stack");
            assertTrue(attempt.getMessage().contains(thrown.getClass().getSimpleName()),
                    "each attempt's line names the exception it hit");
        }
    }
}
