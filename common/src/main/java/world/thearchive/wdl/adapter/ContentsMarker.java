// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

final class ContentsMarker implements Runnable {
    private static final Logger LOGGER = LogManager.getLogger(ContentsMarker.class);

    static final ContentsSignal.Reads CLIENT_READS = () -> {
        EntityPlayerSP player = Minecraft.getMinecraft().player;
        return player == null ? null : player.openContainer;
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
            // A marker must never fail the client's packet handling.
            LOGGER.warn("contents marker: reading the open menu failed (its open does not count as filled)", e);
        }
    }
}
