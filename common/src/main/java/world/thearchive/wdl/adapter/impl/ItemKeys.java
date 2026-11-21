// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

/** An item stack's identity as the game's item merge compares it: the item and its components, never the count. */
public final class ItemKeys {
    private ItemKeys() {}

    /** The key of {@code stack}, from a copy taken now, so a later change to the stack does not reach it. */
    public static Object of(ItemStack stack) {
        return new Key(stack.copy());
    }

    /**
     * A fresh stack of the key's item and components at {@code count}, as the item's data value under {@code dataId}.
     */
    public static SynchedEntityData.DataValue<ItemStack> value(int dataId, Object key, int count) {
        return new SynchedEntityData.DataValue<>(dataId, EntityDataSerializers.ITEM_STACK,
                ((Key) key).stack.copyWithCount(count));
    }

    public static boolean emptied(SynchedEntityData.DataValue<?> value) {
        return value.value() instanceof ItemStack stack && stack.isEmpty();
    }

    private static final class Key {
        private final ItemStack stack;

        private Key(ItemStack stack) {
            this.stack = stack;
        }

        @Override
        public boolean equals(@Nullable Object other) {
            return other instanceof Key key && ItemStack.isSameItemSameComponents(stack, key.stack);
        }

        @Override
        public int hashCode() {
            return ItemStack.hashItemAndComponents(stack);
        }
    }
}
