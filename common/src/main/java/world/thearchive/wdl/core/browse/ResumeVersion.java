// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core.browse;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.core.report.DownloadReportLog;
import world.thearchive.wdl.core.report.DownloadSession;
import world.thearchive.wdl.core.report.ReportEnvironment;

/** Tells whether a download folder's own record names a different game version than the one running. */
public final class ResumeVersion {
    private ResumeVersion() {}

    /**
     * The game version the newest session in {@code saveFolder}'s record was made with when it differs from
     * {@code runningVersion}, so the resume must be refused; null when the names match or the record cannot say.
     */
    public static @Nullable String refusingVersion(Path saveFolder, String runningVersion) {
        List<DownloadSession> downloads;
        try {
            downloads = DownloadReportLog.readDownloads(saveFolder);
        } catch (IOException e) {
            return null;
        }
        if (downloads.isEmpty()) {
            return null;
        }
        ReportEnvironment environment = downloads.get(downloads.size() - 1).environment();
        if (environment == null || environment.minecraftVersion().isEmpty()) {
            return null;
        }
        String madeWith = environment.minecraftVersion();
        return madeWith.equals(runningVersion) ? null : madeWith;
    }
}
