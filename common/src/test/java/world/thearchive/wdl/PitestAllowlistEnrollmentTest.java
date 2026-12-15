// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class PitestAllowlistEnrollmentTest {
    private static final Path SOURCE_ROOT = Paths.get("src/main/java/world/thearchive/wdl");
    private static final Path CORE_SOURCE = SOURCE_ROOT.resolve("core");
    private static final Path ADAPTER_SOURCE = SOURCE_ROOT.resolve("adapter");
    private static final Path BUILD_SCRIPT = Paths.get("build.gradle.kts");

    private static final String ROOT_PACKAGE = "world.thearchive.wdl";

    // Every FQN string literal under world.thearchive.wdl in the build script, at any package depth, so an entry with a
    // misspelled or out-of-scope package is still read and then fails noAllowlistEntryIsStale.
    private static final Pattern anyDepthTargetClassFqnPattern = Pattern
            .compile("\"(world\\.thearchive\\.wdl(?:\\.[a-z][a-z0-9]*)*\\.[A-Z][A-Za-z0-9_]*)\"");

    private static final Set<String> ACKNOWLEDGED_EXCLUDES = ImmutableSet.of(
            "world.thearchive.wdl.core.AtomicFileWrite",
            "world.thearchive.wdl.core.BrandColors",
            "world.thearchive.wdl.core.CaptureCounts",
            "world.thearchive.wdl.core.CaptureState",
            "world.thearchive.wdl.core.CaptureToggleGuard",
            "world.thearchive.wdl.core.CapturedContainers",
            "world.thearchive.wdl.core.ChatCopy",
            "world.thearchive.wdl.core.ConfigOption",
            "world.thearchive.wdl.core.ConfigSchema",
            "world.thearchive.wdl.core.ConfigType",
            "world.thearchive.wdl.core.ConfigValues",
            "world.thearchive.wdl.core.CuratedGameRule",
            "world.thearchive.wdl.core.DownloadMode",
            "world.thearchive.wdl.core.DownloadTarget",
            "world.thearchive.wdl.core.ElapsedTime",
            "world.thearchive.wdl.core.GameRuleResolution",
            "world.thearchive.wdl.core.GameRuleSchema",
            "world.thearchive.wdl.core.HopperLookup",
            "world.thearchive.wdl.core.HudAnchor",
            "world.thearchive.wdl.core.HudConfig",
            "world.thearchive.wdl.core.HudPeekMode",
            "world.thearchive.wdl.core.MarkerHue",
            "world.thearchive.wdl.core.OutlineClamp",
            "world.thearchive.wdl.core.OutlineClass",
            "world.thearchive.wdl.core.OutlineConfig",
            "world.thearchive.wdl.core.OverlayHighlights",
            "world.thearchive.wdl.core.RecaptureMode",
            "world.thearchive.wdl.core.RecoveredCoverage",
            "world.thearchive.wdl.core.RimFace",
            "world.thearchive.wdl.core.SaveFailureComposer",
            "world.thearchive.wdl.core.SaveFailureReason",
            "world.thearchive.wdl.core.SaveProgress",
            "world.thearchive.wdl.core.SaveStage",
            "world.thearchive.wdl.core.SettingsDraft",
            "world.thearchive.wdl.core.SettingsLayout",
            "world.thearchive.wdl.core.TimingWindow",
            "world.thearchive.wdl.core.ToastCopy",
            "world.thearchive.wdl.core.WorldType",
            "world.thearchive.wdl.core.browse.DownloadEntry",
            "world.thearchive.wdl.core.browse.DownloadHealth",
            "world.thearchive.wdl.core.browse.TargetClassification",
            "world.thearchive.wdl.core.browse.WorldIcon",
            "world.thearchive.wdl.core.export.FolderSize",
            "world.thearchive.wdl.core.export.SizeFormatter",
            "world.thearchive.wdl.core.report.DimensionChunks",
            "world.thearchive.wdl.core.report.DownloadCounts",
            "world.thearchive.wdl.core.report.DownloadIdentity",
            "world.thearchive.wdl.core.report.DownloadSession",
            "world.thearchive.wdl.core.report.ReportEnvironment",
            "world.thearchive.wdl.core.update.LatestRelease",
            "world.thearchive.wdl.core.update.Release",
            "world.thearchive.wdl.core.update.SemVer",
            "world.thearchive.wdl.adapter.AdvancementSnapshot",
            "world.thearchive.wdl.adapter.AsyncSaveWriter",
            "world.thearchive.wdl.adapter.CapturedPlayer",
            "world.thearchive.wdl.adapter.ChunkCodec",
            "world.thearchive.wdl.adapter.ChunkSnapshotSource",
            "world.thearchive.wdl.adapter.ClientQueue",
            "world.thearchive.wdl.adapter.ConnectionTee",
            "world.thearchive.wdl.adapter.ContainerCapture",
            "world.thearchive.wdl.adapter.ContainerSink",
            "world.thearchive.wdl.adapter.ContainerSkipHint",
            "world.thearchive.wdl.adapter.ContentsMarker",
            "world.thearchive.wdl.adapter.EntityBuffer",
            "world.thearchive.wdl.adapter.EntityPacketCapture",
            "world.thearchive.wdl.adapter.EntitySink",
            "world.thearchive.wdl.adapter.EquipmentEntry",
            "world.thearchive.wdl.adapter.InteractionCapture",
            "world.thearchive.wdl.adapter.LecternSink",
            "world.thearchive.wdl.adapter.LevelDataWriter",
            "world.thearchive.wdl.adapter.LiveCaptureSession",
            "world.thearchive.wdl.adapter.MapArchive",
            "world.thearchive.wdl.adapter.MapDataWriter",
            "world.thearchive.wdl.adapter.MapSink",
            "world.thearchive.wdl.adapter.MenuChangeTracker",
            "world.thearchive.wdl.adapter.MountMenuReader",
            "world.thearchive.wdl.adapter.OpenClickTracker",
            "world.thearchive.wdl.adapter.OutlineRenderContext",
            "world.thearchive.wdl.adapter.OutlineRim",
            "world.thearchive.wdl.adapter.OutlineTracker",
            "world.thearchive.wdl.adapter.PlayerSink",
            "world.thearchive.wdl.adapter.RegionChunkWriter",
            "world.thearchive.wdl.adapter.RenderSurface",
            "world.thearchive.wdl.adapter.RimRenderer",
            "world.thearchive.wdl.adapter.StashHolder",
            "world.thearchive.wdl.adapter.WorldPaths",
            "world.thearchive.wdl.adapter.CaptureLossLog",
            "world.thearchive.wdl.adapter.CapturedProgress",
            "world.thearchive.wdl.adapter.CompletionPoke",
            "world.thearchive.wdl.adapter.EntityPos",
            "world.thearchive.wdl.adapter.MergeTally",
            "world.thearchive.wdl.adapter.OutlineDrawSet",
            "world.thearchive.wdl.adapter.PacketEntity",
            "world.thearchive.wdl.adapter.SeededMob",
            "world.thearchive.wdl.adapter.VersionAdapter",
            "world.thearchive.wdl.adapter.impl.GameReads",
            "world.thearchive.wdl.adapter.impl.HopperGeometry",
            "world.thearchive.wdl.adapter.impl.HopperLookupImpl",
            "world.thearchive.wdl.adapter.impl.MobDataIds",
            "world.thearchive.wdl.adapter.impl.RenderSurfaceImpl",
            "world.thearchive.wdl.adapter.impl.RimRendererImpl",
            "world.thearchive.wdl.adapter.impl.VersionAdapterImpl");

    // Classes that belong in targetClasses but are not enrolled yet: each is to be added together with the tests that
    // kill its surviving mutants. They are not skipped; each leaves this set when it is enrolled.
    private static final Set<String> NOT_YET_ENROLLED = ImmutableSet.of(
            "world.thearchive.wdl.adapter.DimensionRebind",
            "world.thearchive.wdl.adapter.EntityPacketAccumulator",
            "world.thearchive.wdl.adapter.EntityReconciliation",
            "world.thearchive.wdl.adapter.FrameSlices",
            "world.thearchive.wdl.adapter.HopperMarker",
            "world.thearchive.wdl.adapter.PlayerIds",
            "world.thearchive.wdl.adapter.PlayerProgressWriter",
            "world.thearchive.wdl.adapter.impl.ChunkCodecImpl",
            "world.thearchive.wdl.adapter.impl.ChunkHeightmaps",
            "world.thearchive.wdl.adapter.impl.ContainerSinkImpl",
            "world.thearchive.wdl.adapter.impl.EntityKinds",
            "world.thearchive.wdl.adapter.impl.EntitySinkImpl",
            "world.thearchive.wdl.adapter.impl.LecternSinkImpl",
            "world.thearchive.wdl.adapter.impl.LevelDataWriterImpl",
            "world.thearchive.wdl.adapter.impl.MapSinkImpl",
            "world.thearchive.wdl.adapter.impl.PlayerSinkImpl",
            "world.thearchive.wdl.adapter.impl.VanillaWorldgenRegistries",
            "world.thearchive.wdl.adapter.impl.WorldPathsImpl");

    private static final Map<String, Set<String>> EXCLUDED_METHOD_DECLARERS = ImmutableMap.of(
            "floorSliceSize", ImmutableSet.of("world.thearchive.wdl.core.RecapturePolicy"),
            "addDiscInto", ImmutableSet.of("world.thearchive.wdl.core.CoveredChunkIndex"),
            "hashCode", ImmutableSet.of(
                    "world.thearchive.wdl.adapter.impl.ItemKeys",
                    "world.thearchive.wdl.core.export.RestoreOperation"));

    private static final Pattern EXCLUDED_METHODS_LINE = Pattern
            .compile("excludedMethods\\.set\\(listOf\\(([^)]*)\\)\\)");
    private static final Pattern QUOTED_NAME = Pattern.compile("\"([^\"]+)\"");
    // Literals are matched first, so a string or char literal holding /* or // hides no code after it.
    private static final Pattern COMMENT_OR_LITERAL = Pattern.compile(
            "\"(?:[^\"\\\\\\n]|\\\\.)*\"|'(?:[^'\\\\\\n]|\\\\.)*'|/\\*.*?\\*/|//[^\\n]*", Pattern.DOTALL);

    @Test
    void everyFidelityCandidateIsEnrolledOrAcknowledgedExcluded() {
        Set<String> allowlist = allowlistFromBuildScript();
        assertTrue(
                !allowlist.isEmpty(),
                "No PITest targetClasses FQNs found in " + BUILD_SCRIPT.toAbsolutePath()
                        + ". Did the pitest block move or change shape?");

        Set<String> registry = new TreeSet<>(allowlist);
        registry.addAll(ACKNOWLEDGED_EXCLUDES);
        registry.addAll(NOT_YET_ENROLLED);

        Set<String> unclassified = new TreeSet<>(fidelityCandidates());
        unclassified.removeAll(registry);

        assertTrue(
                unclassified.isEmpty(),
                "Class(es) under core/ or adapter/ are neither enrolled nor acknowledged-excluded. Each must be\n"
                        + "a deliberate choice:\n"
                        + "  - enroll it in pitest targetClasses in common/build.gradle.kts when it has logic on\n"
                        + "    any path to the saved world, a backup, a zip, a restore, or the download's record\n"
                        + "    files and report, or\n"
                        + "  - add it to ACKNOWLEDGED_EXCLUDES in this test when it only stores fields, is an\n"
                        + "    interface, only produces screen text, layout, timing, log lines or the update\n"
                        + "    notice, or cannot be constructed and driven by a unit test.\n"
                        + "Unclassified:\n" + bullets(unclassified));
    }

    @Test
    void noAcknowledgedExcludeIsStale() {
        Set<String> stale = new TreeSet<>(ACKNOWLEDGED_EXCLUDES);
        stale.removeAll(fidelityCandidates());
        assertTrue(
                stale.isEmpty(),
                "ACKNOWLEDGED_EXCLUDES names class(es) that are no longer a class under core/ or adapter/\n"
                        + "(renamed, deleted, or moved). Remove them so the registry stays honest:\n" + bullets(stale));
    }

    @Test
    void noAllowlistEntryIsStale() {
        Set<String> stale = new TreeSet<>(allowlistFromBuildScript());
        stale.removeAll(fidelityCandidates());
        assertTrue(
                stale.isEmpty(),
                "The pitest targetClasses names class(es) PIT would silently never mutate: the FQN matches no\n"
                        + "core/adapter candidate (renamed or misspelled). Fix common/build.gradle.kts:\n"
                        + bullets(stale));
    }

    @Test
    void noNotYetEnrolledEntryIsStale() {
        Set<String> stale = new TreeSet<>(NOT_YET_ENROLLED);
        stale.removeAll(fidelityCandidates());
        assertTrue(
                stale.isEmpty(),
                "NOT_YET_ENROLLED names class(es) that are no longer a class under core/ or adapter/\n"
                        + "(renamed, deleted, or moved). Remove them so the registry stays honest:\n" + bullets(stale));
    }

    @Test
    void enrolledExcludedAndNotYetEnrolledAreDisjoint() {
        Set<String> allowlist = allowlistFromBuildScript();
        Set<String> inTwo = new TreeSet<>();
        inTwo.addAll(intersection(allowlist, ACKNOWLEDGED_EXCLUDES));
        inTwo.addAll(intersection(allowlist, NOT_YET_ENROLLED));
        inTwo.addAll(intersection(ACKNOWLEDGED_EXCLUDES, NOT_YET_ENROLLED));
        assertTrue(
                inTwo.isEmpty(),
                "Class(es) are in more than one of targetClasses, ACKNOWLEDGED_EXCLUDES and NOT_YET_ENROLLED. A\n"
                        + "class is enrolled, acknowledged-excluded or not yet enrolled, never two of these:\n"
                        + bullets(inTwo));
    }

    @Test
    void everyExcludedMethodNameIsDeclaredOnlyWhereListed() {
        Set<String> scriptNames = excludedMethodsFromBuildScript();
        Set<String> mismatchedNames = new TreeSet<>(scriptNames);
        mismatchedNames.addAll(EXCLUDED_METHOD_DECLARERS.keySet());
        mismatchedNames.removeAll(intersection(scriptNames, EXCLUDED_METHOD_DECLARERS.keySet()));
        assertTrue(
                mismatchedNames.isEmpty(),
                "The build script's excludedMethods and EXCLUDED_METHOD_DECLARERS in this test name different\n"
                        + "methods. Add or remove the name in both:\n" + bullets(mismatchedNames));

        Set<String> enrolled = new TreeSet<>(allowlistFromBuildScript());
        enrolled.retainAll(fidelityCandidates());
        Set<String> unlisted = new TreeSet<>();
        Set<String> stale = new TreeSet<>();
        for (Map.Entry<String, Set<String>> entry : EXCLUDED_METHOD_DECLARERS.entrySet()) {
            String name = entry.getKey();
            Pattern declaration = declarationOf(name);
            Set<String> declarers = new TreeSet<>();
            for (String fqn : enrolled) {
                if (declaration.matcher(withoutCommentsAndLiterals(readString(sourceFile(fqn)))).find()) {
                    declarers.add(fqn);
                }
            }
            for (String declarer : declarers) {
                if (!entry.getValue().contains(declarer)) {
                    unlisted.add(declarer + " declares " + name);
                }
            }
            for (String listed : entry.getValue()) {
                if (!declarers.contains(listed)) {
                    stale.add(listed + " no longer declares " + name);
                }
            }
        }
        assertTrue(
                unlisted.isEmpty(),
                "Enrolled class(es) declare a method name the build script's excludedMethods skips in every\n"
                        + "enrolled class, so PIT would never mutate it there. Rename the method, or list the class\n"
                        + "in EXCLUDED_METHOD_DECLARERS with the name's reason for it in the build script's comment:\n"
                        + bullets(unlisted));
        assertTrue(
                stale.isEmpty(),
                "EXCLUDED_METHOD_DECLARERS lists class(es) that are not enrolled or no longer declare the name.\n"
                        + "Remove the entry, and the name from excludedMethods once no class is left for it:\n"
                        + bullets(stale));
    }

    private static Set<String> fidelityCandidates() {
        Set<String> candidates = new TreeSet<>();
        for (Path sourceFolder : ImmutableList.of(CORE_SOURCE, ADAPTER_SOURCE)) {
            for (Path file : javaFilesAtAnyDepth(sourceFolder)) {
                candidates.add(className(file));
            }
        }
        return candidates;
    }

    private static Set<String> allowlistFromBuildScript() {
        String script = withoutCommentLines(readString(BUILD_SCRIPT));
        Matcher matcher = anyDepthTargetClassFqnPattern.matcher(script);
        Set<String> allowlist = new TreeSet<>();
        while (matcher.find()) {
            allowlist.add(matcher.group(1));
        }
        return allowlist;
    }

    private static Set<String> excludedMethodsFromBuildScript() {
        Matcher line = EXCLUDED_METHODS_LINE.matcher(withoutCommentLines(readString(BUILD_SCRIPT)));
        assertTrue(line.find(),
                "No one-line excludedMethods.set(listOf(...)) found in " + BUILD_SCRIPT.toAbsolutePath());
        Matcher name = QUOTED_NAME.matcher(line.group(1));
        Set<String> names = new TreeSet<>();
        while (name.find()) {
            names.add(name.group(1));
        }
        return names;
    }

    // A declaration is the name after a type, with only whitespace between them. A call is preceded by a dot,
    // punctuation or a keyword, never by a type name, and the lookahead keeps a keyword from passing as the type.
    private static Pattern declarationOf(String methodName) {
        return Pattern.compile("(?<![\\w$])(?!(?:return|new|throw|else|case|assert|yield|do)\\b)[\\w$]+"
                + "(?:[ \\t]*<[^;{}()\\n]*>)?(?:[ \\t]*\\[[ \\t]*\\])*\\s+" + Pattern.quote(methodName)
                + "\\s*\\(");
    }

    private static Path sourceFile(String fqn) {
        return SOURCE_ROOT.resolve(fqn.substring(ROOT_PACKAGE.length() + 1).replace('.', '/') + ".java");
    }

    private static String withoutCommentsAndLiterals(String source) {
        return COMMENT_OR_LITERAL.matcher(source).replaceAll(" ");
    }

    private static Set<String> intersection(Set<String> first, Set<String> second) {
        Set<String> both = new TreeSet<>(first);
        both.retainAll(second);
        return both;
    }

    private static List<Path> javaFilesAtAnyDepth(Path sourceFolder) {
        try (Stream<Path> entries = Files.walk(sourceFolder)) {
            return entries
                    .filter(Files::isRegularFile)
                    .filter(path -> {
                        String name = path.getFileName().toString();
                        return name.endsWith(".java") && !name.equals("package-info.java");
                    })
                    .collect(Collectors.toList());
        } catch (IOException e) {
            throw new UncheckedIOException("cannot walk " + sourceFolder.toAbsolutePath(), e);
        }
    }

    private static String className(Path javaFile) {
        String relative = SOURCE_ROOT.relativize(javaFile).toString().replace('\\', '/');
        return ROOT_PACKAGE + "." + relative.substring(0, relative.length() - ".java".length()).replace('/', '.');
    }

    private static String readString(Path file) {
        try {
            return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + file.toAbsolutePath(), e);
        }
    }

    private static String withoutCommentLines(String script) {
        return Stream.of(script.split("\n"))
                .filter(line -> !line.trim().startsWith("//"))
                .collect(Collectors.joining("\n"));
    }

    private static String bullets(Set<String> names) {
        return names.stream().map(name -> "  - " + name).collect(Collectors.joining("\n"));
    }
}
