// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core.export;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import world.thearchive.wdl.testsupport.LyingZips;

class FolderUnzipperTest {
    @Test
    void roundTripIsFileContentIdentical(@TempDir Path work) throws IOException {
        Path source = work.resolve("World");
        write(source.resolve("level.dat"), 1);
        write(source.resolve("region/r.0.0.mca"), 2);
        write(source.resolve("wdl/download.jsonl"), 3);
        write(source.resolve("session.lock"), 4); // zipper skips it
        Path zip = work.resolve("World.zip");
        FolderZipper.zip(source, zip);
        Path out = Files.createDirectories(work.resolve("out"));
        FolderUnzipper.extract(zip, "World", out);
        Path extracted = out.resolve("World");
        assertArrayEquals(Files.readAllBytes(source.resolve("level.dat")),
                Files.readAllBytes(extracted.resolve("level.dat")));
        assertArrayEquals(Files.readAllBytes(source.resolve("region/r.0.0.mca")),
                Files.readAllBytes(extracted.resolve("region/r.0.0.mca")));
        assertFalse(Files.exists(extracted.resolve("session.lock")));
    }

    @Test
    void refusesSlipRootMismatchMembersDuplicatesAndMissingAssertions(@TempDir Path work) throws IOException {
        Path out = Files.createDirectories(work.resolve("out"));
        assertThrows(IOException.class, () -> FolderUnzipper.extract(
                craft(work, "a.zip", "World/../../evil", "World/level.dat", "World/wdl/download.jsonl"),
                "World", out));
        assertThrows(IOException.class, () -> FolderUnzipper.extract(
                craft(work, "b.zip", "Other/level.dat", "Other/wdl/download.jsonl"), "World", out));
        assertThrows(IOException.class, () -> FolderUnzipper.extract(
                craft(work, "c.zip", "World/level.dat", "World/wdl/download.jsonl",
                        "World/playerdata/u.dat"),
                "World", out));
        assertThrows(IOException.class, () -> FolderUnzipper.extract(
                craft(work, "i.zip", "World/level.dat", "World/wdl/download.jsonl",
                        "World/data/minecraft/random_sequences.dat"),
                "World", out));
        assertThrows(IOException.class, () -> FolderUnzipper.extract(
                craft(work, "j.zip", "World/level.dat", "World/wdl/download.jsonl",
                        "World/data//minecraft/random_sequences.dat"),
                "World", out));
        assertThrows(IOException.class, () -> FolderUnzipper.extract(
                craft(work, "d.zip", "World/level.dat", "World/wdl/download.jsonl",
                        "World/Thing", "World/thing"),
                "World", out));
        assertThrows(IOException.class, () -> FolderUnzipper.extract(
                craft(work, "h.zip", "World/level.dat", "World/wdl/download.jsonl",
                        "World/x", "World/x/y"),
                "World", out));
        assertThrows(IOException.class, () -> FolderUnzipper.extract(
                craft(work, "e.zip", "World/level.dat"), "World", out));
        assertThrows(IOException.class, () -> FolderUnzipper.extract(
                craft(work, "f.zip", "World/wdl/download.jsonl"), "World", out));
    }

    @Test
    void skipsSentinelAndLockNeverMaterializesDirectoryEntries(@TempDir Path work) throws IOException {
        Path out = Files.createDirectories(work.resolve("out"));
        FolderUnzipper.extract(craft(work, "g.zip", "World/", "World/level.dat",
                "World/wdl/download.jsonl", "World/wdl/download.pending", "World/session.lock",
                "World/empty-dir/"), "World", out);
        Path extracted = out.resolve("World");
        assertTrue(Files.isRegularFile(extracted.resolve("level.dat")));
        // A backup-sourced restore must read as its last recorded health, never as a RECOVERABLE crash.
        assertFalse(Files.exists(extracted.resolve("wdl/download.pending")));
        assertFalse(Files.exists(extracted.resolve("session.lock")));
        assertFalse(Files.exists(extracted.resolve("empty-dir")));
    }

    @Test
    void refusesAnEntryOverThePerEntrySizeCapAndLeavesTheTargetParentEmpty(@TempDir Path work)
            throws IOException {
        // The two-byte level.dat entry crosses a cap of one and aborts before a byte lands.
        Path zip = craft(work, "bomb.zip", "World/level.dat", "World/wdl/download.jsonl");
        Path out = Files.createDirectories(work.resolve("out"));
        assertThrows(IOException.class, () -> FolderUnzipper.extract(zip, "World", out, 1L));
        try (Stream<Path> children = Files.list(out)) {
            assertEquals(0, children.count(), "no partial tree lands under the target parent");
        }
        FolderUnzipper.extract(zip, "World", out);
        assertTrue(Files.isRegularFile(out.resolve("World/level.dat")));
    }

    @Test
    void refusesBackslashHiddenTraversalEntry(@TempDir Path work) throws IOException {
        Path out = Files.createDirectories(work.resolve("out"));
        assertThrows(IOException.class, () -> FolderUnzipper.extract(
                craft(work, "back.zip", "World/level.dat", "World/wdl/download.jsonl", "World/..\\evil"),
                "World", out));
        try (Stream<Path> children = Files.list(out)) {
            assertEquals(0, children.count(), "no partial tree lands under the target parent");
        }
    }

    @Test
    void corruptZipRefusesAndLeavesTheTargetParentEmpty(@TempDir Path work) throws IOException {
        Path zip = Files.write(work.resolve("corrupt.zip"), new byte[] { 1, 2, 3, 4 });
        Path out = Files.createDirectories(work.resolve("out"));
        assertThrows(IOException.class, () -> FolderUnzipper.extract(zip, "World", out));
        try (Stream<Path> children = Files.list(out)) {
            assertEquals(0, children.count(), "no partial tree lands under the target parent");
        }
    }

    @Test
    void anEntryExactlyAtTheSizeCapIsExtracted(@TempDir Path work) throws IOException {
        byte[] levelDat = new byte[] { 1, 2, 3, 4, 5, 6, 7, 8 };
        Path zip = work.resolve("World.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            putStored(out, "World/level.dat", levelDat);
            putStored(out, "World/wdl/download.jsonl", new byte[] { 7 });
        }
        Path out = Files.createDirectories(work.resolve("out"));
        FolderUnzipper.extract(zip, "World", out, levelDat.length);
        assertArrayEquals(levelDat, Files.readAllBytes(out.resolve("World/level.dat")));
    }

    @Test
    void refusesFileAndDirectoryEntriesOfOneName(@TempDir Path work) throws IOException {
        Path out = Files.createDirectories(work.resolve("out"));
        assertThrows(IOException.class, () -> FolderUnzipper.extract(
                craft(work, "k.zip", "World/level.dat", "World/wdl/download.jsonl", "World/x", "World/x/"),
                "World", out));
    }

    @Test
    void refusesPrefixCollisionBeforeWritingAnything(@TempDir Path work) throws IOException {
        Path out = Files.createDirectories(work.resolve("out"));
        assertThrows(IOException.class, () -> FolderUnzipper.extract(
                craft(work, "h.zip", "World/level.dat", "World/wdl/download.jsonl", "World/x", "World/x/y"),
                "World", out));
        try (Stream<Path> children = Files.list(out)) {
            assertEquals(0, children.count(), "no partial tree lands under the target parent");
        }
    }

    @Test
    void anEntryThatUnderstatesItsSizeIsCutAtTheStreamCap(@TempDir Path work) throws IOException {
        Path atCap = zeroFilledLevelDat(work, "at-cap.zip", 100);
        Path overCap = zeroFilledLevelDat(work, "over-cap.zip", 101);
        Path out = Files.createDirectories(work.resolve("out"));
        FolderUnzipper.extract(atCap, "World", out, 100L);
        assertEquals(100, Files.size(out.resolve("World/level.dat")), "the understated size alone refuses nothing");
        Path secondOut = Files.createDirectories(work.resolve("second-out"));
        assertThrows(IOException.class, () -> FolderUnzipper.extract(overCap, "World", secondOut, 100L));
    }

    @Test
    void theCappedStreamCountsSingleByteReads() throws IOException {
        InputStream capped = new FolderUnzipper.CappedInputStream(new ByteArrayInputStream(new byte[] { 0, 7, 9 }), 2);
        assertEquals(0, capped.read());
        assertEquals(7, capped.read());
        assertThrows(IOException.class, capped::read);
    }

    @Test
    void theCappedStreamFailsTheReadThatCrossesTheCap() throws IOException {
        byte[] buffer = new byte[3];
        InputStream capped = new FolderUnzipper.CappedInputStream(new ByteArrayInputStream(buffer), 2);
        assertEquals(2, capped.read(buffer, 0, 2));
        assertThrows(IOException.class, () -> capped.read(buffer, 0, 1));
    }

    /** A level.dat of {@code length} zero bytes whose central directory claims ten. */
    private static Path zeroFilledLevelDat(Path work, String name, int length) throws IOException {
        Path target = work.resolve(name);
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(target))) {
            out.putNextEntry(new ZipEntry("World/level.dat"));
            out.write(new byte[length]);
            out.closeEntry();
            out.putNextEntry(new ZipEntry("World/wdl/download.jsonl"));
            out.write(new byte[] { 7, 7 });
            out.closeEntry();
        }
        LyingZips.claimUncompressedSize(target, "World/level.dat", 10);
        return target;
    }

    private static void putStored(ZipOutputStream out, String name, byte[] content) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setMethod(ZipEntry.STORED);
        entry.setSize(content.length);
        entry.setCompressedSize(content.length);
        CRC32 crc = new CRC32();
        crc.update(content);
        entry.setCrc(crc.getValue());
        out.putNextEntry(entry);
        out.write(content);
        out.closeEntry();
    }

    private static Path craft(Path work, String name, String... entryPaths) throws IOException {
        Path target = work.resolve(name);
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(target))) {
            for (String entryPath : entryPaths) {
                out.putNextEntry(new ZipEntry(entryPath));
                out.write(entryPath.endsWith("/") ? new byte[0] : new byte[] { 7, 7 });
                out.closeEntry();
            }
        }
        return target;
    }

    private static void write(Path file, int contentByte) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, new byte[] { (byte) contentByte });
    }
}
