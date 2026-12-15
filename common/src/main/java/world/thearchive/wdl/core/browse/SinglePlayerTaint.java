// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core.browse;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * A member whose presence cannot be determined is {@link TaintState#UNKNOWN} rather than clean, and {@link #decide}
 * maps that to {@link Decision#CONFIRM}: the clobber-safety gate fails safe on a folder it cannot verify, never
 * silently allows the resume.
 */
public final class SinglePlayerTaint {
    /**
     * Each member marks a singleplayer open the others can miss, on the versions whose game writes it there: player
     * data from the game's first save, the point-of-interest folders from the chunk load or save that creates them, and
     * the random-sequences file from the end of the world load. The mod writes none of them.
     */
    private static final List<String> PLAYER_DATA_DIRECTORIES = Collections
            .unmodifiableList(Arrays.asList("playerdata"));

    private static final List<String> FIXED_POI_DIRECTORIES = Collections
            .unmodifiableList(Arrays.asList("poi", "DIM-1/poi", "DIM1/poi"));

    private static final List<String> SERVER_STATE_FILES = Collections
            .unmodifiableList(Arrays.asList("data/minecraft/random_sequences.dat"));

    public enum Decision {
        ALLOW,
        CONFIRM,
        REFUSE
    }

    public enum TaintState {
        CLEAN,
        TAINTED,
        UNKNOWN
    }

    interface DirectoryProbe {
        Presence presence(Path directory);
    }

    interface FileProbe {
        Presence presence(Path file);
    }

    enum Presence {
        HAS_ENTRY,
        NO_ENTRY,
        UNREADABLE
    }

    private static final DirectoryProbe filesystemProbe = SinglePlayerTaint::probeFilesystem;

    private SinglePlayerTaint() {}

    public static boolean isTainted(Path saveFolder) {
        return classify(saveFolder) == TaintState.TAINTED;
    }

    /**
     * Classify {@code saveFolder}: {@code TAINTED} when any server-only-artifact member is present, a directory member
     * only when it holds an entry, {@code UNKNOWN} when none is but the presence of one could not be determined, else
     * {@code CLEAN}.
     */
    public static TaintState classify(Path saveFolder) {
        return classify(saveFolder, filesystemProbe);
    }

    static TaintState classify(Path saveFolder, DirectoryProbe directories) {
        return classify(saveFolder, directories, SinglePlayerTaint::probeFile);
    }

    static TaintState classify(Path saveFolder, DirectoryProbe directories, FileProbe files) {
        boolean unreadable = false;
        List<String> candidates = new ArrayList<String>(PLAYER_DATA_DIRECTORIES);
        candidates.addAll(FIXED_POI_DIRECTORIES);
        List<String> datapackPoi = datapackPoiDirectories(saveFolder);
        if (datapackPoi == null) {
            unreadable = true;
        } else {
            candidates.addAll(datapackPoi);
        }
        for (String relative : candidates) {
            switch (directories.presence(saveFolder.resolve(relative))) {
                case HAS_ENTRY:
                    return TaintState.TAINTED;
                case UNREADABLE:
                    unreadable = true;
                    break;
                case NO_ENTRY:
                    break;
            }
        }
        for (String relative : SERVER_STATE_FILES) {
            switch (files.presence(saveFolder.resolve(relative))) {
                case HAS_ENTRY:
                    return TaintState.TAINTED;
                case UNREADABLE:
                    unreadable = true;
                    break;
                case NO_ENTRY:
                    break;
            }
        }
        return unreadable ? TaintState.UNKNOWN : TaintState.CLEAN;
    }

    private static @Nullable List<String> datapackPoiDirectories(Path saveFolder) {
        Path dimensions = saveFolder.resolve("dimensions");
        if (!Files.isDirectory(dimensions)) {
            return Collections.emptyList();
        }
        List<String> result = new ArrayList<String>();
        try (DirectoryStream<Path> namespaces = Files.newDirectoryStream(dimensions)) {
            for (Path namespace : namespaces) {
                if (!Files.isDirectory(namespace)) {
                    continue;
                }
                try (DirectoryStream<Path> ids = Files.newDirectoryStream(namespace)) {
                    for (Path id : ids) {
                        result.add("dimensions/" + namespace.getFileName() + "/" + id.getFileName() + "/poi");
                    }
                }
            }
        } catch (IOException | DirectoryIteratorException e) {
            // An unlistable dimensions tree cannot be verified clean, so classify must report UNKNOWN
            // rather than silently treating the unseen entries as absent.
            return null;
        }
        return result;
    }

    public static Decision decide(TaintState state, boolean blockTaintedResume) {
        if (state == TaintState.CLEAN) {
            return Decision.ALLOW;
        }
        if (state == TaintState.UNKNOWN) {
            return Decision.CONFIRM;
        }
        return blockTaintedResume ? Decision.REFUSE : Decision.CONFIRM;
    }

    private static Presence probeFilesystem(Path directory) {
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(directory)) {
            return entries.iterator().hasNext() ? Presence.HAS_ENTRY : Presence.NO_ENTRY;
        } catch (NoSuchFileException | NotDirectoryException e) {
            return Presence.NO_ENTRY;
        } catch (IOException | DirectoryIteratorException e) {
            return Presence.UNREADABLE;
        }
    }

    private static Presence probeFile(Path file) {
        // Not a stat: on Linux before Java 25 a stat under a parent that is a regular file reads as unreadable.
        Path directory = Objects.requireNonNull(file.getParent(), "a file member sits inside the save folder");
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(directory,
                entry -> entry.equals(file) && Files.isRegularFile(entry))) {
            return entries.iterator().hasNext() ? Presence.HAS_ENTRY : Presence.NO_ENTRY;
        } catch (NoSuchFileException | NotDirectoryException e) {
            return Presence.NO_ENTRY;
        } catch (IOException | DirectoryIteratorException e) {
            return Presence.UNREADABLE;
        }
    }

    public static boolean entryPathIsServerArtifact(String rootRelativePath) {
        String lower = asExtracted(rootRelativePath).toLowerCase(Locale.ROOT);
        for (String member : PLAYER_DATA_DIRECTORIES) {
            if (lower.startsWith(member + "/")) {
                return true;
            }
        }
        for (String member : FIXED_POI_DIRECTORIES) {
            if (lower.startsWith(member.toLowerCase(Locale.ROOT) + "/")) {
                return true;
            }
        }
        for (String member : SERVER_STATE_FILES) {
            if (lower.equals(member.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        String[] segments = lower.split("/", 5);
        return segments.length >= 5 && segments[0].equals("dimensions") && segments[3].equals("poi");
    }

    // A backslash counts as a separator because a Windows path splits on it.
    private static String asExtracted(String entryPath) {
        String slashed = entryPath.replace('\\', '/');
        StringBuilder result = new StringBuilder();
        for (String segment : slashed.split("/")) {
            if (!segment.isEmpty() && !segment.equals(".")) {
                result.append(segment).append('/');
            }
        }
        if (result.length() > 0 && !slashed.endsWith("/")) {
            result.setLength(result.length() - 1);
        }
        return result.toString();
    }
}
