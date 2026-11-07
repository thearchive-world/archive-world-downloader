// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import java.util.Arrays;
import java.util.UUID;
import net.minecraft.core.SerializableUUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;

import world.thearchive.wdl.adapter.PlayerIds;

/** Moves a saved entity's owner and fox trust entries from the server id to the singleplayer id. */
final class PlayerIdRewrite {
    private PlayerIdRewrite() {}

    static void apply(CompoundTag entityTag, PlayerIds ids) {
        if (!ids.differ()) {
            return;
        }
        rewrite(entityTag, SerializableUUID.uuidToIntArray(ids.serverId()), ids.singleplayerId());
    }

    private static void rewrite(CompoundTag entity, int[] serverId, UUID singleplayerId) {
        if (entity.get("Owner") instanceof IntArrayTag owner && Arrays.equals(owner.getAsIntArray(), serverId)) {
            entity.putIntArray("Owner", SerializableUUID.uuidToIntArray(singleplayerId));
        }
        if (entity.get("Trusted") instanceof ListTag trusted) {
            for (int i = 0; i < trusted.size(); i++) {
                if (trusted.get(i) instanceof IntArrayTag entry && Arrays.equals(entry.getAsIntArray(), serverId)) {
                    trusted.set(i, new IntArrayTag(SerializableUUID.uuidToIntArray(singleplayerId)));
                }
            }
        }
        if (entity.get("Passengers") instanceof ListTag passengers) {
            for (int i = 0; i < passengers.size(); i++) {
                if (passengers.get(i) instanceof CompoundTag passenger) {
                    rewrite(passenger, serverId, singleplayerId);
                }
            }
        }
    }
}
