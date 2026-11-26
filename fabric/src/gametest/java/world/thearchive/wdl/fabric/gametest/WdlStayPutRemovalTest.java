// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.GraphicsPreset;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.WdlConfig;

/**
 * Stay-put axis: after the player stayed in one place through the wait, an unnamed creeper the server stops showing is
 * left out of the save, while a named one and one the server showed again are written. A walk out of the place, a start
 * in spectator mode, a minecart moved out of the place and a settings packet each keep the unnamed one.
 */
@SuppressWarnings("UnstableApiUsage")
public class WdlStayPutRemovalTest implements FabricClientGameTest {
    private static final String SESSION_LOGGER = "world.thearchive.wdl.adapter.LiveCaptureSession";
    private static final Pattern STAY_PUT_DROPS = Pattern.compile(
            "\\+ (\\d+) despawning mobs out of view during a stay;");
    private static final String KEPT_NAME = "CustomName:\"Kept\"";
    private static final String PERSISTENT = "PersistenceRequired:1b";
    private static final int BESIDE_BLOCKS = 12;
    private static final int RETURN_OFFSET_BLOCKS = 4;
    private static final int AWAY_BLOCKS = 400;
    private static final int STAY_TICKS = 1900;
    private static final int HOLD_TICKS = 200;
    private static final int SETTLE_DRIVER_TICKS = 30;
    private static final int SETTINGS_DRIVER_TICKS = 5;
    private static final int SPRINT_SLACK_TICKS = 600;
    private static final int WALK_WAIT_TICKS = 200;
    private static final long UUID_HIGH = 0x5374617950757400L;
    private static final UUID STAYS_SHOWN_AGAIN = new UUID(UUID_HIGH, 1);
    private static final UUID STAYS_UNNAMED = new UUID(UUID_HIGH, 2);
    private static final UUID STAYS_KEPT = new UUID(UUID_HIGH, 3);
    private static final UUID WALK_UNNAMED = new UUID(UUID_HIGH, 4);
    private static final UUID WALK_KEPT = new UUID(UUID_HIGH, 5);
    private static final UUID SPECTATOR_UNNAMED = new UUID(UUID_HIGH, 6);
    private static final UUID SPECTATOR_KEPT = new UUID(UUID_HIGH, 7);
    private static final UUID SEATED_CART = new UUID(UUID_HIGH, 8);
    private static final UUID SEATED_UNNAMED = new UUID(UUID_HIGH, 9);
    private static final UUID SEATED_KEPT = new UUID(UUID_HIGH, 10);
    private static final UUID SEATED_AFTER_MOVE = new UUID(UUID_HIGH, 11);
    private static final UUID OPTIONS_UNNAMED = new UUID(UUID_HIGH, 12);
    private static final UUID OPTIONS_KEPT = new UUID(UUID_HIGH, 13);

    @Override
    public void runTest(ClientGameTestContext context) {
        try (MultiplayerFixture fixture = MultiplayerFixture.connect(context)) {
            TestServerContext server = fixture.server();
            Path saves = context.computeOnClient(client -> client.getLevelSource().getBaseDir());
            boolean peaceful = server.computeOnServer(
                    minecraftServer -> minecraftServer.overworld().getDifficulty() == Difficulty.PEACEFUL);

            BlockPos start = playerBlock(context);
            BlockPos away = start.offset(AWAY_BLOCKS, 0, 0);
            server.runCommand("forceload add " + away.getX() + " " + away.getZ());
            awaitOnServer(context, server, minecraftServer -> minecraftServer.overworld()
                    .areEntitiesActuallyLoadedAndTicking(ChunkPos.containing(away)),
                    "the force-loaded chunk far away never loaded its entities on the server");

            withMonsters(context, server, peaceful, () -> stays(context, server, saves, away));
            withMonsters(context, server, peaceful, () -> walksOff(context, server, saves, away));
            withMonsters(context, server, peaceful, () -> startsAsSpectator(context, server, saves, away));
            withMonsters(context, server, peaceful, () -> startsSeated(context, server, saves, away));
            withMonsters(context, server, peaceful, () -> savesTheOptions(context, server, saves, away));
        }
    }

    private static void stays(ClientGameTestContext context, TestServerContext server, Path saves, BlockPos away) {
        try (LogCapture sessionLog = new LogCapture(SESSION_LOGGER)) {
            BlockPos origin = playerBlock(context);
            double shownX = origin.getX() + 0.5;
            double shownZ = origin.getZ() + 0.5 - BESIDE_BLOCKS;
            BlockPos shownAt = BlockPos.containing(shownX, origin.getY(), shownZ);
            server.runCommand("forceload add " + shownAt.getX() + " " + shownAt.getZ());
            awaitOnServer(context, server, minecraftServer -> minecraftServer.overworld()
                    .areEntitiesActuallyLoadedAndTicking(ChunkPos.containing(shownAt)),
                    "the force-loaded chunk beside the player never loaded its entities on the server");
            EntityFixture.summonCreeper(server, shownX, origin.getY(), shownZ, STAYS_SHOWN_AGAIN, PERSISTENT);
            context.waitFor(client -> EntityFixture.holds(client, STAYS_SHOWN_AGAIN));

            CaptureDriver run = startDownload(context, saves, "wdl-stay-put-stays");
            sendAway(run, context, server, away, STAYS_SHOWN_AGAIN);
            double returnX = shownX + RETURN_OFFSET_BLOCKS;
            server.runCommand("tp " + STAYS_SHOWN_AGAIN + " " + returnX + " " + origin.getY() + " " + shownZ);
            run.tickUntil(() -> context.computeOnClient(client -> EntityFixture.holds(client, STAYS_SHOWN_AGAIN)),
                    "the creeper sent away never came back to the client");

            summonPair(run, context, server, origin, STAYS_UNNAMED, STAYS_KEPT);
            sprint(run, context, server, STAY_TICKS);
            sendAway(run, context, server, away, STAYS_SHOWN_AGAIN, STAYS_UNNAMED, STAYS_KEPT);
            sprint(run, context, server, HOLD_TICKS);
            List<CompoundTag> saved = stopAndRead(run);

            Check.that(EntityFixture.uuidCount(saved, STAYS_KEPT) == 1,
                    "the save-wide entity read did not find the named creeper once, so the absence below proves "
                            + "nothing: " + saved);
            Check.that(EntityFixture.uuidCount(saved, STAYS_UNNAMED) == 0,
                    "the unnamed creeper the server stopped showing after the stay was written");
            List<CompoundTag> shownAgain = saved.stream()
                    .filter(entity -> CaptureReadback.entityUuid(entity).filter(STAYS_SHOWN_AGAIN::equals).isPresent())
                    .toList();
            Check.that(shownAgain.size() == 1,
                    "the creeper in view at the start and shown again during the download was not written once");
            // The copy primed at the start stands where the creeper stood then and is written even when the rule drops
            // the later record, so only the return spot shows that the shown-again sign kept it.
            ListTag position = shownAgain.get(0).getListOrEmpty("Pos");
            Check.that(Math.abs(position.getDoubleOr(0, 0) - returnX) < 0.5
                    && Math.abs(position.getDoubleOr(2, 0) - shownZ) < 0.5,
                    "the creeper shown again was written at " + position + ", not where it came back to (" + returnX
                            + ", " + shownZ + "), so its copy primed at the start was written in place of the kept "
                            + "record");

            List<String> finishLines = sessionLog.events().stream()
                    .map(event -> event.getMessage().getFormattedMessage())
                    .filter(message -> message.startsWith("entity capture: received"))
                    .toList();
            Check.that(finishLines.size() == 1, "expected one entity capture finish line, got " + finishLines);
            Matcher drops = STAY_PUT_DROPS.matcher(finishLines.get(0));
            Check.that(drops.find(), "the finish line has no stay-put count: " + finishLines.get(0));
            Check.that(Long.parseLong(drops.group(1)) >= 1, "the stay-put rule left out " + drops.group(1)
                    + " despawning mobs, not at least 1, so the absence is not its doing");
        }
    }

    private static void walksOff(ClientGameTestContext context, TestServerContext server, Path saves,
            BlockPos away) {
        context.runOnClient(client -> {
            client.player.setYRot(0.0f);
            client.player.setXRot(0.0f);
        });
        BlockPos origin = playerBlock(context);
        CaptureDriver run = startDownload(context, saves, "wdl-stay-put-walks-off");
        summonPair(run, context, server, origin, WALK_UNNAMED, WALK_KEPT);
        sprint(run, context, server, STAY_TICKS);
        walk(context, run);
        sendAway(run, context, server, away, WALK_UNNAMED, WALK_KEPT);
        sprint(run, context, server, HOLD_TICKS);
        List<CompoundTag> saved = stopAndRead(run);

        Check.that(EntityFixture.uuidCount(saved, WALK_KEPT) == 1,
                "the named creeper was not written once after the walk: " + saved);
        Check.that(EntityFixture.uuidCount(saved, WALK_UNNAMED) == 1,
                "the unnamed creeper hidden after the player walked out of the place was not written once");
    }

    private static void startsAsSpectator(ClientGameTestContext context, TestServerContext server, Path saves,
            BlockPos away) {
        GameType mode = context.computeOnClient(client -> client.gameMode.getPlayerMode());
        Check.that(mode != GameType.SPECTATOR, "the player was in spectator mode before the leg put it there");
        server.runCommand("gamemode spectator @a");
        context.waitFor(client -> client.gameMode.getPlayerMode() == GameType.SPECTATOR);

        BlockPos origin = playerBlock(context);
        CaptureDriver run = startDownload(context, saves, "wdl-stay-put-spectator");
        summonPair(run, context, server, origin, SPECTATOR_UNNAMED, SPECTATOR_KEPT);
        sprint(run, context, server, STAY_TICKS);
        sendAway(run, context, server, away, SPECTATOR_UNNAMED, SPECTATOR_KEPT);
        sprint(run, context, server, HOLD_TICKS);
        Check.that(context.computeOnClient(client -> client.gameMode.getPlayerMode() == GameType.SPECTATOR),
                "the client left spectator mode during the download");
        List<CompoundTag> saved = stopAndRead(run);

        server.runCommand("gamemode " + mode.getSerializedName() + " @a");
        context.waitFor(client -> client.gameMode.getPlayerMode() == mode);

        Check.that(EntityFixture.uuidCount(saved, SPECTATOR_KEPT) == 1,
                "the named creeper was not written once in the spectator download: " + saved);
        Check.that(EntityFixture.uuidCount(saved, SPECTATOR_UNNAMED) == 1,
                "the unnamed creeper hidden from a spectator was not written once");
    }

    private static void startsSeated(ClientGameTestContext context, TestServerContext server, Path saves,
            BlockPos away) {
        BlockPos seat = playerBlock(context);
        double cartX = seat.getX() + 0.5;
        double cartZ = seat.getZ() + 0.5;
        server.runCommand("setblock " + seat.getX() + " " + seat.getY() + " " + seat.getZ() + " minecraft:rail");
        context.waitFor(client -> client.level.getBlockState(seat).is(Blocks.RAIL));
        server.runCommand("summon minecraft:minecart " + cartX + " " + seat.getY() + " " + cartZ + " {"
                + EntityFixture.uuidTag(SEATED_CART) + "}");
        context.waitFor(client -> EntityFixture.holds(client, SEATED_CART));
        server.runCommand("ride @p mount " + SEATED_CART);
        context.waitFor(WdlStayPutRemovalTest::ridesCart);

        CaptureDriver run = startDownload(context, saves, "wdl-stay-put-seated");
        summonPair(run, context, server, seat, SEATED_UNNAMED, SEATED_KEPT);
        sprint(run, context, server, STAY_TICKS);
        sendAway(run, context, server, away, SEATED_UNNAMED);
        sprint(run, context, server, HOLD_TICKS);

        EntityFixture.summonCreeper(server, cartX - BESIDE_BLOCKS, seat.getY(), cartZ + BESIDE_BLOCKS / 2.0,
                SEATED_AFTER_MOVE, "");
        run.tickUntil(() -> context.computeOnClient(client -> EntityFixture.holds(client, SEATED_AFTER_MOVE)),
                "the client never held the creeper summoned before the cart moved");
        double movedZ = cartZ + BESIDE_BLOCKS;
        server.runCommand("tp " + SEATED_CART + " " + cartX + " " + seat.getY() + " " + movedZ);
        run.tickUntil(() -> context.computeOnClient(client -> cartStandsAt(client, cartX, movedZ)),
                "the client's cart never stood " + BESIDE_BLOCKS + " blocks on");
        Check.that(context.computeOnClient(WdlStayPutRemovalTest::ridesCart),
                "the teleport of the cart unseated the player");
        sendAway(run, context, server, away, SEATED_AFTER_MOVE, SEATED_KEPT);
        sprint(run, context, server, HOLD_TICKS);
        List<CompoundTag> saved = stopAndRead(run);

        Check.that(EntityFixture.uuidCount(saved, SEATED_KEPT) == 1,
                "the save-wide entity read did not find the named creeper once, so the absence below proves "
                        + "nothing: " + saved);
        Check.that(EntityFixture.uuidCount(saved, SEATED_UNNAMED) == 0,
                "the unnamed creeper hidden after a stay in the parked cart was written");
        Check.that(EntityFixture.uuidCount(saved, SEATED_AFTER_MOVE) == 1,
                "the unnamed creeper hidden after the cart moved out of the place was not written once");
    }

    private static void savesTheOptions(ClientGameTestContext context, TestServerContext server, Path saves,
            BlockPos away) {
        server.runCommand("ride @p dismount");
        context.waitFor(client -> client.player.getVehicle() == null);
        int original = context.computeOnClient(client -> client.options.renderDistance().get());
        GraphicsPreset preset = context.computeOnClient(client -> client.options.graphicsPreset().get());
        int changed = original == 12 ? 10 : 12;

        BlockPos origin = playerBlock(context);
        CaptureDriver run = startDownload(context, saves, "wdl-stay-put-options");
        summonPair(run, context, server, origin, OPTIONS_UNNAMED, OPTIONS_KEPT);
        sprint(run, context, server, STAY_TICKS);
        Check.that(requestedViewDistance(server) != changed,
                "the server already held the render distance the leg is about to send");
        context.runOnClient(client -> {
            client.options.renderDistance().set(changed);
            client.options.save();
        });
        run.tickUntil(() -> requestedViewDistance(server) == changed,
                "the server never received the client's settings packet");
        run.tick(SETTINGS_DRIVER_TICKS);
        sendAway(run, context, server, away, OPTIONS_UNNAMED, OPTIONS_KEPT);
        sprint(run, context, server, HOLD_TICKS);
        List<CompoundTag> saved = stopAndRead(run);

        context.runOnClient(client -> {
            client.options.renderDistance().set(original);
            client.options.graphicsPreset().set(preset);
            client.options.save();
        });
        awaitOnServer(context, server, minecraftServer -> minecraftServer.getPlayerList().getPlayers().get(0)
                .requestedViewDistance() == original, "the server never received the restored render distance");

        Check.that(EntityFixture.uuidCount(saved, OPTIONS_KEPT) == 1,
                "the named creeper was not written once after the settings packet: " + saved);
        Check.that(EntityFixture.uuidCount(saved, OPTIONS_UNNAMED) == 1,
                "the unnamed creeper hidden after the client sent its settings was not written once");
    }

    private static void withMonsters(ClientGameTestContext context, TestServerContext server, boolean peaceful,
            Runnable leg) {
        if (peaceful) {
            setDifficulty(context, server, Difficulty.EASY);
        }
        leg.run();
        if (peaceful) {
            setDifficulty(context, server, Difficulty.PEACEFUL);
        }
    }

    private static void setDifficulty(ClientGameTestContext context, TestServerContext server, Difficulty difficulty) {
        server.runCommand("difficulty " + difficulty.getSerializedName());
        context.waitFor(client -> client.level.getDifficulty() == difficulty);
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

    private static CaptureDriver startDownload(ClientGameTestContext context, Path saves, String folder) {
        SaveFixture.reset(saves, folder);
        CaptureDriver run = CaptureDriver.start(context, new DownloadTarget(folder, folder, DownloadMode.NEW),
                WdlConfig.DEFAULTS);
        run.tick(SETTLE_DRIVER_TICKS);
        return run;
    }

    private static void summonPair(CaptureDriver run, ClientGameTestContext context, TestServerContext server,
            BlockPos origin, UUID unnamed, UUID kept) {
        EntityFixture.summonCreeper(server, origin.getX() + 0.5 - BESIDE_BLOCKS, origin.getY(), origin.getZ() + 0.5,
                unnamed, "");
        EntityFixture.summonCreeper(server, origin.getX() + 0.5 + BESIDE_BLOCKS, origin.getY(), origin.getZ() + 0.5,
                kept, KEPT_NAME);
        run.tickUntil(() -> context.computeOnClient(client -> EntityFixture.holds(client, unnamed)
                && EntityFixture.holds(client, kept)), "the client never held both creepers summoned beside it");
    }

    private static void sprint(CaptureDriver run, ClientGameTestContext context, TestServerContext server,
            int ticks) {
        long until = server.computeOnServer(minecraftServer -> minecraftServer.overworld().getGameTime()) + ticks;
        server.runCommand("tick sprint " + ticks);
        int bound = ticks + SPRINT_SLACK_TICKS;
        tickUntilSprinted(run, bound, () -> server.computeOnServer(minecraftServer -> !minecraftServer
                .tickRateManager().isSprinting() && minecraftServer.overworld().getGameTime() >= until),
                () -> "the server never finished a sprint of " + ticks + " ticks (game time "
                        + server.computeOnServer(minecraftServer -> minecraftServer.overworld().getGameTime())
                        + ", wanted " + until + ")");
        tickUntilSprinted(run, bound, () -> context.computeOnClient(client -> client.level.getGameTime() >= until),
                () -> "the client's level time never followed a sprint of " + ticks + " ticks");
        run.tick(SETTLE_DRIVER_TICKS);
    }

    private static void tickUntilSprinted(CaptureDriver run, int bound, BooleanSupplier condition,
            Supplier<String> failure) {
        for (int tick = 0; tick < bound && !condition.getAsBoolean(); tick++) {
            run.tick(1);
        }
        if (!condition.getAsBoolean()) {
            throw new AssertionError(failure.get() + " within " + bound + " driver ticks");
        }
    }

    private static void sendAway(CaptureDriver run, ClientGameTestContext context, TestServerContext server,
            BlockPos away, UUID... creepers) {
        for (UUID creeper : creepers) {
            server.runCommand("tp " + creeper + " " + (away.getX() + 0.5) + " " + away.getY() + " "
                    + (away.getZ() + 0.5));
        }
        run.tickUntil(() -> context.computeOnClient(client -> {
            for (UUID creeper : creepers) {
                if (EntityFixture.holds(client, creeper)) {
                    return false;
                }
            }
            return true;
        }), "the client kept holding a creeper sent away");
    }

    private static void walk(ClientGameTestContext context, CaptureDriver run) {
        Vec3 from = context.computeOnClient(client -> client.player.position());
        context.runOnClient(client -> client.setScreen(null));
        context.getInput().holdKey(options -> options.keyUp);
        boolean walked = false;
        for (int tick = 0; tick < WALK_WAIT_TICKS && !walked; tick++) {
            run.tick(1);
            walked = context.computeOnClient(client -> client.player.position().distanceTo(from)) >= BESIDE_BLOCKS;
        }
        context.getInput().releaseKey(options -> options.keyUp);
        Check.that(walked, "the player never walked " + BESIDE_BLOCKS + " blocks within " + WALK_WAIT_TICKS
                + " ticks");
    }

    private static List<CompoundTag> stopAndRead(CaptureDriver run) {
        Path saveRoot = run.stopAndAwaitSave();
        return CaptureReadback.overworldEntityChunks(saveRoot).stream()
                .flatMap(chunk -> CaptureReadback.entities(chunk).stream())
                .toList();
    }

    private static BlockPos playerBlock(ClientGameTestContext context) {
        return context.computeOnClient(client -> client.player.blockPosition());
    }

    private static boolean ridesCart(Minecraft client) {
        Entity vehicle = client.player.getVehicle();
        return vehicle != null && SEATED_CART.equals(vehicle.getUUID());
    }

    private static boolean cartStandsAt(Minecraft client, double x, double z) {
        for (Entity entity : client.level.entitiesForRendering()) {
            if (SEATED_CART.equals(entity.getUUID())) {
                return Math.abs(entity.getX() - x) < 0.1 && Math.abs(entity.getZ() - z) < 0.1;
            }
        }
        return false;
    }

    private static int requestedViewDistance(TestServerContext server) {
        return server.computeOnServer(minecraftServer -> minecraftServer.getPlayerList().getPlayers().get(0)
                .requestedViewDistance());
    }
}
