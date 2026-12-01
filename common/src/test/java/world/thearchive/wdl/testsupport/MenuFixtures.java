// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.testsupport;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

public final class MenuFixtures {
    private MenuFixtures() {}

    public static AbstractContainerMenu menu(int containerId) {
        return new AbstractContainerMenu(null, containerId) {
            @Override
            public ItemStack quickMoveStack(Player player, int slotIndex) {
                return ItemStack.EMPTY;
            }

            @Override
            public boolean stillValid(Player player) {
                return true;
            }
        };
    }
}
