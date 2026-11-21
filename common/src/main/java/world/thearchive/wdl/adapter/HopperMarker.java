// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import io.netty.channel.ChannelHandlerContext;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.core.EntityStreamEvent;
import world.thearchive.wdl.core.HopperLookup;
import world.thearchive.wdl.core.HopperRule;
import world.thearchive.wdl.core.ItemFacts;

final class HopperMarker {
    private static final Logger LOGGER = LogManager.getLogger(HopperMarker.class);

    private HopperMarker() {}

    static @Nullable BooleanSupplier accepting(ChannelHandlerContext context) {
        Connection connection = playConnection(context);
        return connection == null ? null : connection::isConnected;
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
     * Runs {@code task} at once on the client thread; elsewhere queues it on the client's task queue behind every
     * packet queued so far, or returns false, with nothing run or queued, when the connection has no play listener.
     */
    static boolean schedule(ChannelHandlerContext context, Runnable task) {
        // Sanctioned off-thread read: the client singleton, set before any connection.
        Minecraft minecraft = Minecraft.getInstance();
        // Sanctioned off-thread read: compares this thread with the client's own thread, set at startup.
        if (minecraft.isSameThread()) {
            task.run();
            return true;
        }
        if (playConnection(context) == null) {
            return false;
        }
        // Sanctioned off-thread call: the game queues each packet bound for the client thread the same way, from this
        // thread.
        minecraft.execute(task);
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
