// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.WdlConfig;

/**
 * Entity removal axis: a mob killed in view and a snowball and a firework rocket that ended in view are left out of the
 * save, while a mob that only left view is written.
 *
 * <p>The wait on the left-view cow reaching the disk is what makes this a test of the per-tick removal poll: the
 * teleport writes the starting chunk's held entities before the finish, so without that poll the dead cow is written
 * there, out of the finish poll's reach.
 */
@SuppressWarnings("UnstableApiUsage")
public class WdlEndedEntityRemovalTest implements FabricClientGameTest {
    private static final String SESSION_LOGGER = "world.thearchive.wdl.adapter.LiveCaptureSession";
    private static final Pattern LEFT_OUT = Pattern.compile("left out (\\d+) killed \\+ (\\d+) ended projectiles");
    private static final String DOOMED = "Doomed";
    private static final String LEAVER = "Leaver";
    private static final Set<EntityType<?>> PROJECTILE_TYPES = Set.of(EntityType.SNOWBALL,
            EntityType.FIREWORK_ROCKET);
    private static final Set<String> PROJECTILE_IDS = Set.of("minecraft:snowball", "minecraft:egg",
            "minecraft:firework_rocket");
    private static final int TELEPORT_BLOCKS = 400;
    private static final int WAIT_TICKS = 200;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (LogCapture sessionLog = new LogCapture(SESSION_LOGGER);
                MultiplayerFixture fixture = MultiplayerFixture.connect(context)) {
            TestServerContext server = fixture.server();

            ChunkPos startChunk = context.computeOnClient(client -> client.player.chunkPosition());
            BlockPos playerPos = context.computeOnClient(client -> client.player.blockPosition());
            int groundY = playerPos.getY();
            int minX = startChunk.getMinBlockX();
            int minZ = startChunk.getMinBlockZ();

            CaptureDriver run = CaptureDriver.start(context,
                    new DownloadTarget("wdl-ended-entity-removal", "wdl-ended-entity-removal", DownloadMode.NEW),
                    WdlConfig.DEFAULTS);
            run.tick(5);

            server.runCommand("summon minecraft:cow " + (minX + 3.5) + " " + groundY + " " + (minZ + 3.5)
                    + " {NoAI:1b,CustomName:'\"" + DOOMED + "\"'}");
            server.runCommand("summon minecraft:cow " + (minX + 12.5) + " " + groundY + " " + (minZ + 12.5)
                    + " {NoAI:1b,CustomName:'\"" + LEAVER + "\"'}");
            tickUntil(run, () -> context.computeOnClient(client -> holdsNamed(client, DOOMED)
                    && holdsNamed(client, LEAVER)), "the client never held both summoned cows");

            server.runCommand("kill @e[type=minecraft:cow,name=" + DOOMED + "]");
            tickUntil(run, () -> context.computeOnClient(client -> !holdsNamed(client, DOOMED)),
                    "the killed cow was never removed from the client's level");

            server.runCommand("summon minecraft:snowball " + (minX + 3.5) + " " + (groundY + 20) + " "
                    + (minZ + 12.5));
            server.runCommand("summon minecraft:firework_rocket " + (minX + 8.5) + " " + (groundY + 1) + " "
                    + (minZ + 8.5) + " {LifeTime:10}");
            Set<EntityType<?>> seen = new HashSet<>();
            tickUntil(run, () -> context.computeOnClient(client -> {
                Set<EntityType<?>> present = projectileTypes(client);
                seen.addAll(present);
                return seen.equals(PROJECTILE_TYPES) && present.isEmpty();
            }), () -> "the client did not see the snowball and the firework each spawn and end: seen "
                    + seen);

            server.runCommand("tp @a " + (playerPos.getX() + TELEPORT_BLOCKS) + " " + groundY + " "
                    + playerPos.getZ());
            tickUntil(run, () -> context.computeOnClient(
                    client -> client.player.getX() > playerPos.getX() + TELEPORT_BLOCKS - 10),
                    "the teleport never reached the client");
            Path liveSaveRoot = run.saveRoot();
            AtomicReference<@Nullable RuntimeException> lastReadFailure = new AtomicReference<>();
            tickUntil(run, () -> {
                try {
                    return CaptureReadback.readEntityChunkWhileRecording(liveSaveRoot, startChunk)
                            .map(chunk -> hasNamed(CaptureReadback.entities(chunk), LEAVER))
                            .orElse(false);
                } catch (RuntimeException e) {
                    lastReadFailure.set(e);
                    return false;
                }
            }, () -> "the starting chunk's held entities were not written while the download ran, so the finish "
                    + "poll could hide a broken per-tick poll (last read failure: " + lastReadFailure.get() + ")");

            Path saveRoot = run.stopAndAwaitSave();

            Optional<CompoundTag> startEntities = CaptureReadback.readEntityChunk(saveRoot, startChunk);
            Check.that(startEntities.isPresent(), "entity chunk " + startChunk + " is missing from the save");
            Check.that(hasNamed(CaptureReadback.entities(startEntities.get()), LEAVER),
                    "the cow that only left view is absent from its entity chunk: "
                            + CaptureReadback.entities(startEntities.get()));

            List<CompoundTag> saved = CaptureReadback.overworldEntityChunks(saveRoot).stream()
                    .flatMap(chunk -> CaptureReadback.entities(chunk).stream())
                    .toList();
            Check.that(hasNamed(saved, LEAVER), "the save-wide entity read missed the cow that only left view, so "
                    + "the absences below prove nothing");
            Check.that(!hasNamed(saved, DOOMED), "the killed cow was written to the save");
            List<String> endedProjectiles = saved.stream()
                    .map(entity -> entity.contains("id") ? entity.getString("id") : "?")
                    .filter(PROJECTILE_IDS::contains)
                    .toList();
            Check.that(endedProjectiles.isEmpty(), "ended projectiles were written to the save: " + endedProjectiles);

            List<String> finishLines = sessionLog.events().stream()
                    .map(event -> event.getMessage().getFormattedMessage())
                    .filter(message -> message.startsWith("entity capture: received"))
                    .toList();
            Check.that(finishLines.size() == 1, "expected one entity capture finish line, got " + finishLines);
            Matcher leftOut = LEFT_OUT.matcher(finishLines.get(0));
            Check.that(leftOut.find(), "the finish line has no left-out counts: " + finishLines.get(0));
            Check.that(leftOut.group(1).equals("1") && leftOut.group(2).equals("2"),
                    "the removal rules left out " + leftOut.group(1) + " killed and " + leftOut.group(2)
                            + " ended projectiles, not 1 and 2, so the absences are not their doing");
        }
    }

    private static void tickUntil(CaptureDriver run, BooleanSupplier condition, String failure) {
        tickUntil(run, condition, () -> failure);
    }

    private static void tickUntil(CaptureDriver run, BooleanSupplier condition, Supplier<String> failure) {
        for (int tick = 0; tick < WAIT_TICKS; tick++) {
            if (condition.getAsBoolean()) {
                return;
            }
            run.tick(1);
        }
        if (!condition.getAsBoolean()) {
            throw new AssertionError(failure.get() + " within " + WAIT_TICKS + " ticks");
        }
    }

    private static boolean holdsNamed(Minecraft client, String name) {
        for (Entity entity : client.level.entitiesForRendering()) {
            if (name.equals(entity.getName().getString())) {
                return true;
            }
        }
        return false;
    }

    private static Set<EntityType<?>> projectileTypes(Minecraft client) {
        Set<EntityType<?>> present = new HashSet<>();
        for (Entity entity : client.level.entitiesForRendering()) {
            if (PROJECTILE_TYPES.contains(entity.getType())) {
                present.add(entity.getType());
            }
        }
        return present;
    }

    private static boolean hasNamed(List<CompoundTag> entities, String name) {
        return entities.stream().anyMatch(entity -> name.equals(customNameOf(entity)));
    }

    private static String customNameOf(CompoundTag entity) {
        String json = entity.getString("CustomName");
        if (json.isEmpty()) {
            return "";
        }
        JsonElement name = JsonParser.parseString(json);
        if (name.isJsonPrimitive()) {
            return name.getAsString();
        }
        return name.isJsonObject() && name.getAsJsonObject().has("text")
                ? name.getAsJsonObject().get("text").getAsString()
                : "";
    }
}
