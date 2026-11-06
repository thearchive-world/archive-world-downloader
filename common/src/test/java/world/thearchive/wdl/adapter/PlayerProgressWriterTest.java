// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlayerProgressWriterTest {
    private static final UUID UUID_A = UUID.fromString("11111111-2222-3333-4444-555555555555");

    private static final UUID UUID_B = UUID.fromString("66666666-7777-8888-9999-000000000000");

    private static List<String> listing(Path dir) {
        List<String> names = new ArrayList<>();
        File[] files = dir.toFile().listFiles();
        if (files != null) {
            for (File file : files) {
                names.add(file.getName());
            }
        }
        Collections.sort(names);
        return names;
    }

    private static byte[] readAll(Path file) {
        try {
            return Files.readAllBytes(file);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void writesBothFilesUnderTheSaveRoot(@TempDir Path saveRoot) {
        byte[] advancements = "{\"DataVersion\":1}".getBytes();
        byte[] stats = "{\"stats\":{},\"DataVersion\":1}".getBytes();
        PlayerProgressWriter.write(saveRoot, new CapturedProgress(UUID_A, UUID_A, advancements, stats));

        assertArrayEquals(advancements,
                readAll(saveRoot.resolve("players").resolve("advancements").resolve(UUID_A + ".json")));
        assertArrayEquals(stats, readAll(saveRoot.resolve("players").resolve("stats").resolve(UUID_A + ".json")));
    }

    @Test
    void aNullBlobSkipsThatFile(@TempDir Path saveRoot) {
        PlayerProgressWriter.write(saveRoot, new CapturedProgress(UUID_A, UUID_A, "{}".getBytes(), null));
        assertTrue(Files.isRegularFile(saveRoot.resolve("players").resolve("advancements").resolve(UUID_A + ".json")));
        assertFalse(Files.exists(saveRoot.resolve("players").resolve("stats").resolve(UUID_A + ".json")),
                "a null stats blob writes no stats file");
    }

    @Test
    void aNullProgressIsNoop(@TempDir Path saveRoot) {
        PlayerProgressWriter.write(saveRoot, null);
        assertFalse(Files.exists(saveRoot.resolve("players").resolve("advancements")));
        assertFalse(Files.exists(saveRoot.resolve("players").resolve("stats")));
    }

    @Test
    void anIoFailureOnOneSurfaceDoesNotThrowNorBlockTheOther(@TempDir Path saveRoot) throws Exception {
        // Pre-create the stats directory path AS A FILE so createDirectories/write throws for stats only.
        Files.createDirectories(saveRoot.resolve("players"));
        Files.createFile(saveRoot.resolve("players").resolve("stats"));

        PlayerProgressWriter.write(saveRoot, new CapturedProgress(UUID_A, UUID_A, "{}".getBytes(), "{}".getBytes()));

        assertTrue(Files.isRegularFile(saveRoot.resolve("players").resolve("advancements").resolve(UUID_A + ".json")),
                "fail-soft: the advancements surface still landed despite the stats IO failure");
    }

    @Test
    void aFailedRewriteLeavesThePriorArchivedFileIntact(@TempDir Path saveRoot) throws Exception {
        byte[] prior = "{\"stats\":{\"kept\":1},\"DataVersion\":1}".getBytes();
        PlayerProgressWriter.write(saveRoot, new CapturedProgress(UUID_A, UUID_A, null, prior));
        Path stats = saveRoot.resolve("players").resolve("stats").resolve(UUID_A + ".json");
        // A directory where the staged sibling belongs: only the staged route fails here, so this is what
        // separates it from a direct write.
        Files.createDirectory(saveRoot.resolve("players").resolve("stats").resolve(UUID_A + ".json.tmp"));

        PlayerProgressWriter.write(saveRoot, new CapturedProgress(UUID_A, UUID_A, null, "{}".getBytes()));

        assertArrayEquals(prior, readAll(stats),
                "a failed rewrite leaves the progress file a resume found on disk readable");
    }

    @Test
    void twoIdsWriteIdenticalCopiesInEachFolder(@TempDir Path saveRoot) {
        byte[] advancements = "{\"DataVersion\":1}".getBytes();
        byte[] stats = "{\"stats\":{},\"DataVersion\":1}".getBytes();
        PlayerProgressWriter.write(saveRoot, new CapturedProgress(UUID_A, UUID_B, advancements, stats));

        Path advancementsDir = saveRoot.resolve("players").resolve("advancements");
        Path statsDir = saveRoot.resolve("players").resolve("stats");
        List<String> expected = Arrays.asList(UUID_A + ".json", UUID_B + ".json");
        assertEquals(expected, listing(advancementsDir));
        assertEquals(expected, listing(statsDir));
        assertArrayEquals(advancements, readAll(advancementsDir.resolve(UUID_A + ".json")));
        assertArrayEquals(advancements, readAll(advancementsDir.resolve(UUID_B + ".json")));
        assertArrayEquals(stats, readAll(statsDir.resolve(UUID_A + ".json")));
        assertArrayEquals(stats, readAll(statsDir.resolve(UUID_B + ".json")));
    }

    @Test
    void aFailedServerCopyStillWritesTheAccountCopy(@TempDir Path saveRoot) throws Exception {
        Path statsDir = saveRoot.resolve("players").resolve("stats");
        Files.createDirectories(statsDir.resolve(UUID_A + ".json.tmp"));

        assertDoesNotThrow(() -> PlayerProgressWriter.write(
                saveRoot, new CapturedProgress(UUID_A, UUID_B, "{}".getBytes(), "{}".getBytes())));

        assertTrue(Files.isRegularFile(statsDir.resolve(UUID_B + ".json")));
        assertTrue(Files.isRegularFile(saveRoot.resolve("players").resolve("advancements").resolve(UUID_A + ".json")));
        assertTrue(Files.isRegularFile(saveRoot.resolve("players").resolve("advancements").resolve(UUID_B + ".json")));
    }

    @Test
    void aFailedAccountCopyStillWritesTheServerCopy(@TempDir Path saveRoot) throws Exception {
        Path statsDir = saveRoot.resolve("players").resolve("stats");
        Files.createDirectories(statsDir.resolve(UUID_B + ".json.tmp"));

        assertDoesNotThrow(() -> PlayerProgressWriter.write(
                saveRoot, new CapturedProgress(UUID_A, UUID_B, "{}".getBytes(), "{}".getBytes())));

        assertTrue(Files.isRegularFile(statsDir.resolve(UUID_A + ".json")));
        assertTrue(Files.isRegularFile(saveRoot.resolve("players").resolve("advancements").resolve(UUID_A + ".json")));
        assertTrue(Files.isRegularFile(saveRoot.resolve("players").resolve("advancements").resolve(UUID_B + ".json")));
    }

    @Test
    void aNullBlobSkipsThatFileUnderBothIds(@TempDir Path saveRoot) {
        PlayerProgressWriter.write(saveRoot, new CapturedProgress(UUID_A, UUID_B, "{}".getBytes(), null));

        assertTrue(Files.isRegularFile(saveRoot.resolve("players").resolve("advancements").resolve(UUID_A + ".json")));
        assertTrue(Files.isRegularFile(saveRoot.resolve("players").resolve("advancements").resolve(UUID_B + ".json")));
        assertFalse(Files.exists(saveRoot.resolve("players").resolve("stats")),
                "a null stats blob writes no stats file");
    }
}
