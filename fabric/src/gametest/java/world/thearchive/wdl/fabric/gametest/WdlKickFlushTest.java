// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import java.nio.file.Path;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import org.apache.logging.log4j.Level;

import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.WdlConfig;

@SuppressWarnings("UnstableApiUsage")
public class WdlKickFlushTest implements FabricClientGameTest {
    private static final String BRIDGE_LOGGER = "world.thearchive.wdl.fabric.FabricPlatformBridge";
    private static final String CAUGHT_LATE = "caught late";

    @Override
    public void runTest(ClientGameTestContext context) {
        try (LogCapture bridgeLog = new LogCapture(BRIDGE_LOGGER)) {
            MultiplayerFixture fixture = MultiplayerFixture.connect(context);
            fixture.clientWorld().waitForChunksDownload();
            CaptureDriver run = CaptureDriver.start(context,
                    new DownloadTarget("wdl-kick-flush", "wdl-kick-flush", DownloadMode.NEW), WdlConfig.DEFAULTS);
            run.armDisconnectAutoStop();
            run.tick(20);
            fixture.server().runCommand("kick @a");
            fixture.closeAfterKick(context);
            Path saveRoot = run.awaitSaveAfterDisconnect();
            WdlDisconnectFlushTest.completionRecord(saveRoot);

            String clientThread = context.computeOnClient(client -> Thread.currentThread().getName());
            Check.that(clientThread.equals(run.firstDisconnectThread()),
                    "the kick's stop ran on thread " + run.firstDisconnectThread() + ", not on the client thread "
                            + clientThread + ", so it raced the client's teardown");
            Check.that(run.firstDisconnectHadLevel() && run.firstDisconnectHadPlayer(),
                    "the kick's stop ran after the client cleared its world or player (level set: "
                            + run.firstDisconnectHadLevel() + ", player set: " + run.firstDisconnectHadPlayer()
                            + "), so the finish could not read the player");
            Check.that(WdlDisconnectFlushTest.hasPlayerRecord(saveRoot), "the download flushed at the kick kept no "
                    + "player record, so the save opens at its default spawn with none of the player state");
            Check.that(run.disconnectRuns() == 1, "one kick ran the disconnect hook " + run.disconnectRuns()
                    + " times, so the writer hold was taken more than once");
            List<String> caughtLate = bridgeLog.events().stream()
                    .filter(event -> event.getLevel() == Level.INFO)
                    .map(event -> event.getMessage().getFormattedMessage())
                    .filter(message -> message.contains(CAUGHT_LATE))
                    .toList();
            Check.that(caughtLate.isEmpty(), "the kick was caught late at a tick end rather than inside the client's "
                    + "teardown: " + caughtLate);
        }
    }
}
