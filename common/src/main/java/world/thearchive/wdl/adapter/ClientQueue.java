// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import io.netty.channel.ChannelHandlerContext;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketProcessor;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.resources.ResourceLocation;
import org.jspecify.annotations.Nullable;

final class ClientQueue {
    private static final PacketType<QueuedTaskPacket> TYPE = new PacketType<>(PacketFlow.CLIENTBOUND,
            ResourceLocation.fromNamespaceAndPath("wdl", "queued_task"));

    private ClientQueue() {}

    static @Nullable BooleanSupplier accepting(ChannelHandlerContext context) {
        ClientGamePacketListener listener = listener(context);
        return listener == null ? null : listener::isAcceptingMessages;
    }

    /**
     * Runs {@code task} at once on the client thread; elsewhere queues it on the client's packet queue behind every
     * packet queued so far, or returns false, with nothing run or queued, when the connection has no play listener.
     */
    static boolean schedule(ChannelHandlerContext context, Runnable task) {
        // Sanctioned off-thread read: the client singleton and its final packet queue, both set before any connection.
        PacketProcessor processor = Minecraft.getInstance().packetProcessor();
        // Sanctioned off-thread read: compares this thread with the queue's own client thread, a final field.
        if (processor.isSameThread()) {
            task.run();
            return true;
        }
        ClientGamePacketListener listener = listener(context);
        if (listener == null) {
            return false;
        }
        // Sanctioned off-thread call: the game queues each packet bound for the client thread the same way, from this
        // thread.
        processor.scheduleIfPossible(listener, new QueuedTaskPacket(task));
        return true;
    }

    private static @Nullable ClientGamePacketListener listener(ChannelHandlerContext context) {
        // Sanctioned off-thread read: the connection's volatile listener, which the game reads on this thread too.
        return context.pipeline().get("packet_handler") instanceof Connection connection
                && connection.getPacketListener() instanceof ClientGamePacketListener listener ? listener : null;
    }

    private record QueuedTaskPacket(Runnable task) implements Packet<ClientGamePacketListener> {
        @Override
        public PacketType<QueuedTaskPacket> type() {
            return TYPE;
        }

        @Override
        public void handle(ClientGamePacketListener listener) {
            task.run();
        }
    }
}
