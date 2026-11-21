// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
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
        assertEquals(ItemKeys.of(three), ItemKeys.of(five), "the count is not part of the key");
    }

    @Test
    void anotherItemIsAnotherKey() {
        assertNotEquals(ItemKeys.of(new ItemStack(Items.DIAMOND, 3)), ItemKeys.of(new ItemStack(Items.EMERALD, 3)));
    }

    @Test
    void aKeyIsNotEqualToItsStack() {
        ItemStack diamond = new ItemStack(Items.DIAMOND);
        assertNotEquals(ItemKeys.of(diamond), diamond);
    }

    @Test
    void anEmptyTagIsNoTag() throws ReflectiveOperationException {
        ItemStack emptyTag = new ItemStack(Items.DIAMOND, 3);
        emptyTag.setTag(new CompoundTag());
        ItemStack noTag = new ItemStack(Items.DIAMOND, 5);

        assertTrue(gameMerges(emptyTag, noTag), "the game's own merge takes them as one item");
        assertEquals(ItemKeys.of(emptyTag), ItemKeys.of(noTag));
    }

    @Test
    void anotherTagIsAnotherKey() {
        ItemStack named = ItemFixtures.namedStack("minecraft:diamond", "Spare diamond");

        assertNotEquals(ItemKeys.of(named), ItemKeys.of(new ItemStack(Items.DIAMOND)),
                "a custom name keeps the game from merging the two stacks");
    }

    @Test
    void equalKeysHaveEqualHashes() {
        ItemStack two = ItemFixtures.namedStack("minecraft:diamond", "Spare diamond");
        two.setCount(2);
        ItemStack seven = ItemFixtures.namedStack("minecraft:diamond", "Spare diamond");
        seven.setCount(7);

        assertEquals(ItemKeys.of(two), ItemKeys.of(seven));
        assertEquals(ItemKeys.of(two).hashCode(), ItemKeys.of(seven).hashCode());
    }

    @Test
    void theKeyDoesNotSeeLaterChangeToTheStack() {
        ItemStack stack = ItemFixtures.namedStack("minecraft:diamond", "Spare diamond");
        stack.setCount(5);
        ItemStack before = stack.copy();
        Object key = ItemKeys.of(stack);

        stack.getTag().putString("Note", "written later");
        stack.shrink(5);

        assertTrue(stack.isEmpty(), "the client's own stack was emptied after the key was made");
        assertEquals(ItemKeys.of(before), key, "the key still holds the item and tag it was made from");
    }

    @Test
    void aValueCarriesTheKeysItemAtTheCount() {
        ItemStack named = ItemFixtures.namedStack("minecraft:diamond", "Spare diamond");
        named.setCount(3);
        Object key = ItemKeys.of(named);

        SynchedEntityData.DataItem<ItemStack> value = ItemKeys.value(ITEM_DATA, key, 9);

        assertEquals(ITEM_DATA, value.getAccessor().getId());
        assertSame(EntityDataSerializers.ITEM_STACK, value.getAccessor().getSerializer());
        assertEquals(9, value.getValue().getCount());
        assertTrue(ItemStack.isSame(named, value.getValue()) && ItemStack.tagMatches(named, value.getValue()),
                "the item and its tag are kept");

        value.getValue().getTag().putString("Note", "written later");

        assertEquals(ItemKeys.of(named), key, "a change to a value's tag does not reach the key");
        assertFalse(ItemKeys.value(ITEM_DATA, key, 9).getValue().getTag().contains("Note"),
                "nor another value made from the key");
    }

    @Test
    void onlyAnEmptyStackIsEmptied() {
        assertTrue(ItemKeys.emptied(new SynchedEntityData.DataItem<>(
                new EntityDataAccessor<>(ITEM_DATA, EntityDataSerializers.ITEM_STACK), ItemStack.EMPTY)));
        assertFalse(ItemKeys.emptied(new SynchedEntityData.DataItem<>(
                new EntityDataAccessor<>(ITEM_DATA, EntityDataSerializers.ITEM_STACK),
                new ItemStack(Items.DIAMOND, 1))));
    }

    private static boolean gameMerges(ItemStack first, ItemStack second) throws ReflectiveOperationException {
        HeadlessLevel level = HeadlessLevel.get();
        ItemEntity into = new ItemEntity(level, 0.0, 64.0, 0.0, first.copy());
        ItemEntity from = new ItemEntity(level, 0.0, 64.0, 0.0, second.copy());
        Method merge = ItemEntity.class.getDeclaredMethod("method_3057", ItemEntity.class);
        merge.setAccessible(true);
        merge.invoke(into, from);
        return into.removed || from.removed;
    }
}
