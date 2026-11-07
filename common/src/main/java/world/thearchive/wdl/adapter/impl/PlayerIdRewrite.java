// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import java.util.UUID;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import world.thearchive.wdl.adapter.NbtElements;
import world.thearchive.wdl.adapter.PlayerIds;

/** Moves a saved entity's owner from the server id to the singleplayer id. */
final class PlayerIdRewrite {
    private PlayerIdRewrite() {}

    static void apply(NBTTagCompound entityTag, PlayerIds ids) {
        if (!ids.differ()) {
            return;
        }
        rewrite(entityTag, ids.serverId(), ids.singleplayerId());
    }

    private static void rewrite(NBTTagCompound entity, UUID serverId, UUID singleplayerId) {
        if (serverId.toString().equals(entity.getString("OwnerUUID"))) {
            entity.setString("OwnerUUID", singleplayerId.toString());
        }
        NBTBase passengers = entity.getTag("Passengers");
        if (passengers instanceof NBTTagList) {
            for (NBTBase passenger : NbtElements.of((NBTTagList) passengers)) {
                if (passenger instanceof NBTTagCompound) {
                    rewrite((NBTTagCompound) passenger, serverId, singleplayerId);
                }
            }
        }
    }
}
