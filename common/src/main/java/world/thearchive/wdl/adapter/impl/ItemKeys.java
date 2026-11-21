// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import java.util.Objects;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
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
    public static SynchedEntityData.DataItem<ItemStack> value(int dataId, Object key, int count) {
        Key parts = (Key) key;
        ItemStack stack = new ItemStack(parts.item, count);
        stack.setTag(parts.tag == null ? null : parts.tag.copy());
        return new SynchedEntityData.DataItem<>(new EntityDataAccessor<>(dataId, EntityDataSerializers.ITEM_STACK),
                stack);
    }

    public static boolean emptied(SynchedEntityData.DataItem<?> value) {
        return value.getValue() instanceof ItemStack && ((ItemStack) value.getValue()).isEmpty();
    }

    private static final class Key {
        private final Item item;
        private final @Nullable CompoundTag tag;

        private Key(Item item, @Nullable CompoundTag tag) {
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
