// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.NonNullList;

public interface ContainerSink {
    /**
     * Serialize {@code items} into a holder {@link NBTTagCompound} carrying the vanilla {@code "Items"} list (slot byte
     * + stack).
     */
    NBTTagCompound captureItems(NonNullList<ItemStack> items);

    /**
     * Set {@code "Items"} on a copy of {@code blockEntityTag} from {@code capturedItemsHolder}, leaving every other
     * field intact (id, x/y/z, {@code CustomName}, ...). The input tag is not mutated.
     */
    NBTTagCompound merge(NBTTagCompound blockEntityTag, NBTTagCompound capturedItemsHolder);
}
