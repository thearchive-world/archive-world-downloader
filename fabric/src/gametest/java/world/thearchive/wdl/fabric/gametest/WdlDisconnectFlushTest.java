// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import org.apache.logging.log4j.Level;

import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.WdlConfig;
import world.thearchive.wdl.core.report.DownloadReportLog;
import world.thearchive.wdl.core.report.DownloadSession;

/**
 * Disconnect axis: a download still recording when the player leaves must save with the player record. The leave-time
 * stop runs on the client thread before the client tears down its world and player, so the finish reads both and the
 * record must be present.
 *
 * <p>Do not replace the fixture's own close with a hand-called auto-stop: the close takes the real Disconnect-button
 * leave, and a hand-called stop would pass without exercising it.
 */
@SuppressWarnings("UnstableApiUsage")
public class WdlDisconnectFlushTest implements FabricClientGameTest {
    private static final String BRIDGE_LOGGER = "world.thearchive.wdl.fabric.FabricPlatformBridge";
    private static final String CAUGHT_LATE = "caught late";

    @Override
    public void runTest(ClientGameTestContext context) {
        try (LogCapture bridgeLog = new LogCapture(BRIDGE_LOGGER)) {
            CaptureDriver run;
            try (MultiplayerFixture fixture = MultiplayerFixture.connect(context)) {
                fixture.clientWorld().waitForChunksDownload();
                run = CaptureDriver.start(context,
                        new DownloadTarget("wdl-disconnect-flush", "wdl-disconnect-flush", DownloadMode.NEW),
                        WdlConfig.DEFAULTS);
                run.armDisconnectAutoStop();
                // The capture ticks run before the close so the download has chunks: one that captured nothing exits
                // the finish before the player record is ever read.
                run.tick(20);
            }
            Path saveRoot = run.awaitSaveAfterDisconnect();
            completionRecord(saveRoot);

            String clientThread = context.computeOnClient(client -> Thread.currentThread().getName());
            Check.that(clientThread.equals(run.firstDisconnectThread()),
                    "the leave-time stop ran on thread " + run.firstDisconnectThread() + ", not on the client thread "
                            + clientThread + ", so it raced the client's teardown");
            Check.that(run.firstDisconnectHadLevel() && run.firstDisconnectHadPlayer(),
                    "the leave-time stop ran after the client cleared its world or player (level set: "
                            + run.firstDisconnectHadLevel() + ", player set: " + run.firstDisconnectHadPlayer()
                            + "), so the finish could not read the player");
            Check.that(hasPlayerRecord(saveRoot), "the download flushed at disconnect kept no player record, so the "
                    + "save opens at its default spawn with none of the player state");
            Check.that(run.disconnectRuns() == 1, "one leave ran the disconnect hook " + run.disconnectRuns()
                    + " times, so the writer hold was taken more than once");
            List<String> caughtLate = bridgeLog.events().stream()
                    .filter(event -> event.getLevel() == Level.INFO)
                    .map(event -> event.getMessage().getFormattedMessage())
                    .filter(message -> message.contains(CAUGHT_LATE))
                    .toList();
            Check.that(caughtLate.isEmpty(), "the leave was caught late at a tick end rather than inside the client's "
                    + "teardown: " + caughtLate);
        }
    }

    static boolean hasPlayerRecord(Path saveRoot) {
        Path dataDirectory = saveRoot.resolve("players").resolve("data");
        if (!Files.isDirectory(dataDirectory)) {
            return false;
        }
        try (Stream<Path> files = Files.list(dataDirectory)) {
            return files.anyMatch(file -> file.getFileName().toString().endsWith(".dat"));
        } catch (IOException e) {
            throw new RuntimeException("failed reading players/data under " + saveRoot, e);
        }
    }

    static DownloadSession completionRecord(Path saveRoot) {
        List<DownloadSession> downloads;
        try {
            downloads = DownloadReportLog.readDownloads(saveRoot);
        } catch (IOException e) {
            throw new RuntimeException("failed reading the download record under " + saveRoot, e);
        }
        Check.that(!downloads.isEmpty(), "the disconnect flush wrote no download record at all under " + saveRoot);
        DownloadSession recorded = downloads.get(downloads.size() - 1);
        Check.that(recorded.isComplete(),
                "the disconnect flush left its record interrupted rather than completed, so the save reached no "
                        + "terminal state");
        return recorded;
    }
}
