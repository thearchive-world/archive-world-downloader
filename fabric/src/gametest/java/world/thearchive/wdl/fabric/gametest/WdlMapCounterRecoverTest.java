// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.phys.BlockHitResult;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.WdlConfig;
import world.thearchive.wdl.core.browse.DownloadFolders;
import world.thearchive.wdl.core.report.DownloadReportStore;

@SuppressWarnings("UnstableApiUsage")
public class WdlMapCounterRecoverTest implements FabricClientGameTest {
    private static final String FOLDER = "wdl-map-counter-recover";
    private static final String CRASHED_FOLDER = "wdl-map-counter-recover-crashed";
    private static final int FRAMED_MAP_ID = 3;
    /**
     * The server sends a map's picture only for a copy in a player's inventory or in a frame, so this one stays
     * imageless.
     */
    private static final int CHEST_MAP_ID = 5;
    private static final int RECOVER_MAP_ID = 6;
    /** Nine chunks, so the chunk left behind leaves the keep-hot window. */
    private static final int ROAM_BLOCKS = 9 * 16;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (MultiplayerFixture fixture = MultiplayerFixture.connect(context)) {
            TestServerContext server = fixture.server();
            Path savesDirectory = context.computeOnClient(client -> client.getLevelSource().getBaseDir());
            SaveFixture.reset(savesDirectory, FOLDER);
            SaveFixture.reset(savesDirectory, CRASHED_FOLDER);
            BlockPos home = context.computeOnClient(client -> client.player.blockPosition());
            ChunkPos chunk = context.computeOnClient(client -> client.player.chunkPosition());
            BlockPos framePos = new BlockPos(chunk.getMinBlockX() + 8, home.getY(), chunk.getMinBlockZ() + 8);

            server.runOnServer(minecraftServer -> {
                ServerLevel overworld = minecraftServer.overworld();
                createMap(overworld, FRAMED_MAP_ID);
                MapFixture.paintBands(overworld, new MapId(FRAMED_MAP_ID));
                createMap(overworld, CHEST_MAP_ID);
            });
            MapFixture.summonFramedMap(server, framePos, FRAMED_MAP_ID);
            context.waitFor(client -> ContainerDriver.framedMapCount(client) >= 1
                    && client.level.getMapData(new MapId(FRAMED_MAP_ID)) != null);

            CaptureDriver run = CaptureDriver.start(context, new DownloadTarget(FOLDER, FOLDER, DownloadMode.NEW),
                    WdlConfig.DEFAULTS);
            Path saveRoot = run.saveRoot();
            run.tick(5);

            BlockPos stand = roamTo(context, fixture, server, home.getX() + ROAM_BLOCKS, home);
            run.tickUntil(() -> !CaptureReadback.mapDataIds(saveRoot).isEmpty(),
                    "the frame's picture must be on disk before the chest's chunk is written");

            BlockPos chestPos = stand.offset(0, 0, 2);
            ContainerDriver.setBlock(server, chestPos, "minecraft:chest");
            server.runCommand("item replace block " + chestPos.getX() + " " + chestPos.getY() + " " + chestPos.getZ()
                    + " container.0 with minecraft:filled_map[map_id=" + CHEST_MAP_ID + "]");
            context.waitFor(client -> client.level.getBlockEntity(chestPos) instanceof ChestBlockEntity);
            openAndClose(context, run, chestPos);
            Check.that(context.computeOnClient(client -> client.level.getMapData(new MapId(CHEST_MAP_ID)) == null),
                    "the chest's map must have no picture on the client, so it takes an imageless number");

            roamTo(context, fixture, server, home.getX() + 2 * ROAM_BLOCKS, home);
            AtomicInteger writtenChestId = new AtomicInteger(-1);
            AtomicReference<@Nullable RuntimeException> lastReadFailure = new AtomicReference<>();
            run.tickUntil(() -> {
                try {
                    writtenChestMapId(saveRoot, chestPos).ifPresent(writtenChestId::set);
                } catch (RuntimeException e) {
                    lastReadFailure.set(e);
                }
                return writtenChestId.get() >= 0;
            }, () -> "the chest's chunk must be written with its map while the download runs (last read failure: "
                    + lastReadFailure.get() + ")");
            int chestId = writtenChestId.get();
            Check.that(chestId > Collections.max(CaptureReadback.mapDataIds(saveRoot)),
                    "the chest's imageless number must be above every picture on disk, or the Recover red cannot show");
            Check.that(CaptureReadback.idCountsMax(saveRoot).orElse(-1) >= chestId,
                    "the counter must be on disk and cover the chest's map before the finalize");

            run.awaitWriterDrained();
            Path crashed = savesDirectory.resolve(CRASHED_FOLDER);
            copyFolder(saveRoot, crashed);
            Check.that(DownloadFolders.isWdlManaged(crashed), "the crash sentinel must mark the copy resumable");
            Check.that(Files.exists(DownloadReportStore.pendingFile(crashed))
                    && !Files.exists(DownloadReportStore.machineFile(crashed)),
                    "the copy must hold the pending sentinel, not the completed record");
            List<Integer> picturesBefore = CaptureReadback.mapDataIds(crashed);
            run.stopAndAwaitSave();

            ChunkPos here = context.computeOnClient(client -> client.player.chunkPosition());
            BlockPos recoverFramePos = new BlockPos(here.getMinBlockX() + 8, home.getY(), here.getMinBlockZ() + 8);
            server.runOnServer(minecraftServer -> {
                ServerLevel overworld = minecraftServer.overworld();
                createMap(overworld, RECOVER_MAP_ID);
                MapFixture.paintBands(overworld, new MapId(RECOVER_MAP_ID));
            });
            MapFixture.summonFramedMap(server, recoverFramePos, RECOVER_MAP_ID);
            context.waitFor(client -> client.level.getMapData(new MapId(RECOVER_MAP_ID)) != null);

            CaptureDriver.capture(context, new DownloadTarget(CRASHED_FOLDER, CRASHED_FOLDER, DownloadMode.RESUME),
                    WdlConfig.DEFAULTS, 30);
            List<Integer> recovered = new ArrayList<>(CaptureReadback.mapDataIds(crashed));
            recovered.removeAll(picturesBefore);
            Check.that(!recovered.isEmpty(), "the Recover must picture the new framed map, or its check shows nothing");
            Check.that(!recovered.contains(chestId), "a Recover must not give a new picture the chest's map number");
        }
    }

    private static void createMap(ServerLevel overworld, int mapId) {
        overworld.setMapData(new MapId(mapId),
                MapItemSavedData.createFresh(0, 0, (byte) 0, true, false, overworld.dimension()));
    }

    private static void openAndClose(ClientGameTestContext context, CaptureDriver run, BlockPos chestPos) {
        ContainerDriver.aimEyesAt(context, ContainerDriver.center(chestPos));
        ContainerDriver.awaitCrosshair(context, client -> ContainerDriver.isLookingAt(client, chestPos),
                "chest " + chestPos);
        context.runOnClient(client -> {
            client.gameRenderer.pick(1.0f);
            Check.that(ContainerDriver.isLookingAt(client, chestPos),
                    "crosshair drifted off the chest before opening: " + client.hitResult);
            client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, (BlockHitResult) client.hitResult);
        });
        ContainerDriver.awaitMenuSlotItem(context, run, Items.FILLED_MAP);
        run.tick(5);
        context.runOnClient(client -> client.player.closeContainer());
    }

    private static Optional<Integer> writtenChestMapId(Path saveRoot, BlockPos chestPos) {
        return CaptureReadback.readChunkWhileRecording(saveRoot, new ChunkPos(chestPos))
                .flatMap(chunkTag -> CaptureReadback.blockEntityAt(chunkTag, chestPos))
                .flatMap(chest -> chest.getList("Items", Tag.TAG_COMPOUND).stream().map(t -> (CompoundTag) t)
                        .findFirst())
                .filter(item -> item.contains("components", Tag.TAG_COMPOUND))
                .map(item -> item.getCompound("components"))
                .filter(components -> components.contains("minecraft:map_id", Tag.TAG_ANY_NUMERIC))
                .map(components -> components.getInt("minecraft:map_id"));
    }

    private static void copyFolder(Path source, Path target) {
        try (Stream<Path> tree = Files.walk(source)) {
            for (Path file : (Iterable<Path>) tree::iterator) {
                Path destination = target.resolve(source.relativize(file).toString());
                if (Files.isDirectory(file)) {
                    Files.createDirectories(destination);
                } else {
                    Files.copy(file, destination);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("failed copying " + source + " to " + target, e);
        }
    }

    private static BlockPos roamTo(ClientGameTestContext context, MultiplayerFixture fixture,
            TestServerContext server, int x, BlockPos home) {
        server.runCommand("tp @a " + x + " " + home.getY() + " " + home.getZ());
        context.waitFor(client -> client.player != null && Math.abs(client.player.getBlockX() - x) <= 2);
        fixture.clientWorld().waitForChunksDownload();
        return context.computeOnClient(client -> client.player.blockPosition());
    }
}
