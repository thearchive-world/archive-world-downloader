// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.util.List;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;

@SuppressWarnings("UnstableApiUsage")
final class EntityFixture {
    private EntityFixture() {}

    static void summonNamedCow(TestServerContext server, double x, int y, double z, String name) {
        server.runCommand("summon minecraft:cow " + x + " " + y + " " + z + " {NoAI:1b,CustomName:'\"" + name
                + "\"'}");
    }

    static boolean holdsNamed(Minecraft client, String name) {
        for (Entity entity : client.level.entitiesForRendering()) {
            if (name.equals(entity.getName().getString())) {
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
}
