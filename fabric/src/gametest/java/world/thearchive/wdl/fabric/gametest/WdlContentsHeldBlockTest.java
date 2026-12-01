// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.LecternMenu;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.LecternBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.WdlConfig;

@SuppressWarnings("UnstableApiUsage")
public class WdlContentsHeldBlockTest implements FabricClientGameTest {
    private static final String BOOK = "minecraft:writable_book";

    @Override
    public void runTest(ClientGameTestContext context) {
        try (MultiplayerFixture fixture = MultiplayerFixture.connect(context)) {
            TestServerContext server = fixture.server();
            BlockPos stand = context.computeOnClient(client -> client.player.blockPosition());
            aReopenWithItsContentsHeldKeepsTheEarlierCapture(context, server, stand.offset(0, 0, 2));
            contentsThatArriveLateAreCapturedOnce(context, server, stand.offset(2, 0, 2));
            anEmptyChestWhoseContentsArriveLateIsSaved(context, server, stand.offset(-2, 0, 2));
            aChestOpenedWithEntitiesOffIsSaved(context, server, stand.offset(0, 0, -2));
            aHeldLecternKeepsItsEarlierCapture(context, server, stand.offset(2, 0, -2));
        }
    }

    private static void aReopenWithItsContentsHeldKeepsTheEarlierCapture(ClientGameTestContext context,
            TestServerContext server, BlockPos chest) {
        placeFilledChest(context, server, chest);
        CaptureDriver run = start(context, "wdl-held-reopen", WdlConfig.DEFAULTS);
        open(context, chest);
        ContainerDriver.awaitMenuSlotItem(context, run, Items.DIAMOND);
        run.tickUntil(() -> isCaptured(run, chest), "the chest was not captured on its first open");
        context.runOnClient(client -> client.player.closeContainer());

        try (ContentsHold hold = ContentsHold.install(context)) {
            open(context, chest);
            hold.awaitHeldForOpenMenu(context, run);
            run.tick(5);
            context.runOnClient(client -> client.player.closeContainer());
            hold.release();
            hold.awaitPassed();
            run.tick(2);
        }
        Path save = run.stopAndAwaitSave();

        List<String> items = ContainerDriver.capturedChestItems(save, chest);
        Check.that(items.contains(ContainerDriver.PLANTED_ITEM),
                "a re-open whose contents were held replaced the chest's earlier capture: " + items);
    }

    private static void contentsThatArriveLateAreCapturedOnce(ClientGameTestContext context,
            TestServerContext server, BlockPos chest) {
        placeFilledChest(context, server, chest);
        CaptureDriver run = start(context, "wdl-late-contents", WdlConfig.DEFAULTS);

        try (ContentsHold hold = ContentsHold.install(context)) {
            open(context, chest);
            hold.awaitHeldForOpenMenu(context, run);
            run.tick(5);
            Check.that(!isCaptured(run, chest), "the chest read as captured while its contents were held");
            hold.release();
            ContainerDriver.awaitMenuSlotItem(context, run, Items.DIAMOND);
            run.tickUntil(() -> isCaptured(run, chest), "the chest was not captured once its late contents arrived");
            context.runOnClient(client -> client.player.closeContainer());
        }
        Path save = run.stopAndAwaitSave();

        List<String> items = ContainerDriver.capturedChestItems(save, chest);
        Check.that(items.contains(ContainerDriver.PLANTED_ITEM),
                "the chest whose contents arrived late was saved without them: " + items);
    }

    private static void anEmptyChestWhoseContentsArriveLateIsSaved(ClientGameTestContext context,
            TestServerContext server, BlockPos chest) {
        ContainerDriver.setBlock(server, chest, "minecraft:chest");
        context.waitFor(client -> client.level.getBlockEntity(chest) instanceof ChestBlockEntity);
        ContainerDriver.aimEyesAt(context, ContainerDriver.center(chest));
        CaptureDriver run = start(context, "wdl-late-empty", WdlConfig.DEFAULTS);
        Check.that(context.computeOnClient(client -> client.player.getInventory().isEmpty()),
                "the player's inventory is not empty: the contents packet replaces every non-empty slot's stack with a"
                        + " new object, so a change tracker placed before the gate would still see a change and this"
                        + " test would pass on a misplaced gate");

        try (ContentsHold hold = ContentsHold.install(context)) {
            open(context, chest);
            hold.awaitHeldForOpenMenu(context, run);
            run.tick(5);
            Check.that(!isCaptured(run, chest), "the empty chest read as captured while its contents were held");
            hold.release();
            hold.awaitPassed();
            run.tickUntil(() -> isCaptured(run, chest),
                    "the empty chest was not captured once its late contents arrived");
            context.runOnClient(client -> client.player.closeContainer());
        }
        Path save = run.stopAndAwaitSave();

        Check.that(!ContainerDriver.capturedChestHasItemList(save, chest),
                "the empty chest whose contents arrived late was not saved as seen empty");
    }

    private static void aChestOpenedWithEntitiesOffIsSaved(ClientGameTestContext context, TestServerContext server,
            BlockPos chest) {
        Properties entitiesOff = new Properties();
        entitiesOff.setProperty("captureEntities", "false");
        placeFilledChest(context, server, chest);
        CaptureDriver run = start(context, "wdl-entities-off-chest", WdlConfig.parse(entitiesOff));

        open(context, chest);
        ContainerDriver.awaitMenuSlotItem(context, run, Items.DIAMOND);
        run.tickUntil(() -> isCaptured(run, chest), "the chest was not captured with entity capture off");
        context.runOnClient(client -> client.player.closeContainer());
        Path save = run.stopAndAwaitSave();

        List<String> items = ContainerDriver.capturedChestItems(save, chest);
        Check.that(items.contains(ContainerDriver.PLANTED_ITEM),
                "the chest opened with entity capture off was saved without its planted item: " + items);
    }

    private static void aHeldLecternKeepsItsEarlierCapture(ClientGameTestContext context, TestServerContext server,
            BlockPos lectern) {
        String at = lectern.getX() + " " + lectern.getY() + " " + lectern.getZ();
        server.runCommand("setblock " + at + " minecraft:lectern[facing=north,has_book=true]");
        server.runCommand("data merge block " + at + " {Book:{id:\"" + BOOK + "\",count:1,"
                + "components:{\"minecraft:writable_book_content\":{pages:[{raw:\"wdl held lectern\"}]}}}}");
        context.waitFor(client -> hasBook(client.level.getBlockState(lectern)));
        ContainerDriver.aimEyesAt(context, ContainerDriver.center(lectern));
        CaptureDriver run = start(context, "wdl-held-lectern", WdlConfig.DEFAULTS);

        open(context, lectern);
        ContainerDriver.awaitMenuReady(context, run,
                client -> client.player.containerMenu instanceof LecternMenu menu && !menu.getBook().isEmpty(),
                "lectern book");
        run.tickUntil(() -> isCaptured(run, lectern), "the lectern was not captured on its first open");
        context.runOnClient(client -> client.player.closeContainer());

        try (ContentsHold hold = ContentsHold.install(context)) {
            open(context, lectern);
            hold.awaitHeldForOpenMenu(context, run);
            run.tick(5);
            context.runOnClient(client -> client.player.closeContainer());
            hold.drop();
            run.tick(3);
        }
        Path save = run.stopAndAwaitSave();

        CompoundTag chunk = CaptureReadback.readChunk(save, ChunkPos.containing(lectern))
                .orElseThrow(() -> new AssertionError("captured chunk for lectern " + lectern + " is missing"));
        CompoundTag blockEntity = CaptureReadback.blockEntityAt(chunk, lectern)
                .orElseThrow(() -> new AssertionError("no lectern block entity at " + lectern + " in the chunk"));
        String book = blockEntity.getCompoundOrEmpty("Book").getStringOr("id", "");
        Check.that(book.equals(BOOK), "a re-open whose contents were held lost the lectern's earlier captured book: "
                + blockEntity);
    }

    private static void placeFilledChest(ClientGameTestContext context, TestServerContext server, BlockPos chest) {
        ContainerDriver.placeFilledChest(server, chest);
        context.waitFor(client -> client.level.getBlockEntity(chest) instanceof ChestBlockEntity);
        ContainerDriver.aimEyesAt(context, ContainerDriver.center(chest));
    }

    private static CaptureDriver start(ClientGameTestContext context, String folder, WdlConfig config) {
        CaptureDriver run = CaptureDriver.start(context, new DownloadTarget(folder, folder, DownloadMode.NEW), config);
        run.tick(5);
        return run;
    }

    private static void open(ClientGameTestContext context, BlockPos block) {
        ContainerDriver.awaitCrosshair(context, client -> ContainerDriver.isLookingAt(client, block), "block " + block);
        context.runOnClient(client -> {
            client.hitResult = client.player.raycastHitResult(1.0f, client.getCameraEntity());
            Check.that(ContainerDriver.isLookingAt(client, block),
                    "crosshair drifted off " + block + " before opening: " + client.hitResult);
            client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, (BlockHitResult) client.hitResult);
        });
    }

    private static boolean isCaptured(CaptureDriver run, BlockPos block) {
        return run.isCaptured(captured -> captured.containsBlock(block.asLong()));
    }

    private static boolean hasBook(BlockState state) {
        return state.hasProperty(LecternBlock.HAS_BOOK) && state.getValue(LecternBlock.HAS_BOOK);
    }
}
