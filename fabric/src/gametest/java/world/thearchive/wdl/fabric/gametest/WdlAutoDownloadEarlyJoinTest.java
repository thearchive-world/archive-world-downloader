// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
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
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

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

            sendCommand(context, "wdl stop");
            waitUntil(context, client -> Wdl.state() == CaptureState.IDLE, "the controller did not return to idle");

            List<CompoundTag> saved = CaptureReadback.overworldEntityChunks(saveRoot).stream()
                    .flatMap(chunk -> CaptureReadback.entities(chunk).stream())
                    .toList();
            Check.that(EntityFixture.namedCount(saved, LEFT) > 0,
                    "the save-wide entity read missed the item that only left view, so the absence below proves "
                            + "nothing: " + saved);
            Check.that(EntityFixture.namedCount(saved, TAKEN) == 0,
                    "the item picked up during the auto-download was written to the save");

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
