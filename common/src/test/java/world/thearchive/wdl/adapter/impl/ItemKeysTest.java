// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.datasync.DataParameter;
import net.minecraft.network.datasync.DataSerializers;
import net.minecraft.network.datasync.EntityDataManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.testsupport.HeadlessLevel;
import world.thearchive.wdl.testsupport.ItemFixtures;
import world.thearchive.wdl.testsupport.TestRegistries;

class ItemKeysTest {
    private static final int ITEM_DATA = 41;

    @BeforeAll
    static void bootstrapVanillaStatics() {
        TestRegistries.bootstrap();
    }

    @Test
    void twoStacksTheGameWouldMergeHaveEqualKeys() throws ReflectiveOperationException {
        ItemStack three = new ItemStack(Items.DIAMOND, 3);
        ItemStack five = new ItemStack(Items.DIAMOND, 5);

        assertTrue(gameMerges(three, five), "the game's own merge takes them as one item");
        assertEquals(keyOf(three), keyOf(five), "the count is not part of the key");
    }

    @Test
    void anotherItemIsAnotherKey() {
        assertNotEquals(keyOf(new ItemStack(Items.DIAMOND, 3)), keyOf(new ItemStack(Items.EMERALD, 3)));
    }

    @Test
    void aKeyIsNotEqualToItsStack() {
        ItemStack diamond = new ItemStack(Items.DIAMOND);
        assertNotEquals(keyOf(diamond), diamond);
    }

    @Test
    void anotherDamageIsAnotherKey() throws ReflectiveOperationException {
        ItemStack red = ItemFixtures.damagedStack("minecraft:dye", 1);
        ItemStack green = ItemFixtures.damagedStack("minecraft:dye", 2);

        assertFalse(gameMerges(red, green), "the game's own merge keeps two dyes apart");
        assertNotEquals(keyOf(red), keyOf(green));
    }

    @Test
    void anEmptyTagIsAnotherKey() throws ReflectiveOperationException {
        ItemStack emptyTag = new ItemStack(Items.DIAMOND, 3);
        emptyTag.setTagCompound(new NBTTagCompound());
        ItemStack noTag = new ItemStack(Items.DIAMOND, 5);

        assertFalse(gameMerges(emptyTag, noTag), "the game's own merge keeps an empty tag apart from none");
        assertNotEquals(keyOf(emptyTag), keyOf(noTag));
    }

    @Test
    void anotherTagIsAnotherKey() {
        ItemStack named = ItemFixtures.namedStack("minecraft:diamond", "Spare diamond");

        assertNotEquals(keyOf(named), keyOf(new ItemStack(Items.DIAMOND)),
                "a custom name keeps the game from merging the two stacks");
    }

    @Test
    void equalKeysHaveEqualHashes() {
        ItemStack two = ItemFixtures.namedStack("minecraft:diamond", "Spare diamond");
        two.setCount(2);
        ItemStack seven = ItemFixtures.namedStack("minecraft:diamond", "Spare diamond");
        seven.setCount(7);

        assertEquals(keyOf(two), keyOf(seven));
        assertEquals(keyOf(two).hashCode(), keyOf(seven).hashCode());
    }

    @Test
    void theKeyDoesNotSeeLaterChangeToTheStack() {
        ItemStack stack = ItemFixtures.namedStack("minecraft:diamond", "Spare diamond");
        stack.setCount(5);
        ItemStack before = stack.copy();
        Object key = keyOf(stack);

        stack.getTagCompound().setString("Note", "written later");
        stack.shrink(5);

        assertTrue(stack.isEmpty(), "the client's own stack was emptied after the key was made");
        assertEquals(keyOf(before), key, "the key still holds the item and tag it was made from");
    }

    @Test
    void aValueCarriesTheKeysItemAtTheCount() {
        ItemStack named = ItemFixtures.namedStack("minecraft:diamond", "Spare diamond");
        named.setCount(3);
        named.setItemDamage(4);
        Object key = keyOf(named);

        EntityDataManager.DataEntry<ItemStack> value = ItemKeys.value(ITEM_DATA, key, 9);

        assertEquals(ITEM_DATA, value.getKey().getId());
        assertSame(DataSerializers.OPTIONAL_ITEM_STACK, value.getKey().getSerializer());
        assertEquals(9, value.getValue().getCount());
        assertTrue(ItemStack.areItemsEqual(named, value.getValue())
                && ItemStack.areItemStackTagsEqual(named, value.getValue()),
                "the item, its damage and its tag are kept");

        value.getValue().getTagCompound().setString("Note", "written later");

        assertEquals(keyOf(named), key, "a change to a value's tag does not reach the key");
        assertFalse(ItemKeys.value(ITEM_DATA, key, 9).getValue().getTagCompound().hasKey("Note"),
                "nor another value made from the key");
    }

    @Test
    void onlyAnEmptyStackIsEmptied() {
        assertTrue(ItemKeys.emptied(new EntityDataManager.DataEntry<>(
                new DataParameter<>(ITEM_DATA, DataSerializers.OPTIONAL_ITEM_STACK), ItemStack.EMPTY)));
        assertFalse(ItemKeys.emptied(new EntityDataManager.DataEntry<>(
                new DataParameter<>(ITEM_DATA, DataSerializers.OPTIONAL_ITEM_STACK), new ItemStack(Items.DIAMOND, 1))));
    }

    private static Object keyOf(ItemStack stack) {
        // A vanilla item's damage is the stack's own field.
        return ItemKeys.of(stack, stack.getItemDamage());
    }

    private static boolean gameMerges(ItemStack first, ItemStack second) throws ReflectiveOperationException {
        HeadlessLevel level = HeadlessLevel.get();
        EntityItem into = new EntityItem(level, 0.0, 64.0, 0.0, first.copy());
        EntityItem from = new EntityItem(level, 0.0, 64.0, 0.0, second.copy());
        Method merge = EntityItem.class.getDeclaredMethod("combineItems", EntityItem.class);
        merge.setAccessible(true);
        merge.invoke(into, from);
        return into.isDead || from.isDead;
    }
}
