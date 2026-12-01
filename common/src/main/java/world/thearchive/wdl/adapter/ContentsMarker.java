// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import com.mojang.logging.LogUtils;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import org.slf4j.Logger;

final class ContentsMarker implements Runnable {
    private static final Logger LOGGER = LogUtils.getLogger();

    static final ContentsSignal.Reads CLIENT_READS = () -> {
        LocalPlayer player = Minecraft.getInstance().player;
        return player == null ? null : player.containerMenu;
    };

    private final ContentsSignal signal;
    private final BooleanSupplier accepts;
    private final int containerId;

    ContentsMarker(ContentsSignal signal, BooleanSupplier accepts, int containerId) {
        this.signal = signal;
        this.accepts = accepts;
        this.containerId = containerId;
    }

    @Override
    public void run() {
        try {
            signal.onMarker(accepts, containerId);
        } catch (Throwable e) {
            // Throwable, not Exception: run as a queued packet, an Exception here disconnects the player and an Error
            // can crash the client.
            LOGGER.warn("contents marker: reading the open menu failed (its open does not count as filled)", e);
        }
    }
}
