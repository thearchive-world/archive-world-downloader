// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.testsupport;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.Container;

public final class MenuFixtures {
    private MenuFixtures() {}

    public static Container menu(int containerId) {
        Container menu = new Container() {
            @Override
            public boolean canInteractWith(EntityPlayer player) {
                return true;
            }
        };
        menu.windowId = containerId;
        return menu;
    }
}
