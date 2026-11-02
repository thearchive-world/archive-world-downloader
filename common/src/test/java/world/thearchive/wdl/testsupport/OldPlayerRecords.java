// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.testsupport;

import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;

/**
 * Player records in the shapes older Minecraft versions wrote into {@code level.dat}, for tests of the upgrade that
 * reads them. These are frozen old-format data, written key by key, and so an exception to the rule that a fixture
 * comes from a producer: nothing this version saves carries an old data version, an item's {@code Count} and
 * {@code Damage}, or a mount link as {@code AttachMost} and {@code AttachLeast}.
 */
public final class OldPlayerRecords {
    public static final int DATA_VERSION_1_21_11 = 4671;
    public static final int DATA_VERSION_1_12_2 = 1343;

    private OldPlayerRecords() {}

    /**
     * A 1.21.11 record with no {@code UUID}: five stone in slot 0, three dirt in the ender chest's slot 0, riding a pig
     * whose {@code UUID}, and the vehicle's {@code Attach}, are {@code mount}.
     */
    public static CompoundTag modernPlayer(UUID mount) {
        CompoundTag entity = new CompoundTag();
        entity.putString("id", "minecraft:pig");
        entity.put("UUID", new IntArrayTag(UUIDUtil.uuidToIntArray(mount)));
        CompoundTag vehicle = new CompoundTag();
        vehicle.put("Attach", new IntArrayTag(UUIDUtil.uuidToIntArray(mount)));
        vehicle.put("Entity", entity);
        CompoundTag player = new CompoundTag();
        player.put("Inventory", listOf(modernStack("minecraft:stone", 5)));
        player.put("EnderItems", listOf(modernStack("minecraft:dirt", 3)));
        player.putInt("DataVersion", DATA_VERSION_1_21_11);
        player.put("RootVehicle", vehicle);
        return player;
    }

    /**
     * A 1.12.2 record with no {@code UUIDMost} or {@code UUIDLeast}: five stone in slot 0, three dirt in the ender
     * chest's slot 0, riding a donkey whose chest holds seven stone in slot 2, with the donkey's own UUID and the
     * vehicle's {@code Attach} both {@code mount} as long pairs.
     */
    public static CompoundTag legacyPlayer(UUID mount) {
        CompoundTag entity = new CompoundTag();
        entity.putString("id", "minecraft:donkey");
        entity.putBoolean("ChestedHorse", true);
        entity.put("Items", listOf(legacyStack(2, "minecraft:stone", 7)));
        entity.putLong("UUIDMost", mount.getMostSignificantBits());
        entity.putLong("UUIDLeast", mount.getLeastSignificantBits());
        CompoundTag vehicle = new CompoundTag();
        vehicle.putLong("AttachMost", mount.getMostSignificantBits());
        vehicle.putLong("AttachLeast", mount.getLeastSignificantBits());
        vehicle.put("Entity", entity);
        CompoundTag player = new CompoundTag();
        player.put("Inventory", listOf(legacyStack(0, "minecraft:stone", 5)));
        player.put("EnderItems", listOf(legacyStack(0, "minecraft:dirt", 3)));
        player.putInt("DataVersion", DATA_VERSION_1_12_2);
        player.put("RootVehicle", vehicle);
        return player;
    }

    private static CompoundTag modernStack(String id, int count) {
        CompoundTag stack = new CompoundTag();
        stack.putByte("Slot", (byte) 0);
        stack.putString("id", id);
        stack.putInt("count", count);
        return stack;
    }

    private static CompoundTag legacyStack(int slot, String id, int count) {
        CompoundTag stack = new CompoundTag();
        stack.putByte("Slot", (byte) slot);
        stack.putString("id", id);
        stack.putByte("Count", (byte) count);
        stack.putShort("Damage", (short) 0);
        return stack;
    }

    private static ListTag listOf(CompoundTag entry) {
        ListTag list = new ListTag();
        list.add(entry);
        return list;
    }
}
