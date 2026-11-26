// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;

@SuppressWarnings("UnstableApiUsage")
final class EntityFixture {
    private EntityFixture() {}

    static void summonNamedCow(TestServerContext server, double x, int y, double z, String name) {
        server.runCommand("summon minecraft:cow " + x + " " + y + " " + z + " {NoAI:1b,CustomName:'\"" + name
                + "\"'}");
    }

    static void summonCreeper(TestServerContext server, double x, int y, double z, UUID uuid, String extraTags) {
        server.runCommand("summon minecraft:creeper " + x + " " + y + " " + z + " {NoAI:1b,Silent:1b," + uuidTag(uuid)
                + (extraTags.isEmpty() ? "" : "," + extraTags) + "}");
    }

    static String uuidTag(UUID uuid) {
        int[] parts = UUIDUtil.uuidToIntArray(uuid);
        return "UUID:[I;" + parts[0] + "," + parts[1] + "," + parts[2] + "," + parts[3] + "]";
    }

    static boolean holdsNamed(Minecraft client, String name) {
        for (Entity entity : client.level.entitiesForRendering()) {
            if (name.equals(entity.getName().getString())) {
                return true;
            }
        }
        return false;
    }

    static boolean holds(Minecraft client, UUID uuid) {
        for (Entity entity : client.level.entitiesForRendering()) {
            if (uuid.equals(entity.getUUID())) {
                return true;
            }
        }
        return false;
    }

    static long namedCount(List<CompoundTag> entities, String name) {
        return entities.stream().filter(entity -> name.equals(customNameOf(entity))).count();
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

    static long uuidCount(List<CompoundTag> entities, UUID uuid) {
        return entities.stream().filter(entity -> CaptureReadback.entityUuid(entity).filter(uuid::equals).isPresent())
                .count();
    }
}
