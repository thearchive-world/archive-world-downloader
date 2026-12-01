// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import io.netty.channel.ChannelHandlerContext;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import org.jspecify.annotations.Nullable;

final class ClientQueue {
    private ClientQueue() {}

    static @Nullable BooleanSupplier accepting(ChannelHandlerContext context) {
        Connection connection = playConnection(context);
        return connection == null ? null : connection::isConnected;
    }

    /**
     * Returns false, doing nothing, when the connection has no play listener; else runs {@code task} at once on the
     * client thread, and elsewhere queues it on the client's task queue behind every packet queued so far.
     */
    static boolean schedule(ChannelHandlerContext context, Runnable task) {
        if (playConnection(context) == null) {
            return false;
        }
        // Sanctioned off-thread read: the client singleton, set before any connection.
        Minecraft minecraft = Minecraft.getInstance();
        // Sanctioned off-thread call: the game queues each packet bound for the client thread the same way, from this
        // thread.
        minecraft.method_6635(task);
        return true;
    }

    private static @Nullable Connection playConnection(ChannelHandlerContext context) {
        // Sanctioned off-thread read: the connection's listener, which the game sets and reads on this thread.
        Object handler = context.pipeline().get("packet_handler");
        if (handler instanceof Connection
                && ((Connection) handler).getPacketListener() instanceof ClientGamePacketListener) {
            return (Connection) handler;
        }
        return null;
    }
}
