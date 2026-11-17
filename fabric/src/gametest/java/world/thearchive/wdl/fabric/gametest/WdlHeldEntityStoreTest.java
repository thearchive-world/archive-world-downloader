// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;

import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.WdlConfig;

/**
 * Entity store axis: a cow that left view is saved from its stored copy, and a cow that left, came back and was killed
 * is left out, its stored copy discarded by the kill.
 *
 * <p>The saved and missing cows alone would pass with no store at all; the finish's store line is what shows the store
 * held the copies.
 */
@SuppressWarnings("UnstableApiUsage")
public class WdlHeldEntityStoreTest implements FabricClientGameTest {
    private static final String SESSION_LOGGER = "world.thearchive.wdl.adapter.LiveCaptureSession";
    private static final String FOLDER = "wdl-held-entity-store";
    private static final Pattern STORE_LINE = Pattern.compile(
            "^entity store: peak (\\d+) copies, (\\d+) replaced by a newer record;");
    private static final String LEAVER = "Leaver";
    private static final String RETURNER = "Returner";
    private static final String STAYER = "Stayer";
    private static final int AWAY_BLOCKS = 400;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (LogCapture sessionLog = new LogCapture(SESSION_LOGGER);
                MultiplayerFixture fixture = MultiplayerFixture.connect(context)) {
            TestServerContext server = fixture.server();
            SaveFixture.reset(context.computeOnClient(client -> client.getLevelSource().getBaseDir()), FOLDER);

            ChunkPos startChunk = context.computeOnClient(client -> client.player.chunkPosition());
            BlockPos playerPos = context.computeOnClient(client -> client.player.blockPosition());
            int groundY = playerPos.getY();
            int minX = startChunk.getMinBlockX();
            int minZ = startChunk.getMinBlockZ();
            int awayX = playerPos.getX() + AWAY_BLOCKS;
            int awayZ = playerPos.getZ();

            CaptureDriver run = CaptureDriver.start(context, new DownloadTarget(FOLDER, FOLDER, DownloadMode.NEW),
                    WdlConfig.DEFAULTS);
            run.tick(5);

            server.runCommand("forceload add " + awayX + " " + awayZ);
            ChunkPos awayChunk = new ChunkPos(new BlockPos(awayX, groundY, awayZ));
            run.tickUntil(() -> server.computeOnServer(
                    minecraftServer -> minecraftServer.overworld().areEntitiesLoaded(awayChunk.toLong())
                            && minecraftServer.overworld().isPositionEntityTicking(awayChunk.getWorldPosition())),
                    "the force-loaded chunk never loaded its entities on the server");

            EntityFixture.summonNamedCow(server, minX + 3.5, groundY, minZ + 3.5, LEAVER);
            EntityFixture.summonNamedCow(server, minX + 12.5, groundY, minZ + 3.5, RETURNER);
            EntityFixture.summonNamedCow(server, minX + 8.5, groundY, minZ + 12.5, STAYER);
            run.tickUntil(() -> context.computeOnClient(client -> EntityFixture.holdsNamed(client, LEAVER)
                    && EntityFixture.holdsNamed(client, RETURNER) && EntityFixture.holdsNamed(client, STAYER)),
                    "the client never held all three summoned cows");

            server.runCommand("tp @e[type=minecraft:cow,name=" + LEAVER + "] " + awayX + " " + groundY + " " + awayZ);
            server.runCommand("tp @e[type=minecraft:cow,name=" + RETURNER + "] " + awayX + " " + groundY + " "
                    + awayZ);
            run.tickUntil(() -> context.computeOnClient(client -> !EntityFixture.holdsNamed(client, LEAVER)
                    && !EntityFixture.holdsNamed(client, RETURNER)), "the client kept holding a cow sent out of view");
            run.tickUntil(() -> run.storedEntityCount() == 2,
                    () -> "the capture never stored both cows that left view (stored " + run.storedEntityCount() + ")");

            server.runCommand("tp @e[type=minecraft:cow,name=" + RETURNER + "] " + (minX + 12.5) + " " + groundY
                    + " " + (minZ + 3.5));
            run.tickUntil(() -> context.computeOnClient(client -> EntityFixture.holdsNamed(client, RETURNER)),
                    "the cow brought back never returned to the client");
            server.runCommand("kill @e[type=minecraft:cow,name=" + RETURNER + "]");
            run.tickUntil(() -> context.computeOnClient(client -> !EntityFixture.holdsNamed(client, RETURNER)),
                    "the killed cow was never removed from the client's level");

            Path saveRoot = run.stopAndAwaitSave();

            Optional<CompoundTag> startEntities = CaptureReadback.readEntityChunk(saveRoot, startChunk);
            Check.that(startEntities.isPresent(), "entity chunk " + startChunk + " is missing from the save");
            List<CompoundTag> startChunkEntities = CaptureReadback.entities(startEntities.get());
            Check.that(EntityFixture.namedCount(startChunkEntities, STAYER) == 1,
                    "the cow that stayed in view is not saved once in its entity chunk: " + startChunkEntities);
            Check.that(EntityFixture.namedCount(startChunkEntities, LEAVER) == 1,
                    "the cow that left view is not saved once in its entity chunk: " + startChunkEntities);

            List<CompoundTag> saved = CaptureReadback.overworldEntityChunks(saveRoot).stream()
                    .flatMap(chunk -> CaptureReadback.entities(chunk).stream())
                    .toList();
            Check.that(EntityFixture.namedCount(saved, LEAVER) == 1,
                    "the save-wide entity read did not find the cow that left "
                            + "view exactly once, so the absence below proves nothing");
            Check.that(EntityFixture.namedCount(saved, RETURNER) == 0,
                    "the cow brought back and killed was written to the save");

            List<String> storeLines = sessionLog.events().stream()
                    .map(event -> event.getMessage().getFormattedMessage())
                    .filter(message -> message.startsWith("entity store:"))
                    .toList();
            Check.that(storeLines.size() == 1, "expected one entity store finish line, got " + storeLines);
            Matcher store = STORE_LINE.matcher(storeLines.get(0));
            Check.that(store.find(), "the entity store line has no peak and replaced counts: " + storeLines.get(0));
            Check.that(Long.parseLong(store.group(1)) >= 2 && Long.parseLong(store.group(2)) >= 1,
                    "the store peaked at " + store.group(1) + " copies with " + store.group(2) + " replaced, so the "
                            + "store did not hold both cows that left view and discard the killed cow's copy");
        }
    }
}
