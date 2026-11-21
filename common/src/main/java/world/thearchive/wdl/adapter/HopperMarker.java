// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import io.netty.channel.ChannelHandlerContext;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.INetHandlerPlayClient;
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
        NetworkManager connection = playConnection(context);
        return connection == null ? null : connection::isChannelOpen;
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
