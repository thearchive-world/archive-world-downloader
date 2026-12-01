// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import io.netty.channel.ChannelHandlerContext;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.INetHandlerPlayClient;
import org.jspecify.annotations.Nullable;

final class ClientQueue {
    private ClientQueue() {}

    static @Nullable BooleanSupplier accepting(ChannelHandlerContext context) {
        NetworkManager connection = playConnection(context);
        return connection == null ? null : connection::isChannelOpen;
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
        Minecraft minecraft = Minecraft.getMinecraft();
        // Sanctioned off-thread call: the game queues each packet bound for the client thread the same way, from this
        // thread.
        minecraft.addScheduledTask(task);
        return true;
    }

    private static @Nullable NetworkManager playConnection(ChannelHandlerContext context) {
        // Sanctioned off-thread read: the connection's listener, which the game sets and reads on this thread.
        Object handler = context.pipeline().get("packet_handler");
        if (handler instanceof NetworkManager
                && ((NetworkManager) handler).getNetHandler() instanceof INetHandlerPlayClient) {
            return (NetworkManager) handler;
        }
        return null;
    }
}
