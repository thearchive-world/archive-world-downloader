// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import com.google.common.base.Optional;
import java.util.Objects;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.datasync.DataParameter;
import net.minecraft.network.datasync.DataSerializers;
import net.minecraft.network.datasync.EntityDataManager;
import org.jspecify.annotations.Nullable;

/** An item stack's identity for the item merge: the item, its damage and its tag, never the count. */
public final class ItemKeys {
    private ItemKeys() {}

    /**
     * The key of {@code stack} at {@code rawDamage}, from a copy of its tag taken now, so a later change to the stack
     * does not reach it.
     */
    public static Object of(ItemStack stack, int rawDamage) {
        return new Key(stack.getItem(), rawDamage, stack.hasTagCompound() ? stack.getTagCompound().copy() : null);
    }

    /**
     * A fresh stack of the key's parts at {@code count}, as the item's data value under {@code dataId}.
     */
    public static EntityDataManager.DataEntry<Optional<ItemStack>> value(int dataId, Object key, int count) {
        Key parts = (Key) key;
        ItemStack stack = new ItemStack(parts.item, count, parts.damage);
        stack.setTagCompound(parts.tag == null ? null : parts.tag.copy());
        return new EntityDataManager.DataEntry<>(new DataParameter<>(dataId, DataSerializers.OPTIONAL_ITEM_STACK),
                Optional.of(stack));
    }

    public static boolean emptied(EntityDataManager.DataEntry<?> value) {
        if (!(value.getValue() instanceof Optional)) {
            return false;
        }
        Object stack = ((Optional<?>) value.getValue()).orNull();
        if (!(stack instanceof ItemStack)) {
            return stack == null;
        }
        return ((ItemStack) stack).getItem() == null || ((ItemStack) stack).stackSize <= 0;
    }

    private static final class Key {
        private final Item item;
        private final int damage;
        private final @Nullable NBTTagCompound tag;

        private Key(Item item, int damage, @Nullable NBTTagCompound tag) {
            this.item = item;
            this.damage = damage;
            this.tag = tag;
        }

        @Override
        public boolean equals(@Nullable Object other) {
            if (!(other instanceof Key)) {
                return false;
            }
            Key key = (Key) other;
            return item == key.item && damage == key.damage && Objects.equals(tag, key.tag);
        }

        @Override
        public int hashCode() {
            return 31 * (31 * item.hashCode() + damage) + Objects.hashCode(tag);
        }
    }
}
