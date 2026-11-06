// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.client.multiplayer.ClientLevel;

import world.thearchive.wdl.core.CaptureState;
import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.WdlConfig;

@SuppressWarnings("UnstableApiUsage")
public class WdlReconfigureKeepsRecordingTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (MultiplayerFixture fixture = MultiplayerFixture.connect(context)) {
            fixture.clientWorld().waitForChunksDownload();
            CaptureDriver run = CaptureDriver.start(context,
                    new DownloadTarget("wdl-reconfigure-keeps-recording", "wdl-reconfigure-keeps-recording",
                            DownloadMode.NEW),
                    WdlConfig.DEFAULTS);
            run.armDisconnectAutoStop();
            run.tick(20);

            ClientLevel before = context.computeOnClient(client -> client.level);
            fixture.server().runOnServer(
                    server -> ServerPlayNetworking.reconfigure(server.getPlayerList().getPlayers().get(0)));
            context.waitFor(client -> client.level != null && client.level != before);
            run.tick(20);
            Check.that(run.state() == CaptureState.RECORDING,
                    "the reconfiguration stopped the download, which is now " + run.state());

            run.stopAndAwaitSave();
        }
    }
}
