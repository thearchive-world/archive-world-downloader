// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.testsupport;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;

public final class MenuFixtures {
    private MenuFixtures() {}

    public static AbstractContainerMenu menu(int containerId) {
        AbstractContainerMenu menu = new AbstractContainerMenu() {
            @Override
            public boolean stillValid(Player player) {
                return true;
            }
        };
        menu.containerId = containerId;
        return menu;
    }
}
