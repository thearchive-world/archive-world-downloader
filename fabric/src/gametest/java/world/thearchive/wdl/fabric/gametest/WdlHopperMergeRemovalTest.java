// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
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
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.WdlConfig;

/**
 * Hopper and merge axis: an item a hopper collected and an item merged into another stack are left out of the save, the
 * stack it merged into is written at its merged count, and an item that only left view is written.
 */
@SuppressWarnings("UnstableApiUsage")
public class WdlHopperMergeRemovalTest implements FabricClientGameTest {
    private static final String SESSION_LOGGER = "world.thearchive.wdl.adapter.LiveCaptureSession";
    private static final String FOLDER = "wdl-hopper-merge-removal";
    private static final Pattern HOPPER_AND_MERGED = Pattern.compile(
            "(\\d+) at a hopper \\+ (\\d+) merged into a stack");
    private static final String HOPPERED = "Hoppered";
    private static final String LEFT = "Left";
    private static final String ITEM_ID = "minecraft:item";
    private static final String COBBLESTONE_ID = "minecraft:cobblestone";
    private static final int SMALL_STACK = 3;
    private static final int LARGE_STACK = 5;
    private static final int MERGED_STACK = SMALL_STACK + LARGE_STACK;
    private static final int DROP_HEIGHT = 5;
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
            BlockPos hopper = new BlockPos(playerPos.getX() + 4, groundY, playerPos.getZ());
            BlockPos underHopper = hopper.below();
            int awayX = playerPos.getX() + AWAY_BLOCKS;
            int awayZ = playerPos.getZ();

            CaptureDriver run = CaptureDriver.start(context, new DownloadTarget(FOLDER, FOLDER, DownloadMode.NEW),
                    WdlConfig.DEFAULTS);
            run.tick(5);

            server.runCommand("setblock " + underHopper.getX() + " " + underHopper.getY() + " " + underHopper.getZ()
                    + " minecraft:stone");
            server.runCommand("setblock " + hopper.getX() + " " + hopper.getY() + " " + hopper.getZ()
                    + " minecraft:hopper");
            run.tickUntil(() -> context.computeOnClient(client -> client.level.getBlockState(underHopper)
                    .is(Blocks.STONE) && client.level.getBlockState(hopper).is(Blocks.HOPPER)),
                    "the client never saw the hopper on stone");

            server.runCommand("summon " + ITEM_ID + " " + (hopper.getX() + 0.5) + " " + (hopper.getY() + DROP_HEIGHT)
                    + " " + (hopper.getZ() + 0.5) + " {Item:{id:\"minecraft:dirt\",count:1},CustomName:\""
                    + HOPPERED + "\"}");
            run.tickUntil(() -> context.computeOnClient(client -> EntityFixture.holdsNamed(client, HOPPERED)),
                    "the client never held the item dropped onto the hopper");
            run.tickUntil(() -> server.computeOnServer(minecraftServer -> minecraftServer.overworld()
                    .getBlockEntity(hopper) instanceof Container container && holdsDirt(container)),
                    "the hopper never took the dirt item");
            run.tickUntil(() -> context.computeOnClient(client -> !EntityFixture.holdsNamed(client, HOPPERED)),
                    "the client kept holding the item the hopper took");

            double stackX = feetX - 4;
            double stackZ = feetZ + 4;
            server.runCommand("summon " + ITEM_ID + " " + stackX + " " + groundY + " " + stackZ
                    + " {Item:{id:\"" + COBBLESTONE_ID + "\",count:" + SMALL_STACK + "},PickupDelay:0s}");
            server.runCommand("summon " + ITEM_ID + " " + (stackX + 0.3) + " " + groundY + " " + stackZ
                    + " {Item:{id:\"" + COBBLESTONE_ID + "\",count:" + LARGE_STACK + "},PickupDelay:0s}");
            run.tickUntil(() -> context.computeOnClient(client -> cobblestoneCounts(client).size() == 2),
                    "the client never held both cobblestone items");
            run.tickUntil(() -> serverCobblestoneCounts(server).equals(List.of(MERGED_STACK)),
                    () -> "the two cobblestone items never merged into one of " + MERGED_STACK + " on the server: "
                            + serverCobblestoneCounts(server));
            run.tickUntil(() -> context.computeOnClient(client -> cobblestoneCounts(client)
                    .equals(List.of(MERGED_STACK))), () -> "the client never saw the merge: held counts "
                            + context.computeOnClient(WdlHopperMergeRemovalTest::cobblestoneCounts));

            server.runCommand("summon " + ITEM_ID + " " + feetX + " " + groundY + " " + (feetZ - 5)
                    + " {Item:{id:\"minecraft:bedrock\",count:1},CustomName:\"" + LEFT + "\"}");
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
            Check.that(EntityFixture.namedCount(saved, HOPPERED) == 0, "the item the hopper took was written");
            List<Integer> savedCobblestone = saved.stream()
                    .map(entity -> entity.getCompoundOrEmpty("Item"))
                    .filter(item -> COBBLESTONE_ID.equals(item.getString("id").orElse("")))
                    .map(item -> item.getIntOr("count", 0))
                    .toList();
            Check.that(savedCobblestone.equals(List.of(MERGED_STACK)),
                    "the save holds cobblestone items of " + savedCobblestone + ", not one of " + MERGED_STACK);

            List<String> finishLines = sessionLog.events().stream()
                    .map(event -> event.getMessage().getFormattedMessage())
                    .filter(message -> message.startsWith("entity capture: received"))
                    .toList();
            Check.that(finishLines.size() == 1, "expected one entity capture finish line, got " + finishLines);
            Matcher hopperAndMerged = HOPPER_AND_MERGED.matcher(finishLines.get(0));
            Check.that(hopperAndMerged.find(), "the finish line has no hopper and merge counts: " + finishLines.get(0));
            Check.that(Long.parseLong(hopperAndMerged.group(1)) >= 1 && Long.parseLong(hopperAndMerged.group(2)) >= 1,
                    "the rules left out " + hopperAndMerged.group(1) + " at a hopper and " + hopperAndMerged.group(2)
                            + " merged into a stack, not at least 1 and 1, so the absences are not their doing");
        }
    }

    private static boolean holdsDirt(Container container) {
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            if (container.getItem(slot).is(Items.DIRT)) {
                return true;
            }
        }
        return false;
    }

    private static List<Integer> cobblestoneCounts(Minecraft client) {
        List<Integer> counts = new ArrayList<>();
        for (Entity entity : client.level.entitiesForRendering()) {
            if (entity instanceof ItemEntity item && item.getItem().is(Items.COBBLESTONE)) {
                counts.add(item.getItem().getCount());
            }
        }
        return counts;
    }

    private static List<Integer> serverCobblestoneCounts(TestServerContext server) {
        try {
            return server.computeOnServer(minecraftServer -> {
                List<Integer> counts = new ArrayList<>();
                CommandSourceStack source = minecraftServer.createCommandSourceStack();
                for (Entity entity : new EntityArgument(false, false)
                        .parse(new StringReader("@e[type=" + ITEM_ID + "]"), ParseContext.of(source))
                        .findEntities(source)) {
                    if (entity instanceof ItemEntity item && item.getItem().is(Items.COBBLESTONE)) {
                        counts.add(item.getItem().getCount());
                    }
                }
                return counts;
            });
        } catch (CommandSyntaxException e) {
            throw new AssertionError("the item selector did not parse or run", e);
        }
    }
}
