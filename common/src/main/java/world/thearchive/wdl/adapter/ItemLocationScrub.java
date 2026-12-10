// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import net.minecraft.nbt.INBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

final class ItemLocationScrub {
    private static final String LODESTONE_POS = "LodestonePos";
    private static final String LODESTONE_DIMENSION = "LodestoneDimension";
    private static final String BLOCK_ENTITY_TAG = "BlockEntityTag";
    private static final String BEES = "Bees";
    private static final String ENTITY_DATA = "EntityData";
    private static final String FLOWER_POS = "FlowerPos";
    private static final String EQUIPMENT = "equipment";
    private static final String PASSENGERS = "Passengers";

    private ItemLocationScrub() {}

    public static void scrub(NBTTagCompound holder, String listKey) {
        if (holder.get(listKey) instanceof NBTTagList) {
            NBTTagList list = (NBTTagList) holder.get(listKey);
            ItemTreeWalk.walkList(list, ItemLocationScrub::scrubItemTag);
        }
    }

    public static void scrubBlockEntity(NBTTagCompound blockEntity) {
        for (String key : blockEntity.keySet()) {
            INBTBase value = blockEntity.get(key);
            if (value instanceof NBTTagList) {
                NBTTagList list = (NBTTagList) value;
                ItemTreeWalk.walkList(list, ItemLocationScrub::scrubItemTag);
            } else if (value instanceof NBTTagCompound) {
                NBTTagCompound compound = (NBTTagCompound) value;
                ItemTreeWalk.walkItem(compound, ItemLocationScrub::scrubItemTag);
            }
        }
    }

    public static void scrubEntity(NBTTagCompound entity) {
        for (String key : entity.keySet()) {
            INBTBase value = entity.get(key);
            if (value instanceof NBTTagList) {
                NBTTagList list = (NBTTagList) value;
                ItemTreeWalk.walkList(list, ItemLocationScrub::scrubItemTag);
            } else if (value instanceof NBTTagCompound) {
                NBTTagCompound compound = (NBTTagCompound) value;
                ItemTreeWalk.walkItem(compound, ItemLocationScrub::scrubItemTag);
            }
        }
        if (entity.get(EQUIPMENT) instanceof NBTTagCompound) {
            NBTTagCompound equipment = (NBTTagCompound) entity.get(EQUIPMENT);
            for (String slot : equipment.keySet()) {
                if (equipment.get(slot) instanceof NBTTagCompound) {
                    NBTTagCompound item = (NBTTagCompound) equipment.get(slot);
                    ItemTreeWalk.walkItem(item, ItemLocationScrub::scrubItemTag);
                }
            }
        }
        if (entity.get(PASSENGERS) instanceof NBTTagList) {
            NBTTagList passengers = (NBTTagList) entity.get(PASSENGERS);
            for (INBTBase element : passengers) {
                if (element instanceof NBTTagCompound) {
                    NBTTagCompound passenger = (NBTTagCompound) element;
                    scrubEntity(passenger);
                }
            }
        }
    }

    public static void scrubItem(NBTTagCompound item) {
        ItemTreeWalk.walkItem(item, ItemLocationScrub::scrubItemTag);
    }

    private static void scrubItemTag(NBTTagCompound tag) {
        tag.remove(LODESTONE_POS);
        tag.remove(LODESTONE_DIMENSION);
        if (tag.get(BLOCK_ENTITY_TAG) instanceof NBTTagCompound) {
            NBTTagCompound blockEntityTag = (NBTTagCompound) tag.get(BLOCK_ENTITY_TAG);
            blockEntityTag.remove(FLOWER_POS);
            if (blockEntityTag.get(BEES) instanceof NBTTagList) {
                NBTTagList bees = (NBTTagList) blockEntityTag.get(BEES);
                for (INBTBase element : bees) {
                    NBTTagCompound occupant = element instanceof NBTTagCompound ? (NBTTagCompound) element : null;
                    if (occupant != null && occupant.get(ENTITY_DATA) instanceof NBTTagCompound) {
                        NBTTagCompound entityData = (NBTTagCompound) occupant.get(ENTITY_DATA);
                        entityData.remove(FLOWER_POS);
                    }
                }
            }
        }
    }
}
