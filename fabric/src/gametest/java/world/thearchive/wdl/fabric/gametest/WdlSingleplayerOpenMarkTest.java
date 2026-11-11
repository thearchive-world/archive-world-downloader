// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import java.nio.file.Path;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

import world.thearchive.wdl.core.browse.SinglePlayerTaint;

/**
 * A world the game has opened must read as opened whatever it holds, and the builder's default world is flat with no
 * structures.
 */
@SuppressWarnings("UnstableApiUsage")
public class WdlSingleplayerOpenMarkTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        Path saveFolder;
        try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
            saveFolder = singleplayer.getWorldSave().getSaveDirectory();
            SinglePlayerTaint.TaintState whileOpen = SinglePlayerTaint.classify(saveFolder);
            Check.that(whileOpen == SinglePlayerTaint.TaintState.TAINTED,
                    "a world open in singleplayer must read as opened, read " + whileOpen + " for "
                            + saveFolder.toAbsolutePath());
        }
        SinglePlayerTaint.TaintState afterClose = SinglePlayerTaint.classify(saveFolder);
        Check.that(afterClose == SinglePlayerTaint.TaintState.TAINTED,
                "a world closed after a singleplayer open must read as opened, read " + afterClose + " for "
                        + saveFolder.toAbsolutePath());
    }
}
