// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.forge;

import net.minecraft.entity.Entity;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.ContainerHorseInventory;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.adapter.MountMenuReader;

final class ForgeMountMenuReader extends MountMenuReader {
    @Override
    protected @Nullable Entity mount(Container menu) {
        return menu instanceof ContainerHorseInventory ? ((ContainerHorseInventory) menu).horse : null;
    }
}
