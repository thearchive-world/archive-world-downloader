// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.ParseContext;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.WdlConfig;

/**
 * Pickup axis: an item, an arrow, a trident and an XP orb the player picks up are left out of the save, and so is an
 * oak log whose first pickup puts a recipe-book packet between the take and the removal, while an item that only left
 * view is written.
 */
@SuppressWarnings("UnstableApiUsage")
public class WdlPickupRemovalTest implements FabricClientGameTest {
    private static final String SESSION_LOGGER = "world.thearchive.wdl.adapter.LiveCaptureSession";
    private static final String FOLDER = "wdl-pickup-removal";
    private static final Pattern PICKED_UP = Pattern.compile("(\\d+) picked up \\+ (\\d+) picked up late");
    private static final String TAKEN = "Taken";
    private static final String LEFT = "Left";
    private static final String ITEM_ID = "minecraft:item";
    private static final String ARROW_ID = "minecraft:arrow";
    private static final String TRIDENT_ID = "minecraft:trident";
    private static final String ORB_ID = "minecraft:experience_orb";
    private static final Set<String> PICKED_UP_IDS = Set.of(ARROW_ID, TRIDENT_ID, ORB_ID);
    private static final int AWAY_BLOCKS = 400;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (LogCapture sessionLog = new LogCapture(SESSION_LOGGER);
                MultiplayerFixture fixture = MultiplayerFixture.connect(context)) {
            TestServerContext server = fixture.server();
            SaveFixture.reset(context.computeOnClient(client -> client.getLevelSource().getBaseDir()), FOLDER);

            BlockPos playerPos = context.computeOnClient(client -> client.player.blockPosition());
            int groundY = playerPos.getY();
            double feetX = playerPos.getX() + 0.5;
            double feetZ = playerPos.getZ() + 0.5;
            int awayX = playerPos.getX() + AWAY_BLOCKS;
            int awayZ = playerPos.getZ();

            CaptureDriver run = CaptureDriver.start(context, new DownloadTarget(FOLDER, FOLDER, DownloadMode.NEW),
                    WdlConfig.DEFAULTS);
            run.tick(5);

            server.runCommand("summon minecraft:item " + feetX + " " + groundY + " " + feetZ
                    + " {Item:{id:\"minecraft:bedrock\",count:1},CustomName:\"" + TAKEN + "\"}");
            run.tickUntil(() -> context.computeOnClient(client -> carries(client, Items.BEDROCK)
                    && !EntityFixture.holdsNamed(client, TAKEN)), "the player never picked up the bedrock item");

            pickUpFromGround(context, server, run, ARROW_ID, Items.ARROW, feetX + 4, groundY, feetZ);
            pickUpFromGround(context, server, run, TRIDENT_ID, Items.TRIDENT, feetX, groundY, feetZ + 4);

            server.runCommand("execute at @p run summon " + ORB_ID + " ~ ~ ~ {Value:1}");
            run.tickUntil(() -> context.computeOnClient(client -> client.player.totalExperience > 0
                    && !holdsType(client, ORB_ID)), "the player never absorbed the XP orb");

            server.runCommand("execute at @p run summon " + ITEM_ID
                    + " ~ ~ ~ {Item:{id:\"minecraft:oak_log\",count:1}}");
            run.tickUntil(() -> context.computeOnClient(client -> carries(client, Items.OAK_LOG)
                    && !holdsType(client, ITEM_ID)), "the player never picked up the oak log");

            server.runCommand("execute at @p run summon " + ITEM_ID
                    + " ~5 ~ ~ {Item:{id:\"minecraft:bedrock\",count:1},CustomName:\"" + LEFT + "\"}");
            run.tickUntil(() -> context.computeOnClient(client -> EntityFixture.holdsNamed(client, LEFT)),
                    "the client never held the item summoned out of the player's reach");
            server.runCommand("tp @a " + awayX + " " + groundY + " " + awayZ);
            run.tickUntil(() -> context.computeOnClient(client -> client.player.getX() > awayX - 10),
                    "the teleport never reached the client");
            run.tickUntil(() -> context.computeOnClient(client -> !EntityFixture.holdsNamed(client, LEFT)),
                    "the client kept holding the item the player left behind");

            Path saveRoot = run.stopAndAwaitSave();

            List<CompoundTag> saved = CaptureReadback.overworldEntityChunks(saveRoot).stream()
                    .flatMap(chunk -> CaptureReadback.entities(chunk).stream())
                    .toList();
            Check.that(EntityFixture.namedCount(saved, LEFT) > 0,
                    "the save-wide entity read missed the item that only left view, so the absences below prove "
                            + "nothing: " + saved);
            Check.that(EntityFixture.namedCount(saved, TAKEN) == 0, "the picked-up bedrock item was written");
            Check.that(saved.stream().noneMatch(entity -> "minecraft:oak_log".equals(
                    entity.getCompoundOrEmpty("Item").getString("id").orElse(""))),
                    "the picked-up oak log was written");
            List<String> pickedUpWritten = saved.stream()
                    .map(entity -> entity.getString("id").orElse("?"))
                    .filter(PICKED_UP_IDS::contains)
                    .toList();
            Check.that(pickedUpWritten.isEmpty(), "picked-up entities were written to the save: " + pickedUpWritten);

            List<String> finishLines = sessionLog.events().stream()
                    .map(event -> event.getMessage().getFormattedMessage())
                    .filter(message -> message.startsWith("entity capture: received"))
                    .toList();
            Check.that(finishLines.size() == 1, "expected one entity capture finish line, got " + finishLines);
            Matcher pickedUp = PICKED_UP.matcher(finishLines.get(0));
            Check.that(pickedUp.find(), "the finish line has no pickup counts: " + finishLines.get(0));
            Check.that(Long.parseLong(pickedUp.group(1)) >= 4 && Long.parseLong(pickedUp.group(2)) >= 1,
                    "the pickup rules left out " + pickedUp.group(1) + " picked up and " + pickedUp.group(2)
                            + " picked up late, not at least 4 and 1, so the absences are not their doing");
        }
    }

    private static void pickUpFromGround(ClientGameTestContext context, TestServerContext server, CaptureDriver run,
            String typeId, Item pickedItem, double x, int groundY, double z) {
        server.runCommand("summon " + typeId + " " + x + " " + (groundY + 0.5) + " " + z + " {pickup:1b}");
        run.tickUntil(() -> inGroundOnServer(server, typeId), () -> "the " + typeId + " never landed in the ground");
        server.runCommand("tp @a " + x + " " + groundY + " " + z);
        run.tickUntil(() -> context.computeOnClient(client -> carries(client, pickedItem)
                && !holdsType(client, typeId)), () -> "the player never picked up the " + typeId);
    }

    private static boolean inGroundOnServer(TestServerContext server, String typeId) {
        try {
            return server.computeOnServer(minecraftServer -> {
                CommandSourceStack source = minecraftServer.createCommandSourceStack();
                return !new EntityArgument(false, false)
                        .parse(new StringReader("@e[type=" + typeId + ",nbt={inGround:1b}]"), ParseContext.of(source))
                        .findEntities(source)
                        .isEmpty();
            });
        } catch (CommandSyntaxException e) {
            throw new AssertionError("the in-ground selector for " + typeId + " did not parse or run", e);
        }
    }

    private static boolean carries(Minecraft client, Item item) {
        return client.player.getInventory().contains(stack -> stack.getItem() == item);
    }

    private static boolean holdsType(Minecraft client, String typeId) {
        for (Entity entity : client.level.entitiesForRendering()) {
            if (typeId.equals(EntityType.getKey(entity.getType()).toString())) {
                return true;
            }
        }
        return false;
    }
}
