// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.ChunkPos;

import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.WdlConfig;

/**
 * The mobs are {@code NoAI}, so nothing walks them out of the chunk.
 */
@SuppressWarnings("UnstableApiUsage")
public class WdlOrderedToSitCaptureTest implements FabricClientGameTest {
    private static final UUID STRANGER = UUID.fromString("2d7a9c41-6e3b-4f85-b0d2-8c1e5a7f3b96");

    @Override
    public void runTest(ClientGameTestContext context) {
        try (MultiplayerFixture fixture = MultiplayerFixture.connect(context)) {
            TestServerContext server = fixture.server();

            ChunkPos playerChunk = context.computeOnClient(client -> client.player.chunkPosition());
            BlockPos base = context.computeOnClient(client -> client.player.blockPosition());
            UUID owner = context.computeOnClient(client -> client.player.getUUID());
            UUID account = context.computeOnClient(client -> client.getGameProfile().getId());
            Check.that(!owner.equals(account), "the server id " + owner + " must differ from the account id " + account
                    + ", or the owner checks pass without a rewrite");
            // A boat with a free seat boards a mob it touches, so the mobs stand four blocks from it, all inside the
            // player's chunk.
            BlockPos mobs = playerChunk.getMiddleBlockPosition(base.getY());
            String at = (mobs.getX() + 0.5) + " " + mobs.getY() + " " + (mobs.getZ() + 0.5);
            String boatAt = (mobs.getX() + 4.5) + " " + mobs.getY() + " " + (mobs.getZ() + 0.5);
            String pet = "NoAI:1b,Owner:" + intArray(owner);

            CaptureDriver run = CaptureDriver.start(context,
                    new DownloadTarget("wdl-ordered-to-sit", "wdl-ordered-to-sit", DownloadMode.NEW),
                    WdlConfig.DEFAULTS);
            run.tick(5);
            server.runCommand("summon minecraft:cat " + at + " {" + pet + ",Sitting:1b,CustomName:\"Sitter\"}");
            server.runCommand("summon minecraft:cat " + at + " {" + pet + ",Sitting:0b,CustomName:\"Stander\"}");
            server.runCommand("summon minecraft:oak_boat " + boatAt + " {Passengers:[{id:\"minecraft:cat\"," + pet
                    + ",Sitting:1b,CustomName:\"Rider\"}]}");
            server.runCommand("summon minecraft:cat " + at + " {NoAI:1b,Owner:" + intArray(STRANGER)
                    + ",CustomName:\"Stranger\"}");
            server.runCommand("summon minecraft:fox " + at + " {NoAI:1b,Trusted:[" + intArray(owner) + ","
                    + intArray(STRANGER) + "],CustomName:\"Truster\"}");
            Path saveRoot = run.tick(60).stopAndAwaitSave();

            Optional<CompoundTag> entityChunk = CaptureReadback.readEntityChunk(saveRoot, playerChunk);
            Check.that(entityChunk.isPresent(), "entity chunk " + playerChunk + " is missing from the save");
            List<CompoundTag> entities = CaptureReadback.entities(entityChunk.get());

            CompoundTag sitter = findMob(entities, "minecraft:cat", "Sitter");
            CompoundTag stander = findMob(entities, "minecraft:cat", "Stander");
            CompoundTag rider = findMob(passengers(findBoat(entities)), "minecraft:cat", "Rider");
            Check.that(sitting(sitter),
                    "the cat ordered to sit must read back Sitting:1b, or it stands up and teleports to its owner");
            Check.that(!sitting(stander), "the standing cat is the control and must not be ordered to sit");
            Check.that(sitting(rider),
                    "the sitting cat riding the boat must read back Sitting:1b under the boat's Passengers");

            for (CompoundTag cat : List.of(sitter, stander, rider)) {
                Optional<UUID> saved = ownerOf(cat);
                Check.that(saved.equals(Optional.of(account)), customNameOf(cat)
                        + " must be saved owned by the account id " + account + ", read " + saved);
            }
            Optional<UUID> strangerOwner = ownerOf(findMob(entities, "minecraft:cat", "Stranger"));
            Check.that(strangerOwner.equals(Optional.of(STRANGER)),
                    "a cat owned by another id must keep it, read " + strangerOwner);
            List<UUID> trusted = findMob(entities, "minecraft:fox", "Truster").getList("Trusted", Tag.TAG_INT_ARRAY)
                    .stream().map(NbtUtils::loadUUID).toList();
            Check.that(trusted.equals(List.of(account, STRANGER)),
                    "the fox must trust the account id in the server id's place and keep the other id, read "
                            + trusted);
        }
    }

    private static String intArray(UUID id) {
        return Arrays.stream(UUIDUtil.uuidToIntArray(id))
                .mapToObj(Integer::toString)
                .collect(Collectors.joining(",", "[I;", "]"));
    }

    private static Optional<UUID> ownerOf(CompoundTag mob) {
        return mob.hasUUID("Owner") ? Optional.of(mob.getUUID("Owner")) : Optional.empty();
    }

    private static boolean sitting(CompoundTag entity) {
        return entity.getBoolean("Sitting");
    }

    private static CompoundTag findMob(List<CompoundTag> entities, String type, String customName) {
        return entities.stream()
                .filter(entity -> entity.getString("id").equals(type))
                .filter(entity -> customName.equals(customNameOf(entity)))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no captured " + type + " named " + customName + " in: "
                        + entities.stream().map(entity -> (entity.contains("id") ? entity.getString("id") : "?"))
                                .toList()));
    }

    private static CompoundTag findBoat(List<CompoundTag> entities) {
        return entities.stream()
                .filter(entity -> entity.getString("id").equals("minecraft:oak_boat"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no captured boat in: "
                        + entities.stream().map(entity -> (entity.contains("id") ? entity.getString("id") : "?"))
                                .toList()));
    }

    private static List<CompoundTag> passengers(CompoundTag vehicle) {
        return vehicle.getList("Passengers", Tag.TAG_COMPOUND).stream().map(tag -> (CompoundTag) tag).toList();
    }

    /**
     * The custom name a mob was captured with: pre-1.21.5 writes CustomName as a serialized JSON text component, so a
     * plain literal arrives quoted.
     */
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
