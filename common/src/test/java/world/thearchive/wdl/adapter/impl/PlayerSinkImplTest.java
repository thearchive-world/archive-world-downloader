// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.HashSet;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.PlayerSink;
import world.thearchive.wdl.testsupport.TestRegistries;

class PlayerSinkImplTest {
    private final PlayerSink sink = new PlayerSinkImpl();

    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.bootstrap();
    }

    private static InventoryPlayer inventory() {
        return new InventoryPlayer(null);
    }

    @Test
    void captureInventoryWritesTheThreeStackListsAtVanillaSlotsAndTheSelectedSlot() {
        InventoryPlayer live = inventory();
        live.mainInventory.set(3, new ItemStack(Items.ENDER_PEARL, 9));
        live.armorInventory.set(1, new ItemStack(Items.IRON_CHESTPLATE));
        live.offHandInventory.set(0, new ItemStack(Items.SHIELD));
        live.currentItem = 4;

        NBTTagCompound captured = sink.captureInventory(live, 1234);

        InventoryPlayer back = inventory();
        back.read(captured.getList("Inventory", 10));
        assertEquals(Items.ENDER_PEARL, back.mainInventory.get(3).getItem(),
                "the main-slot stack lands at its own slot");
        assertEquals(9, back.mainInventory.get(3).getCount());
        assertEquals(Items.IRON_CHESTPLATE, back.armorInventory.get(1).getItem(),
                "armor lands at its vanilla 100-offset slot");
        assertEquals(Items.SHIELD, back.offHandInventory.get(0).getItem(), "the offhand at its 150-offset slot");
        assertEquals(4, captured.getInt("SelectedItemSlot"), "the hotbar selection rides with the inventory");
    }

    @Test
    void captureInventoryWritesNothingButTheInventoryKeys() {
        InventoryPlayer live = inventory();
        live.mainInventory.set(0, new ItemStack(Items.ENDER_PEARL));

        NBTTagCompound captured = sink.captureInventory(live, 1234);

        assertEquals(new HashSet<>(Arrays.asList("Inventory", "SelectedItemSlot", "DataVersion")),
                captured.keySet(),
                "a salvage source carries its version and what it read;"
                        + " every other player key is the serialize's to write");
    }

    @Test
    void captureInventoryDetachesTheCapturedStacksFromTheLiveOnes() {
        InventoryPlayer live = inventory();
        ItemStack stack = new ItemStack(Items.ENDER_PEARL);
        stack.getOrCreateTag().putInt("wdl_test_marker", 1);
        live.mainInventory.set(0, stack);

        NBTTagCompound captured = sink.captureInventory(live, 1234);
        stack.getOrCreateTag().putInt("wdl_test_marker", 2);

        NBTTagCompound capturedItem = captured.getList("Inventory", 10).getCompound(0);
        assertTrue(capturedItem.contains("tag", 10), "precondition: the stack's tag was written");
        assertEquals(1, capturedItem.getCompound("tag").getInt("wdl_test_marker"),
                "a later edit of the live stack must not reach the captured record");
        assertFalse(capturedItem.getCompound("tag") == stack.getTag(),
                "the captured tag is a copy, not the live stack's own compound");
    }

    @Test
    void captureInventoryStampsTheDataVersion() {
        assertEquals(1234, sink.captureInventory(inventory(), 1234).getInt("DataVersion"),
                "the upgrade reads a record with no version of its own as older than every fix");
    }
}
