// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.locale.Language;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.ChiseledBookShelfBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.apache.logging.log4j.core.LogEvent;

import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.MarkerHue;
import world.thearchive.wdl.core.RecaptureMode;
import world.thearchive.wdl.core.WdlConfig;

@SuppressWarnings("UnstableApiUsage")
public class WdlPlacedContainerOutlineTest implements FabricClientGameTest {
    private static final String FOLDER = "wdl-placed-outline";
    private static final String BRIDGE_LOGGER = "world.thearchive.wdl.platform.AbstractPlatformBridge";
    private static final int SCAN_TIMEOUT_TICKS = 200;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (MultiplayerFixture fixture = MultiplayerFixture.connect(context)) {
            TestServerContext server = fixture.server();
            SaveFixture.reset(context.computeOnClient(client -> client.getLevelSource().getBaseDir()), FOLDER);

            BlockPos stand = context.computeOnClient(client -> client.player.blockPosition());
            BlockPos chest = new BlockPos(stand.getX(), stand.getY(), stand.getZ() + 2);
            BlockPos shelf = new BlockPos(stand.getX() + 2, stand.getY(), stand.getZ());
            BlockPos reopened = new BlockPos(stand.getX() - 2, stand.getY(), stand.getZ());
            BlockPos clicked = new BlockPos(stand.getX(), stand.getY(), stand.getZ() - 2);

            ContainerDriver.placeFilledChest(server, chest);
            ContainerDriver.placeFilledChest(server, reopened);
            ContainerDriver.placeFilledChest(server, clicked);
            ContainerDriver.setBlock(server, shelf, "minecraft:chiseled_bookshelf[facing=west]");
            context.waitFor(client -> client.level.getBlockEntity(chest) instanceof ChestBlockEntity
                    && client.level.getBlockEntity(reopened) instanceof ChestBlockEntity
                    && client.level.getBlockEntity(clicked) instanceof ChestBlockEntity
                    && client.level.getBlockEntity(shelf) instanceof ChiseledBookShelfBlockEntity);

            CaptureDriver earlier = CaptureDriver.start(context,
                    new DownloadTarget(FOLDER, FOLDER, DownloadMode.NEW), WdlConfig.DEFAULTS);
            earlier.tick(5);
            openAndClose(context, earlier, chest);
            openAndClose(context, earlier, reopened);
            openAndClose(context, earlier, clicked);
            int bookSlot = insertBook(context, server, shelf);
            earlier.tick(45);
            earlier.stopAndAwaitSave();

            Properties recaptureOff = new Properties();
            recaptureOff.setProperty("recaptureChunks", RecaptureMode.OFF.name());
            WdlConfig config = WdlConfig.parse(recaptureOff);
            MarkerHue recoveredHue = config.outline().recoveredColor();
            MarkerHue unsavedHue = config.outline().unscannedColor();
            CaptureDriver resumed = CaptureDriver.start(context,
                    new DownloadTarget(FOLDER, FOLDER, DownloadMode.RESUME), config);
            awaitRecoveredRims(resumed, recoveredHue, chest, reopened, clicked, shelf);

            ContainerDriver.giveMainHand(context, server, "minecraft:stone",
                    client -> client.player.getMainHandItem().is(Items.STONE));
            ContainerDriver.aimEyesAt(context, ContainerDriver.center(clicked));
            clickTarget(context, client -> ContainerDriver.isLookingAt(client, clicked), "chest " + clicked);
            // Read before the driver ticks again: the tick that sees the opened menu marks the chest captured.
            MarkerHue clickedHue = resumed.blockRimHue(clicked);
            Check.that(clickedHue == recoveredHue, "right-clicking the saved chest holding a block made it read "
                    + clickedHue + " at " + clicked + ", not the recovered " + recoveredHue);
            ContainerDriver.awaitMenuSlotItem(context, resumed, Items.DIAMOND);
            resumed.tick(3);
            context.runOnClient(client -> client.player.closeContainer());
            resumed.tick(3);

            replaceWith(context, server, reopened, "minecraft:chest", Items.CHEST, ChestBlockEntity.class);
            MarkerHue reopenedHue = resumed.blockRimHue(reopened);
            Check.that(reopenedHue == unsavedHue, "the chest the player placed to open reads " + reopenedHue + " at "
                    + reopened + ", not the unsaved " + unsavedHue);
            ContainerDriver.aimEyesAt(context, ContainerDriver.center(reopened));
            clickTarget(context, client -> ContainerDriver.isLookingAt(client, reopened), "chest " + reopened);
            ContainerDriver.awaitMenuReady(context, resumed,
                    client -> client.player.containerMenu instanceof ChestMenu, "chest menu");
            resumed.tick(3);
            MarkerHue openedHue = resumed.blockRimHue(reopened);
            Check.that(openedHue == null, "opening the chest the player placed left it reading " + openedHue + " at "
                    + reopened);
            context.runOnClient(client -> client.player.closeContainer());
            resumed.tick(3);

            int dx = Math.floorMod(stand.getX(), 16) <= 13 ? 2 : -2;
            int dz = Math.floorMod(stand.getZ(), 16) <= 13 ? 2 : -2;
            BlockPos fresh = stand.offset(dx, 0, dz);
            Check.that(ChunkPos.containing(fresh).equals(ChunkPos.containing(stand)), "the empty cell " + fresh
                    + " is not in the player's chunk");
            replaceWith(context, server, fresh, "minecraft:chest", Items.CHEST, ChestBlockEntity.class);
            server.runCommand("item replace block " + fresh.getX() + " " + fresh.getY() + " " + fresh.getZ()
                    + " container.0 with minecraft:emerald");
            try (LogCapture chat = new LogCapture(BRIDGE_LOGGER)) {
                String note = resolved("wdl.chat.container_not_saved");
                int before = resumed.containerCount();
                ContainerDriver.aimEyesAt(context, ContainerDriver.center(fresh));
                clickTarget(context, client -> ContainerDriver.isLookingAt(client, fresh), "chest " + fresh);
                ContainerDriver.awaitMenuSlotItem(context, resumed, Items.EMERALD);
                resumed.tick(3);
                MarkerHue freshHue = resumed.blockRimHue(fresh);
                Check.that(freshHue == unsavedHue, "opening the chest placed into an empty cell with re-capture off "
                        + "left it reading " + freshHue + " at " + fresh + ", not the unsaved " + unsavedHue);
                int after = resumed.containerCount();
                Check.that(after == before, "opening the chest placed into an empty cell counted it: containers "
                        + "went from " + before + " to " + after);
                int notesWhileOpen = chatCount(chat, note);
                Check.that(notesWhileOpen == 0, "the unsaved note was sent while the container screen was open");
                context.runOnClient(client -> client.player.closeContainer());
                resumed.tick(3);
                int notes = chatCount(chat, note);
                Check.that(notes == 1, "closing the container sent the unsaved note " + notes + " times, not once");
            }

            replaceWith(context, server, chest, "minecraft:chest", Items.CHEST, ChestBlockEntity.class);
            MarkerHue chestHue = resumed.blockRimHue(chest);
            Check.that(chestHue == unsavedHue, "the chest the player placed over the saved one reads " + chestHue
                    + " at " + chest + ", not the unsaved " + unsavedHue);

            replaceWith(context, server, shelf, "minecraft:chiseled_bookshelf", Items.CHISELED_BOOKSHELF,
                    ChiseledBookShelfBlockEntity.class);
            server.runCommand("item replace block " + shelf.getX() + " " + shelf.getY() + " " + shelf.getZ()
                    + " container." + bookSlot + " with minecraft:book");
            context.waitFor(client -> occupiedSlots(client.level.getBlockState(shelf)).equals(List.of(bookSlot)));
            // With re-capture off an unsaved shelf draws no rim.
            MarkerHue shelfHue = resumed.blockRimHue(shelf);
            Check.that(shelfHue == null, "the bookshelf the player placed over the saved one reads " + shelfHue
                    + " at " + shelf + " once slot " + bookSlot + " filled again, not no rim");

            Path saveRoot = resumed.stopAndAwaitSave();
            List<String> chestItems = ContainerDriver.capturedChestItems(saveRoot, chest);
            Check.that(chestItems.contains(ContainerDriver.PLANTED_ITEM),
                    "with re-capture off the chest on disk lost the earlier download's contents: " + chestItems);
            Optional<CompoundTag> written = CaptureReadback.readChunk(saveRoot, ChunkPos.containing(fresh));
            Check.that(written.isPresent(), "the chunk holding " + fresh + " is not on disk");
            Check.that(CaptureReadback.blockEntityAt(written.get(), fresh).isEmpty(),
                    "the save holds a block entity at " + fresh + " though this download could not save it");
        }
    }

    private static String resolved(String key) {
        Check.that(Language.getInstance().has(key), "no catalog entry for " + key);
        return Component.translatable(key).getString();
    }

    private static int chatCount(LogCapture chat, String expected) {
        int count = 0;
        for (LogEvent event : chat.events()) {
            if (event.getMessage().getFormattedMessage().contains(expected)) {
                count++;
            }
        }
        return count;
    }

    private static void openAndClose(ClientGameTestContext context, CaptureDriver run, BlockPos chest) {
        ContainerDriver.aimEyesAt(context, ContainerDriver.center(chest));
        clickTarget(context, client -> ContainerDriver.isLookingAt(client, chest), "chest " + chest);
        ContainerDriver.awaitMenuSlotItem(context, run, Items.DIAMOND);
        run.tick(3);
        context.runOnClient(client -> client.player.closeContainer());
        run.tick(3);
    }

    private static int insertBook(ClientGameTestContext context, TestServerContext server, BlockPos shelf) {
        ContainerDriver.giveMainHand(context, server, "minecraft:book",
                client -> client.player.getMainHandItem().is(Items.BOOK));
        ContainerDriver.aimEyesAt(context, new Vec3(shelf.getX(), shelf.getY() + 0.75, shelf.getZ() + 0.5));
        clickTarget(context, client -> ContainerDriver.isLookingAt(client, shelf)
                && ((BlockHitResult) client.hitResult).getDirection() == Direction.WEST, "front of bookshelf " + shelf);
        context.waitFor(client -> !occupiedSlots(client.level.getBlockState(shelf)).isEmpty());
        List<Integer> filled = context.computeOnClient(client -> occupiedSlots(client.level.getBlockState(shelf)));
        Check.that(filled.size() == 1, "one click must fill one bookshelf slot, not " + filled);
        return filled.get(0);
    }

    private static void replaceWith(ClientGameTestContext context, TestServerContext server, BlockPos cell,
            String itemId, Item item, Class<? extends BlockEntity> placed) {
        ContainerDriver.setBlock(server, cell, "minecraft:air");
        context.waitFor(client -> client.level.getBlockEntity(cell) == null);
        ContainerDriver.giveMainHand(context, server, itemId, client -> client.player.getMainHandItem().is(item));
        BlockPos floor = cell.below();
        ContainerDriver.aimAtTopFace(context, floor);
        clickTarget(context, client -> ContainerDriver.isLookingAtTopFaceOf(client, floor), "top face of " + floor);
        context.waitFor(client -> placed.isInstance(client.level.getBlockEntity(cell)));
        // The client shows its own placement before the server has made it, so only the server's block entity proves
        // the placement landed.
        awaitOnServer(context, server, minecraftServer -> placed.isInstance(minecraftServer.overworld()
                .getBlockEntity(cell)), "the server never placed " + itemId + " at " + cell);
    }

    private static void clickTarget(ClientGameTestContext context, Predicate<Minecraft> onTarget, String target) {
        ContainerDriver.awaitCrosshair(context, onTarget, target);
        context.runOnClient(client -> {
            client.hitResult = client.player.raycastHitResult(1.0f, client.getCameraEntity());
            Check.that(onTarget.test(client), "crosshair drifted off " + target + " before the click: "
                    + client.hitResult);
            client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, (BlockHitResult) client.hitResult);
        });
    }

    private static void awaitOnServer(ClientGameTestContext context, TestServerContext server,
            Predicate<MinecraftServer> condition, String failure) {
        for (int tick = 0; tick <= ClientGameTestContext.DEFAULT_TIMEOUT; tick++) {
            if (server.computeOnServer(condition::test)) {
                return;
            }
            context.waitTick();
        }
        throw new AssertionError(failure);
    }

    private static void awaitRecoveredRims(CaptureDriver run, MarkerHue recoveredHue, BlockPos... cells) {
        for (int tick = 0; tick < SCAN_TIMEOUT_TICKS; tick++) {
            boolean allRecovered = true;
            for (BlockPos cell : cells) {
                allRecovered &= run.blockRimHue(cell) == recoveredHue;
            }
            if (allRecovered) {
                return;
            }
            run.tick(1);
        }
        List<String> hues = new ArrayList<>();
        for (BlockPos cell : cells) {
            hues.add(cell + "=" + run.blockRimHue(cell));
        }
        throw new AssertionError("the resume never read the earlier download's containers as " + recoveredHue
                + " within " + SCAN_TIMEOUT_TICKS + " ticks: " + hues);
    }

    private static List<Integer> occupiedSlots(BlockState state) {
        List<Integer> slots = new ArrayList<>();
        if (state.getBlock() instanceof ChiseledBookShelfBlock) {
            for (int slot = 0; slot < ChiseledBookShelfBlock.SLOT_OCCUPIED_PROPERTIES.size(); slot++) {
                if (state.getValue(ChiseledBookShelfBlock.SLOT_OCCUPIED_PROPERTIES.get(slot))) {
                    slots.add(slot);
                }
            }
        }
        return slots;
    }
}
