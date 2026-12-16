// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core.export;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import world.thearchive.wdl.testsupport.LyingZips;

class RestoreSourceTest {
    @TempDir
    Path saves;

    private Path zip(String name, Object... pathThenBytes) throws IOException {
        Path target = saves.resolve(name);
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(target))) {
            for (int i = 0; i < pathThenBytes.length; i += 2) {
                out.putNextEntry(new ZipEntry((String) pathThenBytes[i]));
                out.write((byte[]) pathThenBytes[i + 1]);
                out.closeEntry();
            }
        }
        return target;
    }

    private static byte[] record(String finishedAt) {
        return ("{\"id\":\"x\",\"finishedAt\":\"" + finishedAt + "\"}\n").getBytes(StandardCharsets.UTF_8);
    }

    private static final byte[] LEVEL = { 10, 0 };

    private Path cleanZip(String zipName, String root, String finishedAt) throws IOException {
        return zip(zipName, root + "/level.dat", LEVEL,
                root + "/wdl/download.jsonl", record(finishedAt));
    }

    private static byte[] atCapRecord(String finishedAt) {
        return paddedRecord((int) RestoreSource.MAX_RECORD_BYTES, finishedAt);
    }

    private static byte[] paddedRecord(int length, String finishedAt) {
        byte[] content = new byte[length];
        Arrays.fill(content, (byte) 'a');
        byte[] recordLine = record(finishedAt);
        System.arraycopy(recordLine, 0, content, content.length - recordLine.length, recordLine.length);
        content[content.length - recordLine.length - 1] = '\n';
        return content;
    }

    /** A candidate whose record entry is STORED, so both central-directory sizes are the true byte count. */
    private Path storedRecordZip(String zipName, String root, byte[] recordBytes) throws IOException {
        Path target = saves.resolve(zipName);
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(target))) {
            out.putNextEntry(new ZipEntry(root + "/level.dat"));
            out.write(LEVEL);
            out.closeEntry();
            ZipEntry stored = new ZipEntry(root + "/wdl/download.jsonl");
            stored.setMethod(ZipEntry.STORED);
            stored.setSize(recordBytes.length);
            stored.setCompressedSize(recordBytes.length);
            CRC32 crc = new CRC32();
            crc.update(recordBytes);
            stored.setCrc(crc.getValue());
            out.putNextEntry(stored);
            out.write(recordBytes);
            out.closeEntry();
        }
        return target;
    }

    @Test
    void findsTheOnlyCleanCandidate() throws IOException {
        cleanZip("World.zip", "World", "2026-03-01T10:00:00Z");
        Optional<RestoreSource> found = RestoreSource.find(saves, "World");
        assertTrue(found.isPresent());
        assertEquals("World.zip", found.get().zip().getFileName().toString());
        assertEquals(Instant.parse("2026-03-01T10:00:00Z"), found.get().finishedAt());
    }

    @Test
    void familyGrammarIsExactNeverPrefix() throws IOException {
        cleanZip("World Extended.zip", "World Extended", "2026-03-01T10:00:00Z");
        cleanZip("World_(2).zip", "World_(2)", "2026-04-01T10:00:00Z");
        assertFalse(RestoreSource.find(saves, "World").isPresent());
    }

    @Test
    void rootIdentityRejectsFlatMultiRootAndMismatched() throws IOException {
        zip("World.zip", "level.dat", LEVEL, "wdl/download.jsonl", record("2026-03-01T10:00:00Z"));
        assertFalse(RestoreSource.find(saves, "World").isPresent());
        Files.delete(saves.resolve("World.zip"));
        cleanZip("World.zip", "Other", "2026-03-01T10:00:00Z");
        assertFalse(RestoreSource.find(saves, "World").isPresent());
        Files.delete(saves.resolve("World.zip"));
        zip("World.zip", "World/level.dat", LEVEL, "Rogue/x", LEVEL,
                "World/wdl/download.jsonl", record("2026-03-01T10:00:00Z"));
        assertFalse(RestoreSource.find(saves, "World").isPresent());
    }

    @Test
    void saveShapeNeedsExactCaseFileLevelDat() throws IOException {
        zip("World.zip", "World/Level.dat", LEVEL,
                "World/wdl/download.jsonl", record("2026-03-01T10:00:00Z"));
        assertFalse(RestoreSource.find(saves, "World").isPresent());
        Files.delete(saves.resolve("World.zip"));
        zip("World.zip", "World/level.dat/", new byte[0],
                "World/wdl/download.jsonl", record("2026-03-01T10:00:00Z"));
        assertFalse(RestoreSource.find(saves, "World").isPresent());
    }

    @Test
    void contentCleanlinessUsesTheSharedMatcher() throws IOException {
        // A map-carrying download's own data/ never matches; playerdata does, case-insensitively.
        zip("World.zip", "World/level.dat", LEVEL, "World/data/map_0.dat", LEVEL,
                "World/wdl/download.jsonl", record("2026-03-01T10:00:00Z"));
        assertTrue(RestoreSource.find(saves, "World").isPresent());
        zip("World-pre-resume.zip", "World/level.dat", LEVEL, "World/Playerdata/u.dat", LEVEL,
                "World/wdl/download.jsonl", record("2026-04-01T10:00:00Z"));
        // The newer backup is content-tainted, so the older export still wins.
        assertEquals("World.zip", RestoreSource.find(saves, "World").get().zip().getFileName().toString());
    }

    @Test
    void aZipMadeAfterAnOpenIsExcluded() throws IOException {
        cleanZip("World.zip", "World", "2026-03-01T10:00:00Z");
        zip("World-pre-resume.zip", "World/level.dat", LEVEL, "World/data/minecraft/random_sequences.dat", LEVEL,
                "World/wdl/download.jsonl", record("2026-04-01T10:00:00Z"));
        assertEquals("World.zip", RestoreSource.find(saves, "World").get().zip().getFileName().toString());
    }

    @Test
    void downloadsNamedLikeArtifactsStayClean() throws IOException {
        cleanZip("players.zip", "players", "2026-03-01T10:00:00Z");
        zip("players.zip", "players/level.dat", LEVEL, "players/data/map_0.dat", LEVEL,
                "players/wdl/download.jsonl", record("2026-03-01T10:00:00Z"));
        assertTrue(RestoreSource.find(saves, "players").isPresent());
        cleanZip("poi.zip", "poi", "2026-03-01T10:00:00Z");
        assertTrue(RestoreSource.find(saves, "poi").isPresent());
    }

    @Test
    void recordedFinishOrdersAndMtimeOnlyBreaksTies() throws IOException {
        // Swapping which name holds the old copy puts it on each side of the listing order.
        assertNewerFinishWinsOverNewerMtime("World.zip", "World-pre-resume.zip");
        assertNewerFinishWinsOverNewerMtime("World-pre-resume.zip", "World.zip");
    }

    /** The old copy carries the newer mtime (the re-copied-from-cloud shape): recorded finish must still win. */
    private void assertNewerFinishWinsOverNewerMtime(String oldCopy, String newCopy) throws IOException {
        Path older = cleanZip(oldCopy, "World", "2026-01-01T10:00:00Z");
        Path newer = cleanZip(newCopy, "World", "2026-03-01T10:00:00Z");
        Files.setLastModifiedTime(older, FileTime.from(Instant.parse("2026-03-02T10:00:00Z")));
        Files.setLastModifiedTime(newer, FileTime.from(Instant.parse("2026-03-01T10:00:00Z")));
        assertEquals(newCopy, RestoreSource.find(saves, "World").get().zip().getFileName().toString());
    }

    @Test
    void strictRecordCapAndCorruptionExclude() throws IOException {
        zip("World.zip", "World/level.dat", LEVEL, "World/wdl/download.jsonl",
                "{\"finishedAt\":\"garbage\"}".getBytes(StandardCharsets.UTF_8));
        assertFalse(RestoreSource.find(saves, "World").isPresent());
        byte[] bomb = new byte[(int) RestoreSource.MAX_RECORD_BYTES + 1];
        Arrays.fill(bomb, (byte) 'a');
        zip("World_(2).zip", "World/level.dat", LEVEL, "World/wdl/download.jsonl", bomb);
        assertFalse(RestoreSource.find(saves, "World").isPresent());
        Files.write(saves.resolve("World-pre-resume.zip"), new byte[] { 1, 2, 3 });
        assertFalse(RestoreSource.find(saves, "World").isPresent());
    }

    @Test
    void duplicateAndPrefixCollisionsExcludeButLegitimateShapesSurvive() throws IOException {
        zip("World.zip", "World/level.dat", LEVEL, "World/Thing", LEVEL, "World/thing", LEVEL,
                "World/wdl/download.jsonl", record("2026-03-01T10:00:00Z"));
        assertFalse(RestoreSource.find(saves, "World").isPresent());
        Files.delete(saves.resolve("World.zip"));
        zip("World.zip", "World/level.dat", LEVEL, "World/x", LEVEL, "World/x/y", LEVEL,
                "World/wdl/download.jsonl", record("2026-03-01T10:00:00Z"));
        assertFalse(RestoreSource.find(saves, "World").isPresent());
        Files.delete(saves.resolve("World.zip"));
        // MUST-SURVIVE: directory entries including the root directory (harmless prefixes of everything).
        zip("World.zip", "World/", new byte[0], "World/level.dat", LEVEL,
                "World/level.dat_old", LEVEL, "World/region/", new byte[0],
                "World/wdl/download.jsonl", record("2026-03-01T10:00:00Z"));
        assertTrue(RestoreSource.find(saves, "World").isPresent());
    }

    @Test
    void selfSnapshotsExcludeByContentAndHarnessNeverThrows() throws IOException {
        zip("World-singleplayer.zip", "World/level.dat", LEVEL, "World/playerdata/u.dat", LEVEL,
                "World/wdl/download.jsonl", record("2026-05-01T10:00:00Z"));
        assertFalse(RestoreSource.find(saves, "World").isPresent());
        assertFalse(RestoreSource.find(saves.resolve("no-such-dir"), "World").isPresent());
    }

    @Test
    void stillIdenticalRejectsSizeOnlyChange() throws IOException {
        cleanZip("World.zip", "World", "2026-03-01T10:00:00Z");
        RestoreSource pinned = RestoreSource.find(saves, "World").get();
        assertTrue(RestoreSource.stillIdentical(pinned));
        // The pinned mtime goes back on after the rewrite, so only the size conjunct can see this.
        Files.write(pinned.zip(), new byte[] { 9, 9, 9, 9, 9, 9, 9, 9, 9 });
        Files.setLastModifiedTime(pinned.zip(), pinned.mtime());
        assertFalse(RestoreSource.stillIdentical(pinned), "a size change alone is not still identical");
    }

    @Test
    void stillIdenticalRejectsMtimeOnlyChange() throws IOException {
        cleanZip("World.zip", "World", "2026-03-01T10:00:00Z");
        RestoreSource pinned = RestoreSource.find(saves, "World").get();
        assertTrue(RestoreSource.stillIdentical(pinned));
        Files.setLastModifiedTime(pinned.zip(), FileTime.from(pinned.mtime().toInstant().plusSeconds(60)));
        assertFalse(RestoreSource.stillIdentical(pinned), "an mtime change alone is not still identical");
    }

    @Test
    void zeroEntryZipExcludes() throws IOException {
        zip("World.zip");
        assertFalse(RestoreSource.find(saves, "World").isPresent());
    }

    @Test
    void recordExactlyAtTheCapReads() throws IOException {
        zip("World.zip", "World/level.dat", LEVEL,
                "World/wdl/download.jsonl", atCapRecord("2026-03-01T10:00:00Z"));
        Optional<RestoreSource> found = RestoreSource.find(saves, "World");
        assertTrue(found.isPresent());
        assertEquals(Instant.parse("2026-03-01T10:00:00Z"), found.get().finishedAt());
    }

    @Test
    void storedRecordAtCapReadsAndOverCapExcludes() throws IOException {
        storedRecordZip("World.zip", "World", atCapRecord("2026-03-01T10:00:00Z"));
        assertTrue(RestoreSource.find(saves, "World").isPresent());
        Files.delete(saves.resolve("World.zip"));
        byte[] overCap = new byte[(int) RestoreSource.MAX_RECORD_BYTES + 1];
        Arrays.fill(overCap, (byte) 'a');
        storedRecordZip("World.zip", "World", overCap);
        assertFalse(RestoreSource.find(saves, "World").isPresent());
    }

    @Test
    void midInflateCorruptionExcludesAndTheHarnessSurvives() throws IOException {
        Path candidate = zip("World.zip", "World/level.dat", LEVEL,
                "World/wdl/download.jsonl", record("2026-03-01T10:00:00Z"));
        byte[] bytes = Files.readAllBytes(candidate);
        // The central directory at the file's tail stays intact, so the zip still opens and enumerates; only the record
        // entry's stream fails while inflating.
        String entryName = "World/wdl/download.jsonl";
        int dataStart = new String(bytes, StandardCharsets.ISO_8859_1).indexOf(entryName) + entryName.length();
        Arrays.fill(bytes, dataStart, dataStart + 24, (byte) 0);
        Files.write(candidate, bytes);
        assertFalse(RestoreSource.find(saves, "World").isPresent());
    }

    @Test
    void judgeAppliesEveryRuleFromTheOneOpenZipSession() throws IOException {
        Path candidate = cleanZip("World.zip", "World", "2026-03-01T10:00:00Z");
        try (ZipFile zipFile = new ZipFile(candidate.toFile())) {
            RestoreSource judged = RestoreSource.judge(zipFile, candidate, "World");
            assertNotNull(judged);
            assertEquals(Instant.parse("2026-03-01T10:00:00Z"), judged.finishedAt());
        }
    }

    @Test
    void entryCountOverTheCapExcludesModestCandidateSurvives() throws IOException {
        Path candidate = cleanZip("World.zip", "World", "2026-03-01T10:00:00Z");
        try (ZipFile zipFile = new ZipFile(candidate.toFile())) {
            assertNull(RestoreSource.judge(zipFile, candidate, "World", 1)); // two entries over a cap of one
            assertNotNull(RestoreSource.judge(zipFile, candidate, "World", 2));
            assertNotNull(RestoreSource.judge(zipFile, candidate, "World", RestoreSource.MAX_ENTRIES));
        }
        assertTrue(RestoreSource.find(saves, "World").isPresent());
    }

    @Test
    void caseVariantRecordPathExcludesAtDiscovery() throws IOException {
        zip("World.zip", "World/level.dat", LEVEL,
                "World/WDL/download.jsonl", record("2026-03-01T10:00:00Z"));
        assertFalse(RestoreSource.find(saves, "World").isPresent());
    }

    @Test
    void equalRecordedFinishBreaksTheTieByNewerMtime() throws IOException {
        Path export = cleanZip("World.zip", "World", "2026-03-01T10:00:00Z");
        Path backup = cleanZip("World-pre-resume.zip", "World", "2026-03-01T10:00:00Z");
        Files.setLastModifiedTime(export, FileTime.from(Instant.parse("2026-03-01T10:00:00Z")));
        Files.setLastModifiedTime(backup, FileTime.from(Instant.parse("2026-03-02T10:00:00Z")));
        assertEquals("World-pre-resume.zip", RestoreSource.find(saves, "World").get().zip().getFileName().toString());
    }

    @Test
    void pathEscapingEntryExcludesButLiteralDotdotSubstringSurvives() throws IOException {
        zip("World.zip", "World/level.dat", LEVEL, "World/../evil", LEVEL,
                "World/wdl/download.jsonl", record("2026-03-01T10:00:00Z"));
        assertFalse(RestoreSource.find(saves, "World").isPresent());
        Files.delete(saves.resolve("World.zip"));
        // MUST-SURVIVE: the rule keys on path segments, never a raw substring match. level.dat_old has no
        // dotdot segment and a literal file named with a "..zip" substring is not a dotdot segment either.
        zip("World.zip", "World/level.dat", LEVEL, "World/level.dat_old", LEVEL, "World/backup..zip", LEVEL,
                "World/wdl/download.jsonl", record("2026-03-01T10:00:00Z"));
        assertTrue(RestoreSource.find(saves, "World").isPresent());
    }

    @Test
    void backslashPathEscapingEntryExcludesButBackslashFilenameSurvives() throws IOException {
        zip("World.zip", "World/level.dat", LEVEL, "World/..\\evil", LEVEL,
                "World/wdl/download.jsonl", record("2026-03-01T10:00:00Z"));
        assertFalse(RestoreSource.find(saves, "World").isPresent());
        Files.delete(saves.resolve("World.zip"));
        zip("World.zip", "World/level.dat", LEVEL, "World/foo/..\\bar", LEVEL,
                "World/wdl/download.jsonl", record("2026-03-01T10:00:00Z"));
        assertFalse(RestoreSource.find(saves, "World").isPresent());
        Files.delete(saves.resolve("World.zip"));
        zip("World.zip", "World/level.dat", LEVEL, "World/a\\b.txt", LEVEL,
                "World/wdl/download.jsonl", record("2026-03-01T10:00:00Z"));
        assertTrue(RestoreSource.find(saves, "World").isPresent());
    }

    @Test
    void prefixCollisionIsCaughtAcrossAnInterveningSibling() throws IOException {
        zip("World.zip", "World/level.dat", LEVEL, "World/x", LEVEL, "World/x-old", LEVEL,
                "World/x/y", LEVEL, "World/wdl/download.jsonl", record("2026-03-01T10:00:00Z"));
        assertFalse(RestoreSource.find(saves, "World").isPresent());
    }

    @Test
    void theSourceKeepsTheZipByteCount() throws IOException {
        Path candidate = cleanZip("World.zip", "World", "2026-03-01T10:00:00Z");
        assertEquals(Files.size(candidate), RestoreSource.find(saves, "World").get().size());
    }

    @Test
    void aFullTieKeepsTheCandidateListedFirst() throws IOException {
        Path export = cleanZip("World.zip", "World", "2026-03-01T10:00:00Z");
        Path backup = cleanZip("World-pre-resume.zip", "World", "2026-03-01T10:00:00Z");
        FileTime sameTime = FileTime.from(Instant.parse("2026-03-02T10:00:00Z"));
        Files.setLastModifiedTime(export, sameTime);
        Files.setLastModifiedTime(backup, sameTime);
        Path listedFirst;
        try (DirectoryStream<Path> listing = Files.newDirectoryStream(saves)) {
            listedFirst = listing.iterator().next();
        }
        assertEquals(listedFirst, RestoreSource.find(saves, "World").get().zip());
    }

    @Test
    void stillIdenticalRejectsVanishedZip() throws IOException {
        cleanZip("World.zip", "World", "2026-03-01T10:00:00Z");
        RestoreSource pinned = RestoreSource.find(saves, "World").get();
        Files.delete(pinned.zip());
        assertFalse(RestoreSource.stillIdentical(pinned));
    }

    @Test
    void fileAndDirectoryEntriesOfOneNameExclude() throws IOException {
        zip("World.zip", "World/level.dat", LEVEL, "World/x", LEVEL, "World/x/", new byte[0],
                "World/wdl/download.jsonl", record("2026-03-01T10:00:00Z"));
        assertFalse(RestoreSource.find(saves, "World").isPresent());
    }

    @Test
    void aRecordThatUnderstatesItsSizeIsCutAtTheStreamCap() throws IOException {
        String recordName = "World/wdl/download.jsonl";
        int maxBytes = (int) RestoreSource.MAX_RECORD_BYTES;
        Path atCap = zip("World.zip", "World/level.dat", LEVEL, recordName,
                paddedRecord(maxBytes, "2026-03-01T10:00:00Z"));
        LyingZips.claimUncompressedSize(atCap, recordName, 1024);
        assertTrue(RestoreSource.find(saves, "World").isPresent(), "the understated size alone excludes nothing");
        Files.delete(atCap);
        Path overCap = zip("World.zip", "World/level.dat", LEVEL, recordName,
                paddedRecord(maxBytes + 1, "2026-03-01T10:00:00Z"));
        LyingZips.claimUncompressedSize(overCap, recordName, 1024);
        assertFalse(RestoreSource.find(saves, "World").isPresent());
    }

    @Test
    void theCappedRecordStreamCountsSingleByteReads() throws IOException {
        byte[] content = new byte[(int) RestoreSource.MAX_RECORD_BYTES + 1];
        content[0] = 7;
        InputStream capped = new RestoreSource.CappedInputStream(new ByteArrayInputStream(content));
        assertEquals(7, capped.read());
        for (int delivered = 1; delivered < RestoreSource.MAX_RECORD_BYTES; delivered++) {
            capped.read();
        }
        assertThrows(IOException.class, capped::read);
    }

    @Test
    void theCappedRecordStreamFailsTheReadThatCrossesTheCap() throws IOException {
        byte[] content = new byte[(int) RestoreSource.MAX_RECORD_BYTES + 1];
        InputStream capped = new RestoreSource.CappedInputStream(new ByteArrayInputStream(content));
        assertEquals(content.length - 1, capped.read(content, 0, content.length - 1));
        assertThrows(IOException.class, () -> capped.read(content, 0, 1));
    }
}
