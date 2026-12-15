// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core.browse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SinglePlayerTaintTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void nonEmptyPlayerdataDirIsTainted(@TempDir Path folder) throws IOException {
        Files.createDirectories(folder.resolve("playerdata"));
        Files.createFile(folder.resolve("playerdata").resolve("00000000-0000-0000-0000-000000000000.dat"));
        assertTrue(SinglePlayerTaint.isTainted(folder));
    }

    @Test
    void playersDataIsTheModsOwnOutputNotTaint(@TempDir Path folder) throws IOException {
        Files.createDirectories(folder.resolve("players").resolve("data"));
        Files.createFile(folder.resolve("players").resolve("data").resolve("host.dat"));
        assertEquals(SinglePlayerTaint.TaintState.CLEAN, SinglePlayerTaint.classify(folder));
    }

    @Test
    void theDeepBandsStillRestOnPlayerData(@TempDir Path folder) throws IOException {
        Files.createDirectories(folder.resolve("playerdata"));
        Files.createFile(folder.resolve("playerdata").resolve("host.dat"));
        assertEquals(SinglePlayerTaint.TaintState.TAINTED, SinglePlayerTaint.classify(folder));
    }

    @Test
    void anyEntryTaintsNotJustDat(@TempDir Path folder) throws IOException {
        Files.createDirectories(folder.resolve("playerdata"));
        Files.createFile(folder.resolve("playerdata").resolve("stray.tmp"));
        assertTrue(SinglePlayerTaint.isTainted(folder));
    }

    @Test
    void emptyPlayerdataDirIsNotTainted(@TempDir Path folder) throws IOException {
        Files.createDirectories(folder.resolve("playerdata"));
        assertFalse(SinglePlayerTaint.isTainted(folder));
    }

    @Test
    void noPlayerDataDirIsNotTainted(@TempDir Path folder) throws IOException {
        Files.createDirectories(folder.resolve("region"));
        assertFalse(SinglePlayerTaint.isTainted(folder));
    }

    @Test
    void decideMapsTheThreeStates() {
        assertEquals(SinglePlayerTaint.Decision.ALLOW,
                SinglePlayerTaint.decide(SinglePlayerTaint.TaintState.CLEAN, true));
        assertEquals(SinglePlayerTaint.Decision.ALLOW,
                SinglePlayerTaint.decide(SinglePlayerTaint.TaintState.CLEAN, false));
        assertEquals(SinglePlayerTaint.Decision.REFUSE,
                SinglePlayerTaint.decide(SinglePlayerTaint.TaintState.TAINTED, true));
        assertEquals(SinglePlayerTaint.Decision.CONFIRM,
                SinglePlayerTaint.decide(SinglePlayerTaint.TaintState.TAINTED, false));
    }

    @Test
    void anUnreadablePlayerDataDirectoryConfirmsRatherThanAllowing(@TempDir Path folder) {
        SinglePlayerTaint.DirectoryProbe unreadable = directory -> SinglePlayerTaint.Presence.UNREADABLE;
        assertEquals(SinglePlayerTaint.TaintState.UNKNOWN, SinglePlayerTaint.classify(folder, unreadable),
                "a present but unlistable player-data directory is unknown, not clean");
        assertEquals(SinglePlayerTaint.Decision.CONFIRM,
                SinglePlayerTaint.decide(SinglePlayerTaint.classify(folder, unreadable), false),
                "the unreadable case funnels to CONFIRM, not the fail-open ALLOW");
        assertEquals(SinglePlayerTaint.Decision.CONFIRM,
                SinglePlayerTaint.decide(SinglePlayerTaint.TaintState.UNKNOWN, true),
                "an unverifiable folder confirms even when blocking, never a silent allow");
    }

    @Test
    void aDefiniteEntryOutweighsAnUnreadableSiblingRegardlessOfOrder() {
        SinglePlayerTaint.DirectoryProbe playerdataUnreadable = directory -> directory.endsWith("playerdata")
                ? SinglePlayerTaint.Presence.UNREADABLE
                : SinglePlayerTaint.Presence.HAS_ENTRY;
        SinglePlayerTaint.DirectoryProbe playerdataTainted = directory -> directory.endsWith("playerdata")
                ? SinglePlayerTaint.Presence.HAS_ENTRY
                : SinglePlayerTaint.Presence.UNREADABLE;
        assertEquals(SinglePlayerTaint.TaintState.TAINTED,
                SinglePlayerTaint.classify(Paths.get("save"), playerdataUnreadable),
                "a definite entry after an unreadable directory still classifies as tainted");
        assertEquals(SinglePlayerTaint.TaintState.TAINTED,
                SinglePlayerTaint.classify(Paths.get("save"), playerdataTainted),
                "a definite entry short-circuits before an unreadable directory is reached");
    }

    @Test
    void poiAtDimensionRootsMeansTainted() throws IOException {
        Path save = folderWith("poi/r.0.0.mca");
        assertEquals(SinglePlayerTaint.TaintState.TAINTED, SinglePlayerTaint.classify(save));
        assertEquals(SinglePlayerTaint.TaintState.TAINTED,
                SinglePlayerTaint.classify(folderWith("DIM-1/poi/r.0.0.mca")));
        assertEquals(SinglePlayerTaint.TaintState.TAINTED,
                SinglePlayerTaint.classify(folderWith("DIM1/poi/r.0.0.mca")));
        assertEquals(SinglePlayerTaint.TaintState.TAINTED,
                SinglePlayerTaint.classify(folderWith("dimensions/mypack/myworld/poi/r.0.0.mca")));
    }

    @Test
    void poiOnlyCountsAtDimensionRoots() throws IOException {
        assertEquals(SinglePlayerTaint.TaintState.CLEAN, SinglePlayerTaint.classify(folderWith("data/map_0.dat")));
        assertEquals(SinglePlayerTaint.TaintState.CLEAN,
                SinglePlayerTaint.classify(folderWith("datapacks/pack/data/ns/poi/thing.json")));
    }

    @Test
    void emptyPoiDirectoryStaysClean() throws IOException {
        Path save = temporaryDirectory.resolve("save-empty-poi");
        Files.createDirectories(save.resolve("poi"));
        assertEquals(SinglePlayerTaint.TaintState.CLEAN, SinglePlayerTaint.classify(save));
    }

    @Test
    void entryMatcherPinsPositionsAndCase() {
        assertTrue(SinglePlayerTaint.entryPathIsServerArtifact("playerdata/uuid.dat"));
        assertTrue(SinglePlayerTaint.entryPathIsServerArtifact("Playerdata/uuid.dat"));
        assertFalse(SinglePlayerTaint.entryPathIsServerArtifact("players/data/uuid.dat"));
        assertTrue(SinglePlayerTaint.entryPathIsServerArtifact("poi/r.0.0.mca"));
        assertTrue(SinglePlayerTaint.entryPathIsServerArtifact("DIM-1/poi/r.0.0.mca"));
        assertTrue(SinglePlayerTaint.entryPathIsServerArtifact("DIM1/poi/r.0.0.mca"));
        assertTrue(SinglePlayerTaint.entryPathIsServerArtifact("dimensions/ns/id/poi/r.0.0.mca"));
        assertTrue(SinglePlayerTaint.entryPathIsServerArtifact("POI/r.0.0.mca"));
        assertFalse(SinglePlayerTaint.entryPathIsServerArtifact("region/r.0.0.mca"));
        assertFalse(SinglePlayerTaint.entryPathIsServerArtifact("data/map_0.dat"));
        assertFalse(SinglePlayerTaint.entryPathIsServerArtifact("backup/playerdata/uuid.dat"));
        assertFalse(SinglePlayerTaint.entryPathIsServerArtifact("dimensions/ns/id/deeper/poi/x"));
        assertFalse(SinglePlayerTaint.entryPathIsServerArtifact("poi")); // a file named poi is not a directory member
        assertFalse(SinglePlayerTaint.entryPathIsServerArtifact("myplayers/database/x"));
        assertTrue(SinglePlayerTaint.entryPathIsServerArtifact("data/minecraft/random_sequences.dat"));
        assertTrue(SinglePlayerTaint.entryPathIsServerArtifact("Data/Minecraft/Random_Sequences.dat"));
        assertFalse(SinglePlayerTaint.entryPathIsServerArtifact("data/minecraft/random_sequences.dat_old"));
        assertFalse(SinglePlayerTaint.entryPathIsServerArtifact("data/minecraft/random_sequences.dat/x"));
        assertFalse(SinglePlayerTaint.entryPathIsServerArtifact("backup/data/minecraft/random_sequences.dat"));
        assertFalse(SinglePlayerTaint.entryPathIsServerArtifact("data/random_sequences.dat"));
        assertFalse(SinglePlayerTaint.entryPathIsServerArtifact("data/minecraft/world_clocks.dat"));
    }

    @Test
    void entryMatcherReadsThePathTheExtractWrites() {
        assertTrue(SinglePlayerTaint.entryPathIsServerArtifact("data//minecraft/random_sequences.dat"));
        assertTrue(SinglePlayerTaint.entryPathIsServerArtifact("data/./minecraft/random_sequences.dat"));
        assertTrue(SinglePlayerTaint.entryPathIsServerArtifact("data\\minecraft\\random_sequences.dat"));
        assertTrue(SinglePlayerTaint.entryPathIsServerArtifact("./playerdata/uuid.dat"));
        assertTrue(SinglePlayerTaint.entryPathIsServerArtifact("playerdata//uuid.dat"));
        assertTrue(SinglePlayerTaint.entryPathIsServerArtifact("playerdata/"));
        assertTrue(SinglePlayerTaint.entryPathIsServerArtifact("dimensions//ns/id/poi/r.0.0.mca"));
        assertFalse(SinglePlayerTaint.entryPathIsServerArtifact("./poi"));
        assertFalse(SinglePlayerTaint.entryPathIsServerArtifact("a\\b.txt"));
    }

    @Test
    void theGameWrittenFileIsTainted() throws IOException {
        assertEquals(SinglePlayerTaint.TaintState.TAINTED,
                SinglePlayerTaint.classify(folderWith("data/minecraft/random_sequences.dat")));
    }

    @Test
    void theModsOwnDataFilesStayClean(@TempDir Path folder) throws IOException {
        for (String relative : Arrays.asList("data/minecraft/world_gen_settings.dat", "data/minecraft/game_rules.dat",
                "data/minecraft/world_clocks.dat", "data/minecraft/maps/1.dat")) {
            Path file = folder.resolve(relative);
            Files.createDirectories(file.getParent());
            Files.write(file, new byte[] { 1 });
        }
        assertEquals(SinglePlayerTaint.TaintState.CLEAN, SinglePlayerTaint.classify(folder));
    }

    @Test
    void aDirectoryAtTheFilePathIsNotTheFile(@TempDir Path folder) throws IOException {
        Path directory = Files.createDirectories(folder.resolve("data/minecraft/random_sequences.dat"));
        Files.write(directory.resolve("inner.dat"), new byte[] { 1 });
        assertEquals(SinglePlayerTaint.TaintState.CLEAN, SinglePlayerTaint.classify(folder));
    }

    @Test
    void regularFileWhereTheDataFoldersBelongStaysClean(@TempDir Path folder) throws IOException {
        Files.write(folder.resolve("data"), new byte[] { 1 });
        assertEquals(SinglePlayerTaint.TaintState.CLEAN, SinglePlayerTaint.classify(folder));
        Files.delete(folder.resolve("data"));
        Files.createDirectory(folder.resolve("data"));
        Files.write(folder.resolve("data/minecraft"), new byte[] { 1 });
        assertEquals(SinglePlayerTaint.TaintState.CLEAN, SinglePlayerTaint.classify(folder));
    }

    @Test
    void anUndeterminableFileConfirmsRatherThanAllowing(@TempDir Path folder) {
        assertEquals(SinglePlayerTaint.TaintState.UNKNOWN, SinglePlayerTaint.classify(folder,
                directory -> SinglePlayerTaint.Presence.NO_ENTRY, file -> SinglePlayerTaint.Presence.UNREADABLE));
    }

    @Test
    void aDefiniteEntryOutweighsAnUnreadableSiblingAcrossKinds(@TempDir Path folder) {
        assertEquals(SinglePlayerTaint.TaintState.TAINTED, SinglePlayerTaint.classify(folder,
                directory -> SinglePlayerTaint.Presence.UNREADABLE, file -> SinglePlayerTaint.Presence.HAS_ENTRY));
        assertEquals(SinglePlayerTaint.TaintState.TAINTED, SinglePlayerTaint.classify(folder,
                directory -> SinglePlayerTaint.Presence.HAS_ENTRY, file -> SinglePlayerTaint.Presence.UNREADABLE));
    }

    private Path folderWith(String relativeFile) throws IOException {
        Path save = Files.createTempDirectory(temporaryDirectory, "save");
        Path file = save.resolve(relativeFile);
        Files.createDirectories(file.getParent());
        Files.write(file, new byte[] { 1 });
        return save;
    }

    @Test
    void unlistableDimensionsTreeMeansUnknown() throws IOException {
        Path save = Files.createTempDirectory(temporaryDirectory, "save");
        Path dimensions = Files.createDirectory(save.resolve("dimensions"));
        Set<PosixFilePermission> original;
        try {
            original = Files.getPosixFilePermissions(dimensions);
        } catch (UnsupportedOperationException e) {
            Assumptions.abort("POSIX permissions are unavailable on this filesystem");
            return;
        }
        Files.setPosixFilePermissions(dimensions,
                EnumSet.of(PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE));
        try {
            Assumptions.assumeTrue(!isListable(dimensions),
                    "the dimensions directory is still listable (running as root?); cannot force enumeration to fail");
            assertEquals(SinglePlayerTaint.TaintState.UNKNOWN, SinglePlayerTaint.classify(save),
                    "an unlistable dimensions tree cannot be verified clean, so classify reports UNKNOWN");
        } finally {
            Files.setPosixFilePermissions(dimensions, original);
        }
    }

    @Test
    void anUnlistableFolderOfTheGameWrittenFileMeansUnknown() throws IOException {
        Path save = Files.createTempDirectory(temporaryDirectory, "save");
        Path folder = Files.createDirectories(save.resolve("data/minecraft"));
        Set<PosixFilePermission> original;
        try {
            original = Files.getPosixFilePermissions(folder);
        } catch (UnsupportedOperationException e) {
            Assumptions.abort("POSIX permissions are unavailable on this filesystem");
            return;
        }
        Files.setPosixFilePermissions(folder,
                EnumSet.of(PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE));
        try {
            Assumptions.assumeTrue(!isListable(folder),
                    "the folder is still listable (running as root?); cannot force the file probe to fail");
            assertEquals(SinglePlayerTaint.TaintState.UNKNOWN, SinglePlayerTaint.classify(save),
                    "a folder that cannot be listed hides whether the game-written file is there");
        } finally {
            Files.setPosixFilePermissions(folder, original);
        }
    }

    private static boolean isListable(Path directory) {
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(directory)) {
            return true;
        } catch (IOException e) {
            return false;
        }
    }
}
