// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.WdlConfig;
import world.thearchive.wdl.core.report.DownloadReportStore;

@SuppressWarnings("UnstableApiUsage")
public class WdlMapFinishOrderTest implements FabricClientGameTest {
    private static final String FOLDER = "wdl-map-finish-order";
    private static final int HELD_MAP_ID = 7;
    private static final int PICTURE_WAIT_TICKS = 100;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (MultiplayerFixture fixture = MultiplayerFixture.connect(context)) {
            TestServerContext server = fixture.server();
            Path savesDirectory = context.computeOnClient(client -> client.getLevelSource().getBaseDir());
            SaveFixture.reset(savesDirectory, FOLDER);
            BlockPos home = context.computeOnClient(client -> client.player.blockPosition());
            ChunkPos chunk = context.computeOnClient(client -> client.player.chunkPosition());
            BlockPos framePos = new BlockPos(chunk.getMinBlockX() + 8, home.getY(), chunk.getMinBlockZ() + 8);

            server.runOnServer(minecraftServer -> {
                ServerLevel overworld = minecraftServer.overworld();
                MapId mapId = new MapId(HELD_MAP_ID);
                overworld.setMapData(mapId,
                        MapItemSavedData.createFresh(0, 0, (byte) 0, true, false, overworld.dimension()));
                MapFixture.paintBands(overworld, mapId);
            });
            server.runCommand("give @a minecraft:filled_map[map_id=" + HELD_MAP_ID + "]");
            MapFixture.summonFramedMap(server, framePos, HELD_MAP_ID);
            context.waitFor(client -> client.player.getInventory().contains(stack -> stack.is(Items.FILLED_MAP))
                    && ContainerDriver.framedMapCount(client) >= 1
                    && client.level.getMapData(new MapId(HELD_MAP_ID)) != null);

            CaptureDriver run = CaptureDriver.start(context, new DownloadTarget(FOLDER, FOLDER, DownloadMode.NEW),
                    WdlConfig.DEFAULTS);
            Path saveRoot = run.saveRoot();
            run.tickUntil(() -> Files.exists(DownloadReportStore.pendingFile(saveRoot)),
                    "the download must open its save folder");
            run.tick(5);
            run.awaitWriterDrained();
            Check.that(CaptureReadback.mapDataIds(saveRoot).isEmpty() && !anyRegionFile(saveRoot),
                    "no map picture or region file may be on disk before the stop, so the checks after it see only "
                            + "the finish's writes");

            run.stopWithWriterHeld();
            boolean pictured = false;
            // Waits without ticking the controller, whose tick would release the writer.
            for (int tick = 0; tick < PICTURE_WAIT_TICKS && !pictured; tick++) {
                context.waitTick();
                pictured = !CaptureReadback.mapDataIds(saveRoot).isEmpty();
            }
            Check.that(pictured, "the held map's picture must be on disk before the first finish chunk write");
            Check.that(!anyRegionFile(saveRoot),
                    "the picture was written while the writer still waited at the first chunk");

            run.stopAndAwaitSave();
        }
    }

    private static boolean anyRegionFile(Path saveRoot) {
        for (Path directory : List.of(CaptureReadback.overworldRegionDir(saveRoot),
                CaptureReadback.overworldEntitiesDirectory(saveRoot))) {
            if (!Files.isDirectory(directory)) {
                continue;
            }
            try (Stream<Path> files = Files.list(directory)) {
                if (files.anyMatch(file -> file.getFileName().toString().endsWith(".mca"))) {
                    return true;
                }
            } catch (IOException e) {
                throw new UncheckedIOException("failed listing " + directory, e);
            }
        }
        return false;
    }
}
