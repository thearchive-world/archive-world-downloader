// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.nbt.NBTTagCompound;

public interface PlayerSink {
    /**
     * Serialize {@code player} into a player-record tag (no {@code id}).
     */
    NBTTagCompound capturePlayer(EntityPlayer player);

    /**
     * Serialize {@code inventory} alone into an otherwise empty {@code "Player"}-shaped compound, in the
     * {@code Inventory} list and {@code SelectedItemSlot} form {@code EntityPlayer.writeAdditional} writes them,
     * stamped with {@code dataVersion}.
     */
    NBTTagCompound captureInventory(InventoryPlayer inventory, int dataVersion);
}
