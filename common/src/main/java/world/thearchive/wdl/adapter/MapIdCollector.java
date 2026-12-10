// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import java.util.Set;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

final class MapIdCollector {
    private MapIdCollector() {}

    public static void collectFromItemList(NBTTagCompound holder, String listKey, Set<Integer> out) {
        if (holder.get(listKey) instanceof NBTTagList) {
            NBTTagList list = (NBTTagList) holder.get(listKey);
            ItemTreeWalk.walkList(list, tag -> collectMapId(tag, out));
        }
    }

    private static void collectMapId(NBTTagCompound tag, Set<Integer> out) {
        if (tag.contains("map", 99)) {
            out.add(tag.getInt("map"));
        }
    }
}
