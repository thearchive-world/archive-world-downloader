// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import world.thearchive.wdl.adapter.PlayerIds;

/** Moves a saved entity's owner from the server id to the singleplayer id. */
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
        Tag passengers = entity.get("Passengers");
        if (passengers instanceof ListTag) {
            for (Tag passenger : (ListTag) passengers) {
                if (passenger instanceof CompoundTag) {
                    rewrite((CompoundTag) passenger, serverId, singleplayerId);
                }
            }
        }
    }
}
