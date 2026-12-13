// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MapManifestTest {
    private static final String HASH_P = "00000000000000000000000000000000000000000000000000000000000000aa";
    private static final String HASH_Q = "00000000000000000000000000000000000000000000000000000000000000bb";

    @Test
    void anEmptyManifestStartsAtIdZero() {
        MapManifest manifest = MapManifest.empty();
        assertEquals(0, manifest.nextArchiveId());
        assertEquals(-1, manifest.highestAssignedId(), "no id assigned yet");
        assertEquals(0, manifest.size());
    }

    @Test
    void raisingTheCounterMovesItUpOnlyAndIssuesTheNextIdAboveTheFloor() {
        MapManifest seeded = MapManifest.empty();
        seeded.raiseCounterAbove(7);
        assertEquals(7, seeded.highestAssignedId(),
                "the floor reads as assigned, so the idcounts this manifest finalizes still covers map_7.dat");
        assertEquals(8, seeded.lookupOrInsert(HASH_P), "and the first id it hands out clears every used id");

        seeded.raiseCounterAbove(3);
        assertEquals(9, seeded.lookupOrInsert(HASH_Q), "a floor the counter already clears moves it nowhere");

        MapManifest unseeded = MapManifest.empty();
        unseeded.raiseCounterAbove(-1);
        assertEquals(0, unseeded.nextArchiveId(), "and no used id at all leaves the counter where empty() put it");
    }

    @Test
    void lookupOrInsertAssignsSequentialIdsAndDeduplicates() {
        MapManifest manifest = MapManifest.empty();
        assertEquals(0, manifest.lookupOrInsert(HASH_P));
        assertEquals(1, manifest.lookupOrInsert(HASH_Q));
        assertEquals(0, manifest.lookupOrInsert(HASH_P), "a re-seen hash keeps its stable id (idempotent)");
        assertEquals(2, manifest.nextArchiveId());
        assertEquals(1, manifest.highestAssignedId());
        assertEquals(2, manifest.size());
    }

    @Test
    void anImagelessIdNeverAliasesAnImagedId() {
        MapManifest manifest = MapManifest.empty();
        int imaged = manifest.lookupOrInsert(HASH_P);
        int imageless = manifest.allocateImageless();
        int imagedAgain = manifest.lookupOrInsert(HASH_Q);
        assertNotEquals(imaged, imageless);
        assertNotEquals(imageless, imagedAgain);
        assertEquals(1, imageless);
        assertEquals(2, imagedAgain, "the shared counter advanced past the imageless id");
        assertEquals(2, manifest.size(), "the imageless allocation recorded no hash entry");
    }

    @Test
    void savedManifestRoundTripsTheTableAndCounter(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("wdl").resolve("map-ids");
        MapManifest written = MapManifest.empty();
        written.lookupOrInsert(HASH_P);
        written.lookupOrInsert(HASH_Q);
        written.allocateImageless();
        written.save(file);

        MapManifest read = MapManifest.load(file);
        assertEquals(0, read.lookupOrInsert(HASH_P), "P resolves to its stored id without a new allocation");
        assertEquals(1, read.lookupOrInsert(HASH_Q));
        assertEquals(3, read.nextArchiveId(), "the imageless allocation's counter high-water survives the round trip");
        assertEquals(2, read.size());
    }

    @Test
    void reSavingTheReResolvedManifestIsByteIdentical(@TempDir Path directory) throws IOException {
        Path fileA = directory.resolve("a").resolve("map-ids");
        Path fileB = directory.resolve("b").resolve("map-ids");
        MapManifest sessionA = MapManifest.empty();
        sessionA.lookupOrInsert(HASH_P);
        sessionA.lookupOrInsert(HASH_Q);
        sessionA.save(fileA);

        MapManifest sessionB = MapManifest.load(fileA);
        sessionB.lookupOrInsert(HASH_Q);
        sessionB.lookupOrInsert(HASH_P);
        sessionB.save(fileB);

        assertArrayEquals(Files.readAllBytes(fileA), Files.readAllBytes(fileB),
                "re-resolving the same content grows the id space by zero and writes identical bytes");
    }

    @Test
    void loadingAnAbsentFileGivesAnEmptyManifest(@TempDir Path directory) throws IOException {
        MapManifest manifest = MapManifest.load(directory.resolve("does-not-exist"));
        assertEquals(0, manifest.nextArchiveId());
        assertEquals(0, manifest.size());
    }

    @Test
    void aTornTrailingEntryIsSkipped(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("map-ids");
        MapManifest written = MapManifest.empty();
        written.lookupOrInsert(HASH_P);
        written.save(file);
        Files.write(file, ("\n" + HASH_Q + "\t").getBytes(StandardCharsets.UTF_8), StandardOpenOption.APPEND);

        MapManifest read = MapManifest.load(file);
        assertEquals(0, read.lookupOrInsert(HASH_P), "the good entry survives");
        assertEquals(1, read.lookupOrInsert(HASH_Q), "the torn entry was skipped, so Q is new here");
    }

    @Test
    void highestDataFileIdScansTheDataDirectory(@TempDir Path directory) throws IOException {
        Files.createDirectories(directory);
        Files.write(directory.resolve("map_3.dat"), new byte[0]);
        Files.write(directory.resolve("map_10.dat"), new byte[0]);
        Files.write(directory.resolve("idcounts.dat"), new byte[0]);
        assertEquals(10, MapManifest.highestDataFileId(directory));
        assertEquals(-1, MapManifest.highestDataFileId(directory.resolve("absent")));
    }

    @Test
    void highestDataFileIdScansThe26xNamespacedMapsSubfolder(@TempDir Path directory) throws IOException {
        Path maps = directory.resolve("maps");
        Files.createDirectories(maps);
        Files.write(maps.resolve("5.dat"), new byte[0]);
        Files.write(maps.resolve("12.dat"), new byte[0]);
        Files.write(maps.resolve("last_id.dat"), new byte[0]);
        assertEquals(12, MapManifest.highestDataFileId(directory));
    }

    @Test
    void theCrashFloorTakesTheHigherOfTheManifestAndTheOnDiskData(@TempDir Path directory) throws IOException {
        Path data = directory.resolve("data");
        Files.createDirectories(data);
        Path file = directory.resolve("wdl").resolve("map-ids");

        MapManifest stale = MapManifest.empty();
        stale.lookupOrInsert(HASH_P);
        stale.save(file);
        Files.write(data.resolve("map_7.dat"), new byte[0]);

        MapManifest resumed = MapManifest.load(file);
        resumed.raiseCounterAbove(MapManifest.highestDataFileId(data));
        assertEquals(8, resumed.allocateImageless(), "the next id clears every used on-disk id");
    }

    @Test
    void theCrashFloorKeepsTheManifestCounterWhenItLeadsTheOnDiskData(@TempDir Path directory) throws IOException {
        Path data = directory.resolve("data");
        Files.createDirectories(data);
        Path file = directory.resolve("wdl").resolve("map-ids");

        MapManifest manifest = MapManifest.empty();
        manifest.lookupOrInsert(HASH_P);
        manifest.allocateImageless();
        manifest.save(file);
        Files.write(data.resolve("map_0.dat"), new byte[0]);

        MapManifest resumed = MapManifest.load(file);
        resumed.raiseCounterAbove(MapManifest.highestDataFileId(data));
        assertEquals(2, resumed.allocateImageless(), "the manifest's counter protects the imageless id");
    }

    @Test
    void anEmptyFileGivesAnEmptyManifest(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("map-ids");
        Files.write(file, new byte[0]);
        MapManifest manifest = MapManifest.load(file);
        assertEquals(0, manifest.size());
        assertEquals(0, manifest.nextArchiveId());
    }

    @Test
    void aZeroCounterHeaderStillKeepsItsEntries(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("map-ids");
        Files.write(file, ("1\t0\n" + HASH_P + "\t7").getBytes(StandardCharsets.UTF_8));
        MapManifest manifest = MapManifest.load(file);
        assertEquals(1, manifest.size(), "the zero-counter header is not treated as corrupt");
        assertEquals(7, manifest.lookupOrInsert(HASH_P), "the recorded entry survives with its stored id");
    }

    @Test
    void aHeaderWithNoSeparatorDiscardsTheFile(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("map-ids");
        Files.write(file, ("no-separator-here\n" + HASH_P + "\t2").getBytes(StandardCharsets.UTF_8));
        assertEquals(0, MapManifest.load(file).size(), "too few header fields is corrupt, so nothing is read");
    }

    @Test
    void aNonNumericSchemaFieldDiscardsTheFile(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("map-ids");
        Files.write(file, ("abc\t5\n" + HASH_P + "\t2").getBytes(StandardCharsets.UTF_8));
        MapManifest manifest = MapManifest.load(file);
        assertEquals(0, manifest.size(), "a non-integer schema field yields an empty manifest, not a partial read");
        assertEquals(0, manifest.nextArchiveId(), "and no counter is adopted from the corrupt header");
    }

    @Test
    void aNegativeSchemaFieldDiscardsTheFile(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("map-ids");
        Files.write(file, ("-1\t5\n" + HASH_P + "\t2").getBytes(StandardCharsets.UTF_8));
        MapManifest manifest = MapManifest.load(file);
        assertEquals(0, manifest.size(), "a negative schema field yields an empty manifest, not a partial read");
        assertEquals(0, manifest.nextArchiveId(), "and no counter is adopted from the corrupt header");
    }

    @Test
    void aZeroSchemaFieldIsWellFormedAndItsCounterIsRead(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("map-ids");
        Files.write(file, "0\t5".getBytes(StandardCharsets.UTF_8));
        assertEquals(5, MapManifest.load(file).nextArchiveId());
    }

    @Test
    void aNonNumericCounterFieldDiscardsTheFile(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("map-ids");
        Files.write(file, ("1\tnope\n" + HASH_P + "\t2").getBytes(StandardCharsets.UTF_8));
        assertEquals(0, MapManifest.load(file).size(), "a non-integer counter is corrupt, so nothing is read");
    }

    @Test
    void savingReordersEntriesByIdRegardlessOfLoadOrder(@TempDir Path directory) throws IOException {
        Path in = directory.resolve("in").resolve("map-ids");
        Files.createDirectories(in.getParent());
        Files.write(in, ("1\t2\n" + HASH_Q + "\t1\n" + HASH_P + "\t0").getBytes(StandardCharsets.UTF_8));

        Path out = directory.resolve("out").resolve("map-ids");
        MapManifest.load(in).save(out);

        List<String> lines = Files.readAllLines(out, StandardCharsets.UTF_8);
        assertEquals(HASH_P + "\t0", lines.get(1), "the lowest id is written first, not the file's load order");
        assertEquals(HASH_Q + "\t1", lines.get(2));
    }

    @Test
    void highestDataFileIdIgnoresNonMapAndNonNumericFiles(@TempDir Path directory) throws IOException {
        Files.createDirectories(directory);
        Files.write(directory.resolve("idcounts.dat"), new byte[0]);
        Files.write(directory.resolve("map_notanumber.dat"), new byte[0]);
        Files.write(directory.resolve("scratch.txt"), new byte[0]);
        assertEquals(-1, MapManifest.highestDataFileId(directory),
                "a directory with no numeric map_<n>.dat file has no highest id");
    }

    @Test
    void pathInAndExistsInTrackTheManifestFile(@TempDir Path directory) throws IOException {
        Path saveFolder = directory.resolve("world");
        assertEquals(saveFolder.resolve("wdl").resolve("map-ids"), MapManifest.pathIn(saveFolder));
        assertFalse(MapManifest.existsIn(saveFolder), "absent before any download");
        Files.createDirectories(MapManifest.pathIn(saveFolder).getParent());
        MapManifest.empty().save(MapManifest.pathIn(saveFolder));
        assertTrue(MapManifest.existsIn(saveFolder), "present once a remap manifest is written");
    }

    @Test
    void schemeMismatchNeedsImagedDataAndModeDifference(@TempDir Path directory) throws IOException {
        Path saveFolder = directory.resolve("world");
        Path data = saveFolder.resolve("data");
        assertFalse(MapManifest.schemeMismatch(saveFolder, true));
        assertFalse(MapManifest.schemeMismatch(saveFolder, false));
        Files.createDirectories(data);
        Files.createFile(data.resolve("map_0.dat"));
        assertFalse(MapManifest.schemeMismatch(saveFolder, false));
        assertTrue(MapManifest.schemeMismatch(saveFolder, true));
        Files.createDirectories(MapManifest.pathIn(saveFolder).getParent());
        MapManifest.empty().save(MapManifest.pathIn(saveFolder));
        assertTrue(MapManifest.schemeMismatch(saveFolder, false));
        assertFalse(MapManifest.schemeMismatch(saveFolder, true));
    }

    @Test
    void saveFolderOnClosedFileSystemReadsAsNoMismatch(@TempDir Path directory) throws IOException {
        URI zip = URI.create("jar:" + directory.resolve("save.zip").toUri());
        Path saveFolder;
        try (FileSystem zipFileSystem = FileSystems.newFileSystem(zip, Collections.singletonMap("create", "true"))) {
            saveFolder = zipFileSystem.getPath("world");
        }
        assertFalse(MapManifest.schemeMismatch(saveFolder, true));
        assertFalse(MapManifest.schemeMismatch(saveFolder, false));
    }

    @Test
    void namespacedMapDataAloneMismatchesWhenTheSchemeDiffers(@TempDir Path directory) throws IOException {
        Path saveFolder = directory.resolve("world");
        Path maps = saveFolder.resolve("data").resolve("minecraft").resolve("maps");
        Files.createDirectories(maps);
        Files.createFile(maps.resolve("0.dat"));
        assertTrue(MapManifest.schemeMismatch(saveFolder, true));
    }
}
