// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import java.util.Arrays;
import java.util.UUID;
import net.minecraft.core.SerializableUUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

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
        Tag owner = entity.get("Owner");
        if (owner instanceof IntArrayTag && Arrays.equals(((IntArrayTag) owner).getAsIntArray(), serverId)) {
            entity.putIntArray("Owner", SerializableUUID.uuidToIntArray(singleplayerId));
        }
        Tag trusted = entity.get("Trusted");
        if (trusted instanceof ListTag) {
            ListTag entries = (ListTag) trusted;
            for (int i = 0; i < entries.size(); i++) {
                Tag entry = entries.get(i);
                if (entry instanceof IntArrayTag && Arrays.equals(((IntArrayTag) entry).getAsIntArray(), serverId)) {
                    entries.set(i, new IntArrayTag(SerializableUUID.uuidToIntArray(singleplayerId)));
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
