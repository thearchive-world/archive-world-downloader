// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import io.netty.channel.ChannelHandlerContext;
import java.util.List;
import java.util.function.Consumer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import world.thearchive.wdl.core.EntityStreamEvent;
import world.thearchive.wdl.core.HopperLookup;
import world.thearchive.wdl.core.HopperRule;
import world.thearchive.wdl.core.ItemFacts;

final class HopperMarker {
    private static final Logger LOGGER = LogManager.getLogger(HopperMarker.class);

    private HopperMarker() {}

    static void queue(ChannelHandlerContext context, List<EntityStreamEvent> events, HopperRule rule,
            HopperLookup lookup) {
        queue(events, rule, lookup, task -> {
            if (!ClientQueue.schedule(context, task)) {
                for (EntityStreamEvent event : events) {
                    event.answerHopper(false);
                }
            }
        });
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
}
