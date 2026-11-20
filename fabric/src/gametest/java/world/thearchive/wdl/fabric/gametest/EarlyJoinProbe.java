// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;

/**
 * Fires Fabric's join event from inside {@code ClientPacketListener.handleLogin}, before the player has its entity id.
 * Its two fields are plain statics, written and read on the client thread only: by the case's client tasks and by the
 * login handler. The event's invoker is called directly and nothing here catches, so a callback that throws throws out
 * of the login handler.
 */
public final class EarlyJoinProbe {
    private static boolean armed;
    private static int calls;

    private EarlyJoinProbe() {}

    public static void arm() {
        armed = true;
        calls = 0;
    }

    public static void disarm() {
        armed = false;
    }

    public static int calls() {
        return calls;
    }

    public static void beforePlayerId(ClientPacketListener listener) {
        if (!armed) {
            return;
        }
        calls++;
        ClientPlayConnectionEvents.JOIN.invoker()
                .onPlayReady(listener, ClientPlayNetworking.getSender(), Minecraft.getInstance());
    }
}
