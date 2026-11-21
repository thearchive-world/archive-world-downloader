// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import com.mojang.logging.LogUtils;
import io.netty.channel.ChannelHandlerContext;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketProcessor;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.resources.ResourceLocation;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import world.thearchive.wdl.core.EntityStreamEvent;
import world.thearchive.wdl.core.HopperLookup;
import world.thearchive.wdl.core.HopperRule;
import world.thearchive.wdl.core.ItemFacts;

final class HopperMarker {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final PacketType<MarkerPacket> TYPE = new PacketType<>(PacketFlow.CLIENTBOUND,
            ResourceLocation.fromNamespaceAndPath("wdl", "hopper_marker"));

    private HopperMarker() {}

    static @Nullable BooleanSupplier accepting(ChannelHandlerContext context) {
        ClientGamePacketListener listener = listener(context);
        return listener == null ? null : listener::isAcceptingMessages;
    }

    static void queue(ChannelHandlerContext context, List<EntityStreamEvent> events, HopperRule rule,
            HopperLookup lookup) {
        queue(events, rule, lookup, task -> {
            if (!schedule(context, task)) {
                for (EntityStreamEvent event : events) {
                    event.answerHopper(false);
                }
            }
        });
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
        processor.scheduleIfPossible(listener, new MarkerPacket(task));
        return true;
    }

    static void queue(List<EntityStreamEvent> events, HopperRule rule, HopperLookup lookup,
            Consumer<Runnable> schedule) {
        schedule.accept(() -> answer(events, rule, lookup));
    }

    private static void answer(List<EntityStreamEvent> events, HopperRule rule, HopperLookup lookup) {
        try {
            for (EntityStreamEvent event : events) {
                ItemFacts facts = event.facts();
                if (facts != null && event.markerPending()) {
                    event.answerHopper(facts.dimension().equals(lookup.dimension())
                            && rule.atHopper(facts.x(), facts.y(), facts.z(), lookup));
                }
            }
        } catch (Throwable e) {
            LOGGER.warn("hopper marker: reading the level failed (the rest of its removals are judged no hopper)", e);
        } finally {
            for (EntityStreamEvent event : events) {
                event.answerHopper(false);
            }
        }
    }

    private static @Nullable ClientGamePacketListener listener(ChannelHandlerContext context) {
        // Sanctioned off-thread read: the connection's volatile listener, which the game reads on this thread too.
        return context.pipeline().get("packet_handler") instanceof Connection connection
                && connection.getPacketListener() instanceof ClientGamePacketListener listener ? listener : null;
    }

    private record MarkerPacket(Runnable task) implements Packet<ClientGamePacketListener> {
        @Override
        public PacketType<MarkerPacket> type() {
            return TYPE;
        }

        @Override
        public void handle(ClientGamePacketListener listener) {
            task.run();
        }
    }
}
