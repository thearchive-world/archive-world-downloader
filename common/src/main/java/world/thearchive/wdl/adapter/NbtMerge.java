// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.nbt.INBTBase;
import net.minecraft.nbt.NBTPrimitive;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagInt;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.math.BlockPos;
import org.jspecify.annotations.Nullable;

final class NbtMerge {
    private NbtMerge() {}

    static boolean isNonEmptyList(NBTTagCompound tag, String key) {
        return tag.get(key) instanceof NBTTagList && !((NBTTagList) tag.get(key)).isEmpty();
    }

    static boolean carryList(NBTTagCompound disk, NBTTagCompound fresh, String key) {
        NBTTagList diskList = disk.get(key) instanceof NBTTagList ? (NBTTagList) disk.get(key) : null;
        if (isNonEmptyList(fresh, key) || diskList == null || diskList.isEmpty()) {
            return false;
        }
        fresh.put(key, diskList.copy());
        return true;
    }

    /**
     * Not the rule for a container captured from an opened menu, whose fresh list is the whole container and therefore
     * ground truth: a union there would resurrect items the player watched leave.
     */
    static boolean carryListBySlot(NBTTagCompound disk, NBTTagCompound fresh, String key, int occupiedSlots) {
        NBTTagList diskList = disk.get(key) instanceof NBTTagList ? (NBTTagList) disk.get(key) : null;
        if (diskList == null || diskList.isEmpty()) {
            return false;
        }
        NBTTagList freshList = fresh.get(key) instanceof NBTTagList ? (NBTTagList) fresh.get(key) : new NBTTagList();
        Set<Integer> slots = new HashSet<>();
        for (INBTBase element : freshList) {
            if (element instanceof NBTTagCompound) {
                NBTTagCompound entry = (NBTTagCompound) element;
                slots.add(slotOf(entry));
            }
        }
        boolean carried = false;
        for (INBTBase element : diskList) {
            if (!(element instanceof NBTTagCompound)) {
                continue;
            }
            NBTTagCompound entry = (NBTTagCompound) element;
            int slot = slotOf(entry);
            if ((occupiedSlots & (1 << slot)) == 0 || !slots.add(slot)) {
                continue;
            }
            freshList.add(entry.copy());
            carried = true;
        }
        if (carried) {
            fresh.put(key, freshList);
        }
        return carried;
    }

    private static int slotOf(NBTTagCompound entry) {
        return entry.get("Slot") instanceof NBTPrimitive ? ((NBTPrimitive) entry.get("Slot")).getByte() & 0xFF : 0;
    }

    static boolean carryCompound(NBTTagCompound disk, NBTTagCompound fresh, String key, @Nullable String sidecarKey) {
        NBTTagCompound diskCompound = disk.get(key) instanceof NBTTagCompound ? (NBTTagCompound) disk.get(key) : null;
        if (fresh.get(key) instanceof NBTTagCompound || diskCompound == null) {
            return false;
        }
        fresh.put(key, diskCompound.copy());
        if (sidecarKey != null) {
            INBTBase sidecar = disk.get(sidecarKey);
            if (sidecar != null) {
                fresh.put(sidecarKey, sidecar.copy());
            }
        }
        return true;
    }

    /**
     * Testing against a default rather than against absence is load-bearing, not defensive. Vanilla writes the brewing
     * stand's keys unconditionally, and this mod's chunk capture serializes the client's own block entity, so a freshly
     * captured brewing stand always carries the key at the client's zero value rather than omitting it. An absence test
     * would therefore never fire and the carry-forward would be inert.
     */
    static boolean carryValue(NBTTagCompound disk, NBTTagCompound fresh, String key, @Nullable INBTBase clientDefault) {
        INBTBase value = disk.get(key);
        if (value == null || value.equals(clientDefault)) {
            return false;
        }
        INBTBase current = fresh.get(key);
        if (current != null && !current.equals(clientDefault)) {
            return false;
        }
        fresh.put(key, value.copy());
        return true;
    }

    static boolean isBlockEntityAt(NBTTagCompound blockEntity, BlockPos pos) {
        return new NBTTagInt(pos.getX()).equals(blockEntity.get("x"))
                && new NBTTagInt(pos.getY()).equals(blockEntity.get("y"))
                && new NBTTagInt(pos.getZ()).equals(blockEntity.get("z"));
    }
}
