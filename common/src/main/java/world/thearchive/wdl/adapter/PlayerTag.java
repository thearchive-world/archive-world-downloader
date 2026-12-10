// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagDouble;
import net.minecraft.nbt.NBTTagFloat;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.dimension.DimensionType;
import org.jspecify.annotations.Nullable;

final class PlayerTag {
    private PlayerTag() {}

    static void applyStripKnobs(NBTTagCompound raw, boolean saveInventory, boolean saveEnderChest) {
        if (!saveInventory) {
            raw.remove("Inventory");
            raw.remove("SelectedItemSlot");
            raw.remove("equipment");
        }
        if (!saveEnderChest) {
            raw.remove("EnderItems");
        }
    }

    static void stripDeathLocation(NBTTagCompound raw) {
        raw.remove("LastDeathLocation");
        raw.remove("current_explosion_impact_pos");
    }

    static void stripRespawnPoint(NBTTagCompound raw) {
        raw.remove("SpawnX");
        raw.remove("SpawnY");
        raw.remove("SpawnZ");
        raw.remove("SpawnForced");
        raw.remove("Spawns");
    }

    /**
     * Vanilla reads this back as the integer id ({@code Entity.read}), so it is written as the id, not the 1.16 string
     * form: a string here is read by {@code getInt} as 0 and lands the player in the overworld.
     */
    static void setDimension(NBTTagCompound raw, DimensionType dimension) {
        raw.putInt("Dimension", dimension.getId());
    }

    static @Nullable DimensionType dimensionOf(NBTTagCompound raw) {
        // 99 is vanilla's any-numeric tag sentinel: an absent or non-numeric tag (a 1.16 string id) names no dimension
        // rather than getInt collapsing it to the overworld.
        if (!raw.contains("Dimension", 99)) {
            return null;
        }
        return DimensionType.getById(raw.getInt("Dimension"));
    }

    /**
     * Writes the shapes vanilla reads back (a three-double list, and a two-float list of yaw then pitch); a mismatched
     * shape loads silently.
     */
    static void setPosition(NBTTagCompound raw, BlockPos pos, float yaw, float pitch) {
        NBTTagList position = new NBTTagList();
        position.add(new NBTTagDouble(pos.getX()));
        position.add(new NBTTagDouble(pos.getY()));
        position.add(new NBTTagDouble(pos.getZ()));
        raw.put("Pos", position);
        NBTTagList rotation = new NBTTagList();
        rotation.add(new NBTTagFloat(yaw));
        rotation.add(new NBTTagFloat(pitch));
        raw.put("Rotation", rotation);
    }

    static void setEnderItems(NBTTagCompound raw, NBTTagCompound enderHolder) {
        if (enderHolder.get("Items") instanceof NBTTagList) {
            NBTTagList items = (NBTTagList) enderHolder.get("Items");
            raw.put("EnderItems", items);
        }
    }

    static void setRootVehicle(NBTTagCompound raw, UUID attach, NBTTagCompound entityTag) {
        NBTTagCompound rootVehicle = new NBTTagCompound();
        rootVehicle.putUniqueId("Attach", attach);
        rootVehicle.put("Entity", entityTag);
        raw.put("RootVehicle", rootVehicle);
    }

    /**
     * Carry the prior session's ender chest forward into {@code freshRaw} on a resume that did not re-open it: the
     * ender chest reaches the client only through its open menu, so a resume that never opens it produces a fresh
     * player tag with empty {@code "EnderItems"} that would wipe the previously-downloaded one.
     */
    static boolean carryForwardEnderItems(NBTTagCompound priorPlayer, NBTTagCompound freshRaw) {
        if (freshRaw.get("EnderItems") instanceof NBTTagList && !((NBTTagList) freshRaw.get("EnderItems")).isEmpty()) {
            return false;
        }
        NBTTagList prior = priorPlayer.get("EnderItems") instanceof NBTTagList
                ? (NBTTagList) priorPlayer.get("EnderItems")
                : null;
        if (prior == null || prior.isEmpty()) {
            return false;
        }
        freshRaw.put("EnderItems", prior.copy());
        return true;
    }

    /**
     * Restore a prior download's captured mount contents into a resumed player's fresh {@code RootVehicle} on a resume
     * that finished SEATED in the same mount without reopening its container: that fresh serialize carries empty
     * menu-only contents, and the wholesale rewrite of the saved player would drop the prior download's loot. A resume
     * that finished un-seated carries nothing: a dismounted mount is a normal world entity, captured by the standalone
     * entity path, and writing it into the Player slot would wrongly re-seat the player and collide same-UUID with the
     * standalone copy.
     */
    static boolean restorePriorMountContents(NBTTagCompound priorPlayer, NBTTagCompound freshRaw) {
        NBTTagCompound prior = priorPlayer.get("RootVehicle") instanceof NBTTagCompound
                ? (NBTTagCompound) priorPlayer.get("RootVehicle")
                : null;
        NBTTagCompound fresh = freshRaw.get("RootVehicle") instanceof NBTTagCompound
                ? (NBTTagCompound) freshRaw.get("RootVehicle")
                : null;
        if (prior == null || fresh == null) {
            return false;
        }
        return restorePriorMountItems(prior, fresh);
    }

    /**
     * Each record is a tree, so both are indexed by node and every prior node's contents carry into the fresh node of
     * the same {@code UUID}: the entity the player rides need not be the root of either record, and the two roots
     * differ whenever something has pushed itself under the mount since. Matching per node is what keeps a genuine
     * mount switch, which shares no node with the prior record, from grafting one mount's contents onto another.
     */
    private static boolean restorePriorMountItems(NBTTagCompound prior, NBTTagCompound fresh) {
        NBTTagCompound freshEntity = fresh.get("Entity") instanceof NBTTagCompound
                ? (NBTTagCompound) fresh.get("Entity")
                : null;
        NBTTagCompound priorEntity = prior.get("Entity") instanceof NBTTagCompound
                ? (NBTTagCompound) prior.get("Entity")
                : null;
        if (freshEntity == null || priorEntity == null) {
            return false;
        }
        Map<UUID, NBTTagCompound> freshNodes = EntityTreeWalk.byUuid(freshEntity);
        boolean restored = false;
        for (Map.Entry<UUID, NBTTagCompound> priorNode : EntityTreeWalk.byUuid(priorEntity).entrySet()) {
            NBTTagCompound freshNode = freshNodes.get(priorNode.getKey());
            if (freshNode != null && NbtMerge.carryList(priorNode.getValue(), freshNode, "Items")) {
                restored = true;
            }
        }
        return restored;
    }
}
