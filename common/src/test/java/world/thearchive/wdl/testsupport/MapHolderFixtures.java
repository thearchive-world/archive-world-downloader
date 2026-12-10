// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.testsupport;

import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.NonNullList;

import world.thearchive.wdl.adapter.ContainerSink;

public final class MapHolderFixtures {
    private MapHolderFixtures() {}

    /**
     * A filled-map stack carrying {@code id} in its raw {@code "map"} tag (below 1.20.5, no {@code map_id} component).
     */
    public static ItemStack filledMap(int id) {
        ItemStack map = new ItemStack(Items.FILLED_MAP);
        map.getOrCreateTag().putInt("map", id);
        return map;
    }

    /**
     * A shulker box whose {@code tag.BlockEntityTag.Items} nests {@code contents} (below 1.20.5, no container
     * component).
     */
    public static ItemStack shulkerHolding(ItemStack... contents) {
        ItemStack shulker = new ItemStack(Blocks.SHULKER_BOX);
        NBTTagCompound blockEntityTag = new NBTTagCompound();
        blockEntityTag.put("Items", ItemFixtures.items(contents));
        shulker.getOrCreateTag().put("BlockEntityTag", blockEntityTag);
        return shulker;
    }

    /** The captured {@code Items} holder tag for {@code stacks}, serialized through {@code sink}. */
    public static NBTTagCompound holderOf(ContainerSink sink, ItemStack... stacks) {
        NonNullList<ItemStack> items = NonNullList.withSize(stacks.length, ItemStack.EMPTY);
        for (int i = 0; i < stacks.length; i++) {
            items.set(i, stacks[i]);
        }
        return sink.captureItems(items);
    }

    /** A holder whose items are filled maps referencing {@code mapIds}, in order. */
    public static NBTTagCompound holderReferencing(ContainerSink sink, int... mapIds) {
        ItemStack[] maps = new ItemStack[mapIds.length];
        for (int i = 0; i < mapIds.length; i++) {
            maps[i] = filledMap(mapIds[i]);
        }
        return holderOf(sink, maps);
    }
}
