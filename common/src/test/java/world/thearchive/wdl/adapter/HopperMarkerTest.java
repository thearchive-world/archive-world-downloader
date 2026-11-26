// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.google.common.collect.ImmutableList;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.impl.HopperGeometry;
import world.thearchive.wdl.core.EntityStreamEvent;
import world.thearchive.wdl.core.HopperCarts;
import world.thearchive.wdl.core.HopperLookup;
import world.thearchive.wdl.core.HopperRule;
import world.thearchive.wdl.core.ItemFacts;
import world.thearchive.wdl.testsupport.LogCapture;

class HopperMarkerTest {
    private static final String OVERWORLD = "minecraft:overworld";
    private static final String NETHER = "minecraft:the_nether";
    private static final HopperRule RULE = new HopperRule(HopperGeometry.AREA);

    @Test
    void aTaskAnswersEachPendingEventFromTheLookup() {
        FakeLookup lookup = FakeLookup.withOpenHopperAtOrigin(OVERWORLD);
        EntityStreamEvent away = removal(1, OVERWORLD, 10.5, 64.0, 10.5);
        EntityStreamEvent atHopper = removal(2, OVERWORLD, 0.5, 64.0, 0.5);
        List<Runnable> scheduled = new ArrayList<>();

        HopperMarker.queue(ImmutableList.of(away, atHopper), RULE, lookup, scheduled::add);

        assertEquals(1, scheduled.size(), "one task covers every event of the packet");
        assertEquals(EntityStreamEvent.HOPPER_PENDING, atHopper.hopper(), "nothing is answered before the task runs");
        scheduled.get(0).run();
        assertEquals(EntityStreamEvent.HOPPER_NONE, away.hopper(), "an item with no hopper below it");
        assertEquals(EntityStreamEvent.HOPPER_AT, atHopper.hopper(), "an item above an open hopper");
    }

    @Test
    void aMarkerInAnotherDimensionAnswersNoHopper() {
        FakeLookup lookup = FakeLookup.withOpenHopperAtOrigin(NETHER);
        EntityStreamEvent atHopper = removal(2, OVERWORLD, 0.5, 64.0, 0.5);

        HopperMarker.queue(ImmutableList.of(atHopper), RULE, lookup, Runnable::run);

        assertEquals(EntityStreamEvent.HOPPER_NONE, atHopper.hopper(),
                "the client's level is another world than the item's, so its blocks say nothing");
        assertEquals(0, lookup.blockReads, "no block of the other world is read");
    }

    @Test
    void aThrowingLookupAnswersNoHopperAndLogsOnce() {
        FakeLookup lookup = FakeLookup.withOpenHopperAtOrigin(OVERWORLD);
        lookup.failure = new IllegalStateException("the level could not be read");
        EntityStreamEvent first = removal(1, OVERWORLD, 0.5, 64.0, 0.5);
        EntityStreamEvent second = removal(2, OVERWORLD, 0.5, 64.0, 0.5);

        try (LogCapture log = LogCapture.attach(HopperMarker.class.getName())) {
            HopperMarker.queue(ImmutableList.of(first, second), RULE, lookup, Runnable::run);

            assertEquals(1, log.count(), "one failure, one warning");
            assertEquals(lookup.failure, log.thrown(0));
        }
        assertEquals(EntityStreamEvent.HOPPER_NONE, first.hopper(), "the event whose read failed");
        assertEquals(EntityStreamEvent.HOPPER_NONE, second.hopper(), "an event after the failure is answered too");
    }

    @Test
    void anAnsweredEventIsLeftAlone() {
        FakeLookup lookup = FakeLookup.withOpenHopperAtOrigin(OVERWORLD);
        EntityStreamEvent answered = removal(1, OVERWORLD, 10.5, 64.0, 10.5);
        answered.answerHopper(true);

        HopperMarker.queue(ImmutableList.of(answered), RULE, lookup, Runnable::run);

        assertEquals(EntityStreamEvent.HOPPER_AT, answered.hopper(), "the first answer stands");
        assertEquals(0, lookup.blockReads, "an answered event costs no read of the level");
    }

    @Test
    void anEventWhoseMarkerAnsweredIsNotAnsweredAgain() {
        FakeLookup lookup = FakeLookup.withOpenHopperAtOrigin(OVERWORLD);
        EntityStreamEvent answered = removal(1, OVERWORLD, 0.5, 64.0, 0.5);
        HopperCarts carts = new HopperCarts();
        carts.spawned(9, 1L, OVERWORLD, 0.0, 64.0, 0.5);
        carts.moved(9, 1L, new double[] { 0.1, 64.0, 0.5 }, RULE);
        carts.openWaits(answered, OVERWORLD, 0.5, 64.0, 0.5, RULE);
        answered.answerHopper(false);
        assertEquals(EntityStreamEvent.HOPPER_PENDING, answered.hopper(), "precondition: its cart wait is still open");

        HopperMarker.queue(ImmutableList.of(answered), RULE, lookup, Runnable::run);

        assertEquals(0, lookup.blockReads, "the marker's answer is given, so the level is not read for it again");
        assertEquals(EntityStreamEvent.HOPPER_PENDING, answered.hopper(), "the cart wait still decides it");
    }

    private static EntityStreamEvent removal(int id, String dimension, double x, double y, double z) {
        return EntityStreamEvent.removed(id, id, new UUID(1, id), false, false, EntityStreamEvent.HEALTH_UNKNOWN, false,
                false, false, new ItemFacts(dimension, x, y, z, null, 1), 0L, () -> true, 0L);
    }

    private static final class FakeLookup implements HopperLookup {
        private final Map<List<Integer>, Block> blocks = new HashMap<>();
        private final String dimension;
        private @Nullable RuntimeException failure;
        private int blockReads;

        private FakeLookup(String dimension) {
            this.dimension = dimension;
        }

        static FakeLookup withOpenHopperAtOrigin(String dimension) {
            FakeLookup lookup = new FakeLookup(dimension);
            lookup.blocks.put(ImmutableList.of(0, 63, 0), Block.HOPPER_ENABLED);
            lookup.blocks.put(ImmutableList.of(0, 64, 0), Block.EMPTY);
            return lookup;
        }

        @Override
        public Block at(int x, int y, int z) {
            blockReads++;
            if (failure != null) {
                throw failure;
            }
            return blocks.getOrDefault(ImmutableList.of(x, y, z), Block.UNLOADED);
        }

        @Override
        public @Nullable String dimension() {
            return dimension;
        }

        @Override
        public boolean containerEntityIn(int x, int y, int z) {
            return false;
        }
    }
}
