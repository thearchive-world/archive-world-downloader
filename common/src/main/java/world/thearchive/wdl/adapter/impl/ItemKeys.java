// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import java.util.Objects;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.datasync.DataParameter;
import net.minecraft.network.datasync.DataSerializers;
import net.minecraft.network.datasync.EntityDataManager;
import org.jspecify.annotations.Nullable;

/** An item stack's identity as the game's item merge compares it: the item and its tag, never the count. */
public final class ItemKeys {
    private ItemKeys() {}

    /** The key of {@code stack}, from a copy of its tag taken now, so a later change to the stack does not reach it. */
    public static Object of(ItemStack stack) {
        return new Key(stack.getItem(), stack.hasTag() ? stack.getTag().copy() : null);
    }

    /**
     * A fresh stack of the key's item and tag at {@code count}, as the item's data value under {@code dataId}.
     */
    public static EntityDataManager.DataEntry<ItemStack> value(int dataId, Object key, int count) {
        Key parts = (Key) key;
        ItemStack stack = new ItemStack(parts.item, count);
        stack.setTag(parts.tag == null ? null : parts.tag.copy());
        return new EntityDataManager.DataEntry<>(new DataParameter<>(dataId, DataSerializers.ITEM_STACK),
                stack);
    }

    public static boolean emptied(EntityDataManager.DataEntry<?> value) {
        return value.getValue() instanceof ItemStack && ((ItemStack) value.getValue()).isEmpty();
    }

    private static final class Key {
        private final Item item;
        private final @Nullable NBTTagCompound tag;

        private Key(Item item, @Nullable NBTTagCompound tag) {
            this.item = item;
            this.tag = tag;
        }

        @Override
        public boolean equals(@Nullable Object other) {
            if (!(other instanceof Key)) {
                return false;
            }
            Key key = (Key) other;
            return item == key.item && Objects.equals(tag, key.tag);
        }

        @Override
        public int hashCode() {
            return 31 * item.hashCode() + Objects.hashCode(tag);
        }
    }
}
