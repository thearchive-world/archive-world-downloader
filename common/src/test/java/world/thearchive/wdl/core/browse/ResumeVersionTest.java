// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core.browse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.Collections;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import world.thearchive.wdl.core.report.DimensionChunks;
import world.thearchive.wdl.core.report.DownloadCounts;
import world.thearchive.wdl.core.report.DownloadReportLog;
import world.thearchive.wdl.core.report.DownloadReportStore;
import world.thearchive.wdl.core.report.ReportEnvironment;
import world.thearchive.wdl.core.report.SaveChunks;
import world.thearchive.wdl.testsupport.ReportFixtures;

class ResumeVersionTest {
    @Test
    void sameNameAllows(@TempDir Path folder) throws IOException {
        appendCompleted(folder, "a", "26.3");
        assertNull(ResumeVersion.refusingVersion(folder, "26.3"));
    }

    @Test
    void newerRunningGameRefusesWithTheRecordedName(@TempDir Path folder) throws IOException {
        appendCompleted(folder, "a", "1.21.11");
        assertEquals("1.21.11", ResumeVersion.refusingVersion(folder, "26.3"));
    }

    @Test
    void olderRunningGameRefuses(@TempDir Path folder) throws IOException {
        appendCompleted(folder, "a", "26.3");
        assertEquals("26.3", ResumeVersion.refusingVersion(folder, "26.2"));
    }

    @Test
    void newestCompletedSessionDecides(@TempDir Path folder) throws IOException {
        appendCompleted(folder, "a", "26.2");
        appendCompleted(folder, "b", "26.3");
        assertNull(ResumeVersion.refusingVersion(folder, "26.3"));
    }

    @Test
    void pendingSessionDecides(@TempDir Path folder) throws IOException {
        appendCompleted(folder, "a", "26.2");
        DownloadReportLog.append(DownloadReportStore.pendingFile(folder), DownloadReportLog.pendingLine(
                ReportFixtures.identity("b", "survival.thearchive.world", "", "Downloaded World"),
                environment("26.3"), ReportFixtures.settings()));
        assertNull(ResumeVersion.refusingVersion(folder, "26.3"));
        assertEquals("26.3", ResumeVersion.refusingVersion(folder, "26.2"));
    }

    @Test
    void emptyNewestNameAllows(@TempDir Path folder) throws IOException {
        appendCompleted(folder, "a", "26.2");
        appendCompleted(folder, "b", "");
        assertNull(ResumeVersion.refusingVersion(folder, "26.3"));
    }

    @Test
    void missingNewestEnvironmentAllows(@TempDir Path folder) throws IOException {
        appendCompleted(folder, "a", "26.2");
        DownloadReportLog.append(DownloadReportStore.pendingFile(folder), DownloadReportLog.pendingLine(
                ReportFixtures.identity("b", "survival.thearchive.world", "", "Downloaded World"), null,
                ReportFixtures.settings()));
        assertNull(ResumeVersion.refusingVersion(folder, "26.3"));
    }

    @Test
    void unreadableRecordAllows(@TempDir Path folder) throws IOException {
        appendCompleted(folder, "a", "26.2");
        Files.write(DownloadReportStore.machineFile(folder), new byte[] { (byte) 0xC3 },
                StandardOpenOption.APPEND);
        assertNull(ResumeVersion.refusingVersion(folder, "26.3"));
    }

    @Test
    void emptyPendingWithNoRecordAllows(@TempDir Path folder) throws IOException {
        Path pending = DownloadReportStore.pendingFile(folder);
        Files.createDirectories(pending.getParent());
        Files.write(pending, new byte[0]);
        assertNull(ResumeVersion.refusingVersion(folder, "26.3"));
    }

    @Test
    void noRecordAllows(@TempDir Path folder) {
        assertNull(ResumeVersion.refusingVersion(folder, "26.3"));
    }

    private static void appendCompleted(Path folder, String id, String minecraftVersion) throws IOException {
        DownloadReportLog.append(DownloadReportStore.machineFile(folder), DownloadReportLog.completedLine(
                ReportFixtures.identity(id, "survival.thearchive.world", "", "Downloaded World"),
                environment(minecraftVersion), ReportFixtures.settings(), Instant.parse("2026-07-24T00:00:00Z"),
                new DownloadCounts(10, 5, 2), new SaveChunks(10, Collections.<DimensionChunks>emptyList()),
                Collections.<String, Integer>emptyMap()));
    }

    private static ReportEnvironment environment(String minecraftVersion) {
        return new ReportEnvironment("Paper", 8, "overworld", minecraftVersion, "1.0.0-SNAPSHOT");
    }
}
