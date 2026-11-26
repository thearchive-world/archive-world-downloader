// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;

import world.thearchive.wdl.Wdl;
import world.thearchive.wdl.core.CaptureState;

@SuppressWarnings("UnstableApiUsage")
public class WdlAutoDownloadEarlyJoinTest implements FabricClientGameTest {
    private static final String SESSION_LOGGER = "world.thearchive.wdl.adapter.LiveCaptureSession";
    private static final String FOLDER = "localhost";
    private static final Pattern PICKED_UP = Pattern.compile("(\\d+) picked up \\+ (\\d+) picked up late");
    private static final String TAKEN = "Taken";
    private static final String LEFT = "Left";
    private static final int AWAY_BLOCKS = 400;
    private static final int WAIT_TICKS = 400;
    private static final int BESIDE_BLOCKS = 12;
    private static final int STAY_TICKS = 1900;
    private static final int HOLD_TICKS = 200;
    private static final int SETTLE_TICKS = 30;
    private static final int SPRINT_SLACK_TICKS = 600;
    private static final UUID UNNAMED_CREEPER = new UUID(0x5374617950757400L, 101);
    private static final UUID KEPT_CREEPER = new UUID(0x5374617950757400L, 102);

    @Override
    public void runTest(ClientGameTestContext context) {
        Path saves = context.computeOnClient(client -> client.getLevelSource().getBaseDir());
        byte[] config = readConfig();
        SaveFixture.reset(saves, FOLDER);
        Path saveRoot = saves.resolve(FOLDER);
        Check.that(!Files.exists(saveRoot),
                "the localhost folder survived its reset, so the join would resume instead of starting");

        try {
            writeConfig("appendDateSuffix=false\nautoDownload=true\n".getBytes(StandardCharsets.UTF_8));
            context.runOnClient(client -> EarlyJoinProbe.arm());
            downloadAfterEarlyJoin(context, saveRoot);
        } finally {
            writeConfig(config);
            context.runOnClient(client -> EarlyJoinProbe.disarm());
            SaveFixture.reset(saves, FOLDER);
        }
    }

    private static void downloadAfterEarlyJoin(ClientGameTestContext context, Path saveRoot) {
        try (LogCapture sessionLog = new LogCapture(SESSION_LOGGER);
                MultiplayerFixture fixture = MultiplayerFixture.connect(context)) {
            int calls = context.computeOnClient(client -> EarlyJoinProbe.calls());
            Check.that(calls == 1, "the early-join probe fired " + calls + " times, not once");

            waitUntil(context, client -> Wdl.state() == CaptureState.RECORDING,
                    "auto-download never started recording after the join");

            TestServerContext server = fixture.server();
            BlockPos playerPos = context.computeOnClient(client -> client.player.blockPosition());
            int groundY = playerPos.getY();
            double feetX = playerPos.getX() + 0.5;
            double feetZ = playerPos.getZ() + 0.5;
            int awayX = playerPos.getX() + AWAY_BLOCKS;
            int awayZ = playerPos.getZ();

            server.runCommand("summon minecraft:item " + feetX + " " + groundY + " " + feetZ
                    + " {Item:{id:\"minecraft:bedrock\",count:1},CustomName:\"" + TAKEN + "\"}");
            waitUntil(context, client -> carries(client, Items.BEDROCK) && !EntityFixture.holdsNamed(client, TAKEN),
                    "the player never picked up the bedrock item");

            server.runCommand("execute at @p run summon minecraft:item ~5 ~ ~"
                    + " {Item:{id:\"minecraft:bedrock\",count:1},CustomName:\"" + LEFT + "\"}");
            waitUntil(context, client -> EntityFixture.holdsNamed(client, LEFT),
                    "the client never held the item summoned out of the player's reach");
            server.runCommand("tp @a " + awayX + " " + groundY + " " + awayZ);
            waitUntil(context, client -> client.player.getX() > awayX - 10, "the teleport never reached the client");
            waitUntil(context, client -> !EntityFixture.holdsNamed(client, LEFT),
                    "the client kept holding the item the player left behind");

            boolean peaceful = server.computeOnServer(
                    minecraftServer -> minecraftServer.overworld().getDifficulty() == Difficulty.PEACEFUL);
            if (peaceful) {
                setDifficulty(context, server, Difficulty.EASY);
            }
            BlockPos creeperAway = new BlockPos(awayX + AWAY_BLOCKS, groundY, awayZ);
            server.runCommand("forceload add " + creeperAway.getX() + " " + creeperAway.getZ());
            awaitOnServer(context, server, minecraftServer -> minecraftServer.overworld()
                    .areEntitiesLoaded(ChunkPos.asLong(creeperAway))
                    && minecraftServer.overworld().isPositionEntityTicking(creeperAway),
                    "the force-loaded chunk far away never loaded its entities on the server");
            context.waitTicks(SETTLE_TICKS);
            BlockPos stand = context.computeOnClient(client -> client.player.blockPosition());
            EntityFixture.summonCreeper(server, stand.getX() + 0.5 - BESIDE_BLOCKS, stand.getY(), stand.getZ() + 0.5,
                    UNNAMED_CREEPER, "");
            EntityFixture.summonCreeper(server, stand.getX() + 0.5 + BESIDE_BLOCKS, stand.getY(), stand.getZ() + 0.5,
                    KEPT_CREEPER, "CustomName:\"Kept\"");
            waitUntil(context, client -> EntityFixture.holds(client, UNNAMED_CREEPER)
                    && EntityFixture.holds(client, KEPT_CREEPER),
                    "the client never held both creepers summoned beside it");
            sprint(context, server, STAY_TICKS);
            server.runCommand("tp " + UNNAMED_CREEPER + " " + (creeperAway.getX() + 0.5) + " " + groundY + " "
                    + (creeperAway.getZ() + 0.5));
            waitUntil(context, client -> !EntityFixture.holds(client, UNNAMED_CREEPER),
                    "the client kept holding the unnamed creeper sent away");
            sprint(context, server, HOLD_TICKS);

            sendCommand(context, "wdl stop");
            waitUntil(context, client -> Wdl.state() == CaptureState.IDLE, "the controller did not return to idle");
            if (peaceful) {
                setDifficulty(context, server, Difficulty.PEACEFUL);
            }

            List<CompoundTag> saved = CaptureReadback.overworldEntityChunks(saveRoot).stream()
                    .flatMap(chunk -> CaptureReadback.entities(chunk).stream())
                    .toList();
            Check.that(EntityFixture.namedCount(saved, LEFT) > 0,
                    "the save-wide entity read missed the item that only left view, so the absence below proves "
                            + "nothing: " + saved);
            Check.that(EntityFixture.namedCount(saved, TAKEN) == 0,
                    "the item picked up during the auto-download was written to the save");
            Check.that(EntityFixture.uuidCount(saved, KEPT_CREEPER) == 1,
                    "the named creeper was not written once, so the absence below proves nothing: " + saved);
            Check.that(EntityFixture.uuidCount(saved, UNNAMED_CREEPER) == 0,
                    "the unnamed creeper the server stopped showing after the stay was written");

            List<String> finishLines = sessionLog.events().stream()
                    .map(event -> event.getMessage().getFormattedMessage())
                    .filter(message -> message.startsWith("entity capture: received"))
                    .toList();
            Check.that(finishLines.size() == 1, "expected one entity capture finish line, got " + finishLines);
            Matcher pickedUp = PICKED_UP.matcher(finishLines.get(0));
            Check.that(pickedUp.find(), "the finish line has no pickup counts: " + finishLines.get(0));
            Check.that(Long.parseLong(pickedUp.group(1)) + Long.parseLong(pickedUp.group(2)) >= 1,
                    "the pickup rules left out " + pickedUp.group(1) + " picked up and " + pickedUp.group(2)
                            + " picked up late, not at least 1 in all, so the absence is not their doing");
        }
    }

    private static void waitUntil(ClientGameTestContext context, Predicate<Minecraft> condition, String failure) {
        for (int tick = 0; tick < WAIT_TICKS && !context.computeOnClient(condition::test); tick++) {
            context.waitTick();
        }
        Check.that(context.computeOnClient(condition::test), failure);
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

    private static void setDifficulty(ClientGameTestContext context, TestServerContext server, Difficulty difficulty) {
        server.runCommand("difficulty " + difficulty.getSerializedName());
        waitUntil(context, client -> client.level.getDifficulty() == difficulty,
                "the client never took the difficulty " + difficulty.getSerializedName());
    }

    private static void sprint(ClientGameTestContext context, TestServerContext server, int ticks) {
        long until = server.computeOnServer(minecraftServer -> minecraftServer.overworld().getGameTime()) + ticks;
        server.runCommand("tick sprint " + ticks);
        BooleanSupplier sprinted = () -> server.computeOnServer(minecraftServer -> !minecraftServer.tickRateManager()
                .isSprinting() && minecraftServer.overworld().getGameTime() >= until);
        int bound = ticks + SPRINT_SLACK_TICKS;
        for (int tick = 0; tick < bound && !sprinted.getAsBoolean(); tick++) {
            context.waitTick();
        }
        Check.that(sprinted.getAsBoolean(), "the server never finished a sprint of " + ticks + " ticks within "
                + bound + " ticks");
        waitUntil(context, client -> client.level.getGameTime() >= until,
                "the client's level time never followed a sprint of " + ticks + " ticks");
        context.waitTicks(SETTLE_TICKS);
    }

    private static boolean carries(Minecraft client, Item item) {
        return client.player.getInventory().contains(stack -> stack.getItem() == item);
    }

    private static void sendCommand(ClientGameTestContext context, String command) {
        context.runOnClient(client -> {
            if (client.getConnection() != null) {
                client.getConnection().sendCommand(command);
            }
        });
    }

    private static Path configFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("wdl.properties");
    }

    private static byte[] readConfig() {
        try {
            return Files.readAllBytes(configFile());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void writeConfig(byte[] content) {
        Path path = configFile();
        try {
            Files.createDirectories(path.getParent());
            Files.write(path, content);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
