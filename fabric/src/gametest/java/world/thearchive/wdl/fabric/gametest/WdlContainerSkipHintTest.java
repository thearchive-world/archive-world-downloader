// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.animal.equine.AbstractChestedHorse;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.HorseInventoryMenu;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.MarkerHue;
import world.thearchive.wdl.core.WdlConfig;

@SuppressWarnings("UnstableApiUsage")
public class WdlContainerSkipHintTest implements FabricClientGameTest {
    private static final String FOLDER = "wdl-container-skip-hint";
    private static final int PAST_CLICK_WINDOW_TICKS = 401;
    private static final int DUD_CLICK_DELAY_TICKS = 200;
    private static final int INSIDE_CLICK_WINDOW_TICKS = 340;
    private static final int READY_SLACK_TICKS = 10;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (MultiplayerFixture fixture = MultiplayerFixture.connect(context)) {
            TestServerContext server = fixture.server();

            BlockPos stand = context.computeOnClient(client -> client.player.blockPosition());
            BlockPos boxed = stand.offset(0, 0, -2);
            BlockPos skipped = stand.offset(0, 0, 2);
            BlockPos fresh = stand.offset(2, 0, 2);
            BlockPos leftHalf = stand.offset(-3, 0, 2);
            BlockPos rightHalf = stand.offset(-2, 0, 2);
            BlockPos craftingTable = stand.offset(-2, 0, -2);
            Vec3 donkey = new Vec3(stand.getX() + 2.5, stand.getY(), stand.getZ() - 1.5);

            ContainerDriver.setBlock(server, boxed, "minecraft:shulker_box");
            ContainerDriver.setBlock(server, boxed.above(), "minecraft:stone");
            ContainerDriver.placeFilledChest(server, skipped);
            ContainerDriver.placeFilledChest(server, fresh);
            // facing=north joins the halves along +X, the LEFT half's partner one block east.
            ContainerDriver.setBlock(server, leftHalf, "minecraft:chest[facing=north,type=left]");
            ContainerDriver.setBlock(server, rightHalf, "minecraft:chest[facing=north,type=right]");
            ContainerDriver.setBlock(server, craftingTable, "minecraft:crafting_table");
            server.runCommand("summon minecraft:donkey " + donkey.x + " " + donkey.y + " " + donkey.z
                    + " {Tame:1b,ChestedHorse:1b,NoAI:1b}");
            context.waitFor(client -> client.level.getBlockEntity(boxed) instanceof ShulkerBoxBlockEntity
                    && client.level.getBlockState(boxed.above()).is(Blocks.STONE)
                    && client.level.getBlockEntity(skipped) instanceof ChestBlockEntity
                    && client.level.getBlockEntity(fresh) instanceof ChestBlockEntity
                    && client.level.getBlockEntity(leftHalf) instanceof ChestBlockEntity
                    && client.level.getBlockEntity(rightHalf) instanceof ChestBlockEntity
                    && client.level.getBlockState(craftingTable).is(Blocks.CRAFTING_TABLE)
                    && client.level.getEntities((Entity) null, client.player.getBoundingBox().inflate(8)).stream()
                            .anyMatch(AbstractChestedHorse.class::isInstance));

            WdlConfig config = WdlConfig.DEFAULTS;
            MarkerHue unsavedHue = config.outline().unscannedColor();
            MarkerHue skippedHue = config.outline().skippedColor();
            String skipTitle = resolved("wdl.toast.container_skipped.title");
            CaptureDriver run = CaptureDriver.start(context, new DownloadTarget(FOLDER, FOLDER, DownloadMode.NEW),
                    config);
            run.tick(5);

            clearToasts(context);
            clickBoxedShulkerBox(context, boxed);
            clickBlock(context, skipped, "chest " + skipped);
            ContainerDriver.awaitMenuSlotItem(context, run, Items.DIAMOND);
            run.tick(5);
            String skipToast = latestToast(context);
            Check.that(skipToast != null && skipToast.contains(skipTitle), "opening " + skipped + " after the boxed "
                    + "Shulker Box raised no skip toast; the latest toast reads " + skipToast);
            Check.that(!run.isCaptured(captured -> captured.containsBlock(skipped.asLong())),
                    "the skipped chest entered the captured-set: " + skipped);
            MarkerHue skippedOpenHue = run.blockRimHue(skipped);
            Check.that(skippedOpenHue == unsavedHue, "the skipped chest reads " + skippedOpenHue + " at " + skipped
                    + " while its click window runs, not the unsaved " + unsavedHue);
            close(context);
            run.tick(3);

            run.tick(DUD_CLICK_DELAY_TICKS);
            clickBoxedShulkerBox(context, boxed);
            run.tick(INSIDE_CLICK_WINDOW_TICKS);
            MarkerHue waitingHue = run.blockRimHue(skipped);
            Check.that(waitingHue == unsavedHue, "the skipped chest reads " + waitingHue + " at " + skipped + " "
                    + INSIDE_CLICK_WINDOW_TICKS + " ticks after a later click, not the unsaved " + unsavedHue);
            run.tick(PAST_CLICK_WINDOW_TICKS - INSIDE_CLICK_WINDOW_TICKS);
            for (int tick = 0; tick < READY_SLACK_TICKS && run.blockRimHue(skipped) != skippedHue; tick++) {
                run.tick(1);
            }
            MarkerHue readyHue = run.blockRimHue(skipped);
            Check.that(readyHue == skippedHue, "the skipped chest at " + skipped + " reads " + readyHue + " "
                    + (PAST_CLICK_WINDOW_TICKS + READY_SLACK_TICKS) + " ticks after the last click, not the skipped "
                    + skippedHue);

            clickBlock(context, skipped, "chest " + skipped);
            run.tick(1);
            MarkerHue reclickedHue = run.blockRimHue(skipped);
            Check.that(reclickedHue == unsavedHue, "clicking the skipped chest again left it reading " + reclickedHue
                    + " at " + skipped + " before its window, not the unsaved " + unsavedHue);
            ContainerDriver.awaitMenuSlotItem(context, run, Items.DIAMOND);
            run.tickUntil(() -> run.isCaptured(captured -> captured.containsBlock(skipped.asLong())),
                    "the skipped chest was not captured when opened again at " + skipped);
            close(context);
            run.tick(3);

            clickBlock(context, fresh, "chest " + fresh);
            ContainerDriver.awaitMenuSlotItem(context, run, Items.DIAMOND);
            run.tickUntil(() -> run.isCaptured(captured -> captured.containsBlock(fresh.asLong())),
                    "the next new chest was not captured on its first open at " + fresh);
            close(context);
            run.tick(3);

            BlockPos lowerHalf = leftHalf.asLong() < rightHalf.asLong() ? leftHalf : rightHalf;
            BlockPos higherHalf = lowerHalf.equals(leftHalf) ? rightHalf : leftHalf;
            clearToasts(context);
            clickBoxedShulkerBox(context, boxed);
            clickBlock(context, higherHalf, "double chest half " + higherHalf);
            ContainerDriver.awaitMenuReady(context, run,
                    client -> client.player.containerMenu instanceof ChestMenu menu && menu.getRowCount() == 6,
                    "double chest menu");
            run.tick(5);
            String pairToast = latestToast(context);
            Check.that(pairToast != null && pairToast.contains(skipTitle), "opening the double chest through its "
                    + "higher-key half " + higherHalf + " raised no skip toast; the latest toast reads " + pairToast);
            close(context);
            run.tick(3);
            run.tick(PAST_CLICK_WINDOW_TICKS);
            run.tickUntil(() -> run.pairRimHue(lowerHalf, higherHalf) == skippedHue, () -> "the double chest skipped "
                    + "through " + higherHalf + " never read the skipped " + skippedHue + " after the click window; it "
                    + "reads " + run.pairRimHue(lowerHalf, higherHalf));
            // The higher-key half stands between the player and the lower-key half's middle, so aim over it at the
            // lower-key half's lid.
            clickBlock(context, lowerHalf, new Vec3(lowerHalf.getX() + 0.5, lowerHalf.getY() + 0.8,
                    lowerHalf.getZ() + 0.5), "double chest half " + lowerHalf);
            run.tick(1);
            MarkerHue reclickedPairHue = run.pairRimHue(lowerHalf, higherHalf);
            Check.that(reclickedPairHue == unsavedHue, "clicking the double chest's lower-key half " + lowerHalf
                    + " left it reading " + reclickedPairHue + " before its window, not the unsaved " + unsavedHue);
            ContainerDriver.awaitMenuReady(context, run,
                    client -> client.player.containerMenu instanceof ChestMenu menu && menu.getRowCount() == 6,
                    "double chest menu");
            close(context);
            run.tick(3);

            clearToasts(context);
            clickBoxedShulkerBox(context, boxed);
            context.getInput().holdKey(options -> options.keyShift);
            context.waitFor(client -> client.player.getPose() == Pose.CROUCHING);
            ContainerDriver.aimEyesAt(context, donkey.add(0, 0.75, 0));
            ContainerDriver.awaitCrosshair(context, WdlContainerSkipHintTest::isLookingAtDonkey, "donkey");
            UUID donkeyId = context
                    .computeOnClient(client -> ((EntityHitResult) client.hitResult).getEntity().getUUID());
            pressUse(context, WdlContainerSkipHintTest::isLookingAtDonkey, "donkey");
            ContainerDriver.awaitMenuReady(context, run,
                    client -> client.player.containerMenu instanceof HorseInventoryMenu, "donkey menu");
            context.getInput().releaseKey(options -> options.keyUse);
            context.getInput().releaseKey(options -> options.keyShift);
            run.tickUntil(() -> run.isCaptured(captured -> captured.containsEntity(donkeyId)),
                    "the chested donkey opened after the boxed Shulker Box was not captured");
            String donkeyToast = latestToast(context);
            Check.that(donkeyToast == null, "the chested donkey's open raised a toast: " + donkeyToast);
            close(context);
            context.waitFor(client -> client.player.getPose() == Pose.STANDING);

            clickBoxedShulkerBox(context, boxed);
            clickBlock(context, craftingTable, "crafting table " + craftingTable);
            ContainerDriver.awaitMenuReady(context, run,
                    client -> client.player.containerMenu instanceof CraftingMenu, "crafting table menu");
            run.tick(5);
            String craftingToast = latestToast(context);
            Check.that(craftingToast == null, "the crafting table's open raised a toast: " + craftingToast);
            close(context);
            run.tick(3);

            Path saveRoot = run.stopAndAwaitSave();
            for (BlockPos chest : List.of(skipped, fresh)) {
                List<String> items = ContainerDriver.capturedChestItems(saveRoot, chest);
                Check.that(items.contains(ContainerDriver.PLANTED_ITEM),
                        "the chest at " + chest + " was saved without its planted item: " + items);
            }
        }
    }

    private static void clickBoxedShulkerBox(ClientGameTestContext context, BlockPos boxed) {
        clickBlock(context, boxed, "boxed Shulker Box " + boxed);
        context.waitTicks(5);
        Check.that(context.computeOnClient(client -> client.player.containerMenu == client.player.inventoryMenu),
                "the boxed Shulker Box at " + boxed + " opened a menu");
    }

    private static void clickBlock(ClientGameTestContext context, BlockPos block, String description) {
        clickBlock(context, block, ContainerDriver.center(block), description);
    }

    private static void clickBlock(ClientGameTestContext context, BlockPos block, Vec3 aim, String description) {
        ContainerDriver.aimEyesAt(context, aim);
        ContainerDriver.awaitCrosshair(context, client -> ContainerDriver.isLookingAt(client, block), description);
        context.runOnClient(client -> {
            client.hitResult = client.player.raycastHitResult(1.0f, client.getCameraEntity());
            Check.that(ContainerDriver.isLookingAt(client, block), "crosshair drifted off the " + description
                    + " before the click: " + client.hitResult);
            client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, (BlockHitResult) client.hitResult);
        });
    }

    private static void pressUse(ClientGameTestContext context, Predicate<Minecraft> onTarget, String description) {
        // The use key, not a direct interact: only its path latches the clicked entity.
        context.runOnClient(client -> {
            client.hitResult = client.player.raycastHitResult(1.0f, client.getCameraEntity());
            Check.that(onTarget.test(client), "crosshair drifted off the " + description + " before opening: "
                    + client.hitResult);
            client.gui.setScreen(null);
        });
        context.getInput().holdKey(options -> options.keyUse);
    }

    private static void close(ClientGameTestContext context) {
        context.runOnClient(client -> {
            client.player.closeContainer();
            client.gui.setScreen(null);
        });
    }

    private static boolean isLookingAtDonkey(Minecraft client) {
        return client.hitResult instanceof EntityHitResult entityHit
                && entityHit.getType() == HitResult.Type.ENTITY
                && entityHit.getEntity() instanceof AbstractChestedHorse;
    }

    private static String resolved(String key) {
        Check.that(Language.getInstance().has(key), "no catalog entry for " + key);
        return Component.translatable(key).getString();
    }

    private static @Nullable String latestToast(ClientGameTestContext context) {
        return context.computeOnClient(ToastReadback::latestText);
    }

    private static void clearToasts(ClientGameTestContext context) {
        context.runOnClient(ToastReadback::clear);
    }
}
