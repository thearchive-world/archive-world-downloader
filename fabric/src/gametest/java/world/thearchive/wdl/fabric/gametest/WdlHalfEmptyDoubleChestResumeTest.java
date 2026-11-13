// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import java.nio.file.Path;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.BlockHitResult;

import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.MarkerHue;
import world.thearchive.wdl.core.WdlConfig;

@SuppressWarnings("UnstableApiUsage")
public class WdlHalfEmptyDoubleChestResumeTest implements FabricClientGameTest {
    private static final String FOLDER = "wdl-half-empty-double-chest";
    private static final int SCAN_TIMEOUT_TICKS = 200;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (MultiplayerFixture fixture = MultiplayerFixture.connect(context)) {
            TestServerContext server = fixture.server();
            SaveFixture.reset(context.computeOnClient(client -> client.getLevelSource().getBaseDir()), FOLDER);

            BlockPos stand = context.computeOnClient(client -> client.player.blockPosition());
            BlockPos leftHalf = new BlockPos(stand.getX(), stand.getY(), stand.getZ() + 2);
            BlockPos rightHalf = new BlockPos(stand.getX() + 1, stand.getY(), stand.getZ() + 2);
            ContainerDriver.setBlock(server, leftHalf, "minecraft:chest[facing=north,type=left]");
            ContainerDriver.setBlock(server, rightHalf, "minecraft:chest[facing=north,type=right]");
            server.runCommand("item replace block " + rightHalf.getX() + " " + rightHalf.getY() + " "
                    + rightHalf.getZ() + " container.0 with minecraft:emerald 7");
            context.waitFor(client -> client.level.getBlockEntity(leftHalf) instanceof ChestBlockEntity
                    && client.level.getBlockEntity(rightHalf) instanceof ChestBlockEntity);

            ContainerDriver.aimEyesAt(context, ContainerDriver.center(leftHalf));
            ContainerDriver.awaitCrosshair(context, client -> ContainerDriver.isLookingAt(client, leftHalf),
                    "double chest " + leftHalf);
            CaptureDriver earlier = CaptureDriver.start(context,
                    new DownloadTarget(FOLDER, FOLDER, DownloadMode.NEW), WdlConfig.DEFAULTS);
            earlier.tick(5);
            context.runOnClient(client -> {
                client.hitResult = client.player.raycastHitResult(1.0f, client.getCameraEntity());
                Check.that(ContainerDriver.isLookingAt(client, leftHalf),
                        "crosshair drifted off the double chest before opening: " + client.hitResult);
                client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, (BlockHitResult) client.hitResult);
            });
            // Slots 0..26 of the 54-slot menu are the RIGHT half, so slot 0 holds the emerald once the contents sync.
            ContainerDriver.awaitMenuSlotItem(context, earlier, Items.EMERALD);
            earlier.tick(5);
            context.runOnClient(client -> client.player.closeContainer());
            earlier.tick(3);
            Path saveRoot = earlier.stopAndAwaitSave();

            Check.that(!ContainerDriver.capturedChestHasItemList(saveRoot, leftHalf),
                    "the empty LEFT half was saved with an item list, so a resume cannot tell it was opened");
            List<String> rightItems = ContainerDriver.capturedChestItems(saveRoot, rightHalf);
            Check.that(rightItems.contains("minecraft:emerald"),
                    "the RIGHT half's planted emerald is absent from its saved Items: " + rightItems);

            MarkerHue recoveredHue = WdlConfig.DEFAULTS.outline().recoveredColor();
            CaptureDriver resumed = CaptureDriver.start(context,
                    new DownloadTarget(FOLDER, FOLDER, DownloadMode.RESUME), WdlConfig.DEFAULTS);
            MarkerHue pairHue = null;
            for (int tick = 0; tick < SCAN_TIMEOUT_TICKS && pairHue != recoveredHue; tick++) {
                resumed.tick(1);
                pairHue = resumed.pairRimHue(leftHalf, rightHalf);
            }
            Check.that(pairHue == recoveredHue, "the resume read the pair opened with one half empty as " + pairHue
                    + " within " + SCAN_TIMEOUT_TICKS + " ticks, not the recovered " + recoveredHue);
            resumed.stopAndAwaitSave();
        }
    }
}
