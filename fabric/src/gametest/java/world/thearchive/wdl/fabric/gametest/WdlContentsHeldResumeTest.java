// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.BlockHitResult;

import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.MarkerHue;
import world.thearchive.wdl.core.WdlConfig;

@SuppressWarnings("UnstableApiUsage")
public class WdlContentsHeldResumeTest implements FabricClientGameTest {
    private static final String FOLDER = "wdl-contents-held-resume";
    private static final String RESUME_MARKER = "minecraft:gold_block";

    @Override
    public void runTest(ClientGameTestContext context) {
        try (MultiplayerFixture fixture = MultiplayerFixture.connect(context)) {
            TestServerContext server = fixture.server();
            SaveFixture.reset(context.computeOnClient(client -> client.getLevelSource().getBaseDir()), FOLDER);

            BlockPos stand = context.computeOnClient(client -> client.player.blockPosition());
            BlockPos chest = new BlockPos(stand.getX(), stand.getY(), stand.getZ() + 2);
            ChunkPos chestChunk = ChunkPos.containing(chest);
            ContainerDriver.placeFilledChest(server, chest);
            context.waitFor(client -> client.level.getBlockEntity(chest) instanceof ChestBlockEntity);
            ContainerDriver.aimEyesAt(context, ContainerDriver.center(chest));

            CaptureDriver earlier = CaptureDriver.start(context,
                    new DownloadTarget(FOLDER, FOLDER, DownloadMode.NEW), WdlConfig.DEFAULTS);
            earlier.tick(5);
            open(context, chest);
            ContainerDriver.awaitMenuSlotItem(context, earlier, Items.DIAMOND);
            earlier.tick(5);
            context.runOnClient(client -> client.player.closeContainer());
            earlier.tick(3);
            Path earlierSave = earlier.stopAndAwaitSave();
            List<String> earlierItems = ContainerDriver.capturedChestItems(earlierSave, chest);
            Check.that(earlierItems.contains(ContainerDriver.PLANTED_ITEM),
                    "the first download did not save the opened chest's planted item: " + earlierItems);

            BlockPos marker = new BlockPos(chestChunk.getMinBlockX() + 8, 80, chestChunk.getMinBlockZ() + 8);
            server.runOnServer(minecraftServer -> minecraftServer.overworld().setBlock(marker,
                    Blocks.GOLD_BLOCK.defaultBlockState(), 3));
            context.waitFor(client -> client.level.getBlockState(marker).is(Blocks.GOLD_BLOCK));

            MarkerHue recoveredHue = WdlConfig.DEFAULTS.outline().recoveredColor();
            CaptureDriver resumed = CaptureDriver.start(context,
                    new DownloadTarget(FOLDER, FOLDER, DownloadMode.RESUME), WdlConfig.DEFAULTS);
            resumed.tickUntil(() -> resumed.blockRimHue(chest) == recoveredHue,
                    () -> "the resume never read the earlier download's chest as " + recoveredHue + ", it reads "
                            + resumed.blockRimHue(chest));

            boolean captured;
            MarkerHue heldHue;
            try (ContentsHold hold = ContentsHold.install(context)) {
                open(context, chest);
                hold.awaitHeldForOpenMenu(context, resumed);
                resumed.tick(5);
                List<String> shown = context.computeOnClient(WdlContentsHeldResumeTest::containerSlotItems);
                Check.that(shown.isEmpty(), "the open menu shows items though its contents are held: " + shown);
                captured = resumed.isCaptured(containers -> containers.containsBlock(chest.asLong()));
                heldHue = resumed.blockRimHue(chest);
                context.runOnClient(client -> client.player.closeContainer());
                hold.drop();
                resumed.tick(3);
            }
            Path resumedSave = resumed.stopAndAwaitSave();

            List<String> items = ContainerDriver.capturedChestItems(resumedSave, chest);
            Check.that(items.contains(ContainerDriver.PLANTED_ITEM),
                    "the held open saved the chest empty over the earlier download's save: " + items);
            boolean rewritten = CaptureReadback.readChunk(resumedSave, chestChunk)
                    .map(tag -> CaptureReadback.paletteBlockNames(tag).contains(RESUME_MARKER))
                    .orElse(false);
            Check.that(rewritten, "the resume did not write the chest's chunk again (the resume-only marker is "
                    + "absent), so the carry rule did not run");
            Check.that(!captured, "the chest read as captured while its contents were held");
            Check.that(heldHue == recoveredHue, "the chest read " + heldHue + " while its contents were held, not the "
                    + "recovered " + recoveredHue);
        }
    }

    private static void open(ClientGameTestContext context, BlockPos chest) {
        ContainerDriver.awaitCrosshair(context, client -> ContainerDriver.isLookingAt(client, chest), "chest " + chest);
        context.runOnClient(client -> {
            client.hitResult = client.player.raycastHitResult(1.0f, client.getCameraEntity());
            Check.that(ContainerDriver.isLookingAt(client, chest),
                    "crosshair drifted off the chest before opening: " + client.hitResult);
            client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, (BlockHitResult) client.hitResult);
        });
    }

    private static List<String> containerSlotItems(Minecraft client) {
        List<String> items = new ArrayList<>();
        for (Slot slot : client.player.containerMenu.slots) {
            if (slot.container != client.player.getInventory() && slot.hasItem()) {
                items.add(slot.getItem().toString());
            }
        }
        return items;
    }
}
