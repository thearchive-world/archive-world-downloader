// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import world.thearchive.wdl.adapter.PlayerSink;

/**
 * Below 1.15 vanilla {@code ItemStack.write} puts the live stack's own {@code tag} compound into its output, so both
 * returned tags are detached before they are handed on: the caller owns them, and the client keeps nothing the map-id
 * remap, the coordinate scrub or the save writer could reach.
 */
public final class PlayerSinkImpl implements PlayerSink {
    @Override
    public NBTTagCompound capturePlayer(EntityPlayer player) {
        NBTTagCompound tag = new NBTTagCompound();
        player.writeWithoutTypeId(tag);
        return tag.copy();
    }

    @Override
    public NBTTagCompound captureInventory(InventoryPlayer inventory, int dataVersion) {
        NBTTagCompound tag = new NBTTagCompound();
        tag.put("Inventory", inventory.write(new NBTTagList()).copy());
        tag.putInt("SelectedItemSlot", inventory.currentItem);
        tag.putInt("DataVersion", dataVersion);
        return tag;
    }
}
