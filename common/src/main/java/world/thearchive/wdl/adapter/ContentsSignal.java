// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import java.util.function.BooleanSupplier;
import net.minecraft.world.inventory.AbstractContainerMenu;
import org.jspecify.annotations.Nullable;

final class ContentsSignal {
    private static volatile @Nullable ContentsSignal active;

    private final Reads reads;
    private @Nullable AbstractContainerMenu filled;

    ContentsSignal(Reads reads) {
        this.reads = reads;
    }

    static void activate(ContentsSignal signal) {
        active = signal;
    }

    static void deactivate(ContentsSignal signal) {
        if (active == signal) {
            active = null;
        }
    }

    static @Nullable ContentsSignal active() {
        return active;
    }

    void onMarker(BooleanSupplier accepts, int containerId) {
        if (!accepts.getAsBoolean()) {
            return;
        }
        AbstractContainerMenu menu = reads.openMenu();
        if (menu != null && menu.containerId == containerId) {
            filled = menu;
        }
    }

    boolean isFilled(AbstractContainerMenu menu) {
        return menu == filled;
    }

    interface Reads {
        @Nullable
        AbstractContainerMenu openMenu();
    }
}
