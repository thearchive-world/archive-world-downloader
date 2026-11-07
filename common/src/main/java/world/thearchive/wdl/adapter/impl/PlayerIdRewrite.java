// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;

import world.thearchive.wdl.adapter.PlayerIds;

/** Moves a saved entity's owner and fox trust entries from the server id to the singleplayer id. */
final class PlayerIdRewrite {
    private PlayerIdRewrite() {}

    static void apply(CompoundTag entityTag, PlayerIds ids) {
        if (!ids.differ()) {
            return;
        }
        rewrite(entityTag, ids.serverId(), ids.singleplayerId());
    }

    private static void rewrite(CompoundTag entity, UUID serverId, UUID singleplayerId) {
        if (serverId.toString().equals(entity.getString("OwnerUUID"))) {
            entity.putString("OwnerUUID", singleplayerId.toString());
        }
        Tag trusted = entity.get("TrustedUUIDs");
        if (trusted instanceof ListTag) {
            ListTag entries = (ListTag) trusted;
            CompoundTag server = NbtUtils.createUUIDTag(serverId);
            for (int i = 0; i < entries.size(); i++) {
                if (server.equals(entries.get(i))) {
                    entries.set(i, NbtUtils.createUUIDTag(singleplayerId));
                }
            }
        }
        Tag passengers = entity.get("Passengers");
        if (passengers instanceof ListTag) {
            ListTag riders = (ListTag) passengers;
            for (int i = 0; i < riders.size(); i++) {
                Tag passenger = riders.get(i);
                if (passenger instanceof CompoundTag) {
                    rewrite((CompoundTag) passenger, serverId, singleplayerId);
                }
            }
        }
    }
}
