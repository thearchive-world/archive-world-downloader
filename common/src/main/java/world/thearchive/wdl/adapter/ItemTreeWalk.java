// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import java.util.function.Consumer;
import net.minecraft.nbt.INBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

final class ItemTreeWalk {
    private static final String TAG = "tag";
    private static final String BLOCK_ENTITY_TAG = "BlockEntityTag";
    private static final String ITEMS = "Items";

    private ItemTreeWalk() {}

    static void walkList(NBTTagList items, Consumer<NBTTagCompound> onLeaf) {
        for (INBTBase element : items) {
            if (element instanceof NBTTagCompound) {
                NBTTagCompound item = (NBTTagCompound) element;
                walkItem(item, onLeaf);
            }
        }
    }

    static void walkItem(NBTTagCompound item, Consumer<NBTTagCompound> onLeaf) {
        if (!(item.get(TAG) instanceof NBTTagCompound)) {
            return;
        }
        NBTTagCompound tag = (NBTTagCompound) item.get(TAG);
        onLeaf.accept(tag);
        NBTTagCompound blockEntityTag = tag.get(BLOCK_ENTITY_TAG) instanceof NBTTagCompound
                ? (NBTTagCompound) tag.get(BLOCK_ENTITY_TAG)
                : null;
        if (blockEntityTag != null && blockEntityTag.get(ITEMS) instanceof NBTTagList) {
            NBTTagList shulkerItems = (NBTTagList) blockEntityTag.get(ITEMS);
            walkList(shulkerItems, onLeaf);
        }
        if (tag.get(ITEMS) instanceof NBTTagList) {
            NBTTagList ownItems = (NBTTagList) tag.get(ITEMS);
            walkList(ownItems, onLeaf);
        }
    }
}
