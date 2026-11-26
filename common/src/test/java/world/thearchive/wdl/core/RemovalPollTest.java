// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import world.thearchive.wdl.core.RemovalRules.Kind;
import world.thearchive.wdl.core.RemovalRules.Verdict;
import world.thearchive.wdl.testsupport.JulCapture;

class RemovalPollTest {
    private static final UUID A = new UUID(0L, 1L);
    private static final UUID B = new UUID(0L, 2L);
    private static final UUID C = new UUID(0L, 3L);
    private static final String FAILURE = "entity removal poll failed";
    private static final String HOPPER_GIVEN_UP = "hopper check given up";
    private static final String CART_WAIT_GIVEN_UP = "cart wait given up";
    private static final BooleanSupplier ACCEPTING = () -> true;

    @RegisterExtension
    final JulCapture warnings = JulCapture.of(RemovalPoll.class);

    private final EntityStreamQueue queue = new EntityStreamQueue();
    private final FakeRecords records = new FakeRecords();
    private final DroppedEntities dropped = new DroppedEntities();
    private long timeCount;
    private long gameTime = 1_000L;

    private static EntityStreamEvent death(int id, long spawnNumber, UUID uuid) {
        return EntityStreamEvent.removed(id, spawnNumber, uuid, true, false, 0.0f, false, false, false, null, 0L, null,
                0L);
    }

    private static EntityStreamEvent takenRemoval(int id, long spawnNumber, UUID uuid, boolean rightBefore,
            boolean late) {
        return EntityStreamEvent.removed(id, spawnNumber, uuid, false, false, EntityStreamEvent.HEALTH_UNKNOWN,
                rightBefore, late, false, null, 0L, null, 0L);
    }

    private static ItemFacts facts(int count) {
        return new ItemFacts("home", 0.5, 64.0, 0.5, "pebble", count);
    }

    private static EntityStreamEvent itemRemoval(int id, long spawnNumber, UUID uuid, int count, long timeCount,
            @Nullable BooleanSupplier accepting) {
        return itemRemoval(id, spawnNumber, uuid, count, timeCount, accepting, 0L);
    }

    private static EntityStreamEvent itemRemoval(int id, long spawnNumber, UUID uuid, int count, long timeCount,
            @Nullable BooleanSupplier accepting, long builtAt) {
        return EntityStreamEvent.removed(id, spawnNumber, uuid, false, false, EntityStreamEvent.HEALTH_UNKNOWN, false,
                false, false, facts(count), timeCount, accepting, builtAt);
    }

    // Only the open cart wait keeps the removal pending.
    private static EntityStreamEvent cartWaiting(int id, long spawnNumber, UUID uuid, long builtAt) {
        EntityStreamEvent event = itemRemoval(id, spawnNumber, uuid, ItemCounts.UNKNOWN, 1L, ACCEPTING, builtAt);
        event.answerHopper(false);
        event.openCartWait();
        return event;
    }

    private static EntityStreamEvent answeredRemoval(int id, long spawnNumber, UUID uuid, int count, long timeCount,
            boolean atHopper) {
        EntityStreamEvent event = itemRemoval(id, spawnNumber, uuid, count, timeCount, ACCEPTING);
        event.answerHopper(atHopper);
        return event;
    }

    private static EntityStreamEvent rise(int id, int rise, long timeCount) {
        return EntityStreamEvent.rose(id, 1L, facts(10 + rise), 10, timeCount);
    }

    private static LongSupplier clock(long... values) {
        int[] next = { 0 };
        return () -> values[next[0]++];
    }

    private RemovalPoll poll() {
        return new RemovalPoll(queue, records, dropped, true, () -> 0L);
    }

    @Test
    void aDeathIsRemovedCountedAndRemembered() {
        records.hold(5, 1L, Kind.LIVING, A);
        queue.append(death(5, 1L, A));
        RemovalPoll poll = poll();
        poll.run();
        assertEquals(1, poll.deathDrops());
        assertEquals(0, poll.projectileDrops());
        assertTrue(dropped.contains(A));
        assertFalse(records.holds(5));
        assertEquals(1, poll.polled());
        assertEquals(0, poll.failed());
    }

    @Test
    void aProjectileEndIsRemovedCountedAndRemembered() {
        records.hold(6, 2L, Kind.THROWN, B);
        queue.append(EntityStreamEvent.removed(6, 2L, B, true, false, EntityStreamEvent.HEALTH_UNKNOWN, false, false,
                false, null, 0L, null, 0L));
        RemovalPoll poll = poll();
        poll.run();
        assertEquals(1, poll.projectileDrops());
        assertEquals(0, poll.deathDrops());
        assertTrue(dropped.contains(B));
    }

    @Test
    void aKeptRemovalTouchesNothing() {
        records.hold(5, 1L, Kind.LIVING, A);
        queue.append(EntityStreamEvent.removed(5, 1L, A, false, false, 0.0f, false, false, false, null, 0L, null, 0L));
        RemovalPoll poll = poll();
        poll.run();
        assertFalse(records.calls.contains("remove 5/1"));
        assertEquals(0, poll.deathDrops());
        assertEquals(0, poll.projectileDrops());
        assertEquals(0, dropped.size());
        assertTrue(records.holds(5));
    }

    @Test
    void aKeepIsReportedOnceWithItsIdAndSpawnNumber() {
        records.hold(7, 3L, Kind.LIVING, A);
        queue.append(EntityStreamEvent.removed(7, 3L, A, true, false, 5.0f, false, false, false, null, 0L, null, 0L));
        poll().run();
        assertEquals(Collections.singletonList("7/3"), records.keeps);
        assertFalse(records.calls.contains("remove 7/3"));
    }

    @Test
    void aDropIsNeverReportedAsKept() {
        records.hold(7, 3L, Kind.LIVING, A);
        queue.append(death(7, 3L, A));
        RemovalPoll poll = poll();
        poll.run();
        assertTrue(records.keeps.isEmpty());
        assertEquals(1, poll.deathDrops());
    }

    @Test
    void aFailedRemoveIsNeverReportedAsKept() {
        records.hold(7, 3L, Kind.LIVING, A);
        records.refuseRemove(7);
        queue.append(death(7, 3L, A));
        RemovalPoll poll = poll();
        poll.run();
        assertTrue(records.keeps.isEmpty());
        assertEquals(0, poll.deathDrops());
        assertEquals(0, poll.projectileDrops());
    }

    @Test
    void aRemovalOfTheRecordNoLongerHeldIsReportedAsKeptWithItsOwnNumber() {
        records.hold(7, 4L, Kind.LIVING, A);
        queue.append(death(7, 3L, A));
        poll().run();
        assertEquals(Collections.singletonList("7/3"), records.keeps);
    }

    @Test
    void aSpawnIsNeverReportedAsKept() {
        queue.append(EntityStreamEvent.spawned(7, 3L, A));
        poll().run();
        assertTrue(records.keeps.isEmpty());
    }

    @Test
    void aRecordReplacedBeforeThePollIsNotDropped() {
        records.hold(5, 2L, Kind.LIVING, A);
        queue.append(death(5, 1L, A));
        RemovalPoll poll = poll();
        poll.run();
        assertEquals(0, poll.deathDrops());
        assertEquals(0, poll.projectileDrops());
        assertFalse(dropped.contains(A));
        assertTrue(records.holds(5, 2L));
    }

    @Test
    void aDropWhoseRemoveFailsIsNotCountedOrRemembered() {
        records.hold(5, 1L, Kind.LIVING, A);
        records.refuseRemove(5);
        queue.append(death(5, 1L, A));
        RemovalPoll poll = poll();
        poll.run();
        assertEquals(0, poll.deathDrops());
        assertFalse(dropped.contains(A));
        assertFalse(records.calls.contains("holds " + A));
    }

    @Test
    void aUuidStillHeldUnderAnotherIdIsNotRemembered() {
        records.hold(5, 1L, Kind.LIVING, A);
        records.hold(9, 3L, Kind.LIVING, A);
        queue.append(death(5, 1L, A));
        RemovalPoll poll = poll();
        poll.run();
        assertEquals(1, poll.deathDrops());
        assertFalse(dropped.contains(A));
    }

    @Test
    void aSpawnTakesItsUuidOutOfTheRememberedSet() {
        dropped.add(A);
        queue.append(EntityStreamEvent.spawned(9, 3L, A));
        RemovalPoll poll = poll();
        poll.run();
        assertFalse(dropped.contains(A));
        assertEquals(1, poll.polled());
    }

    @Test
    void eventsAreAppliedInQueueOrder() {
        records.hold(5, 1L, Kind.LIVING, A);
        queue.append(death(5, 1L, A));
        queue.append(EntityStreamEvent.spawned(9, 3L, A));
        poll().run();
        assertFalse(dropped.contains(A));

        EntityStreamQueue otherQueue = new EntityStreamQueue();
        FakeRecords otherRecords = new FakeRecords();
        DroppedEntities otherDropped = new DroppedEntities();
        otherRecords.hold(5, 1L, Kind.LIVING, A);
        otherQueue.append(EntityStreamEvent.spawned(9, 3L, A));
        otherQueue.append(death(5, 1L, A));
        new RemovalPoll(otherQueue, otherRecords, otherDropped, true, () -> 0L).run();
        assertTrue(otherDropped.contains(A));
    }

    @Test
    void aThrowingEventIsCountedAndTheNextIsStillApplied() {
        assertOneThrowingEventIsCounted(new IllegalStateException("test"));
    }

    @Test
    void anErrorIsCaughtLikeAnException() {
        assertOneThrowingEventIsCounted(new LinkageError("test"));
    }

    private void assertOneThrowingEventIsCounted(Throwable thrown) {
        records.hold(5, 1L, Kind.LIVING, A);
        records.hold(6, 2L, Kind.LIVING, B);
        records.throwOn(5, thrown);
        queue.append(death(5, 1L, A));
        queue.append(death(6, 2L, B));
        RemovalPoll poll = poll();
        poll.run();
        assertEquals(1, poll.failed());
        assertEquals(2, poll.polled());
        assertEquals(1, poll.deathDrops());
        assertFalse(records.holds(6));
        assertTrue(records.holds(5));
        assertSame(thrown, warnings.drain(FAILURE).getThrown());
    }

    @Test
    void onlyTheFirstFailureIsLogged() {
        IllegalStateException first = new IllegalStateException("first");
        records.hold(5, 1L, Kind.LIVING, A);
        records.hold(6, 2L, Kind.LIVING, B);
        records.hold(7, 3L, Kind.LIVING, C);
        records.throwOn(5, first);
        records.throwOn(6, new IllegalStateException("second"));
        queue.append(death(5, 1L, A));
        queue.append(death(6, 2L, B));
        queue.append(death(7, 3L, C));
        RemovalPoll poll = poll();
        poll.run();
        assertEquals(2, poll.failed());
        LogRecord logged = warnings.drain(FAILURE);
        assertEquals(Level.WARNING, logged.getLevel());
        assertSame(first, logged.getThrown());
    }

    @Test
    void aThrowFromTheRemoveIsCountedToo() {
        IllegalStateException thrown = new IllegalStateException("test");
        records.hold(5, 1L, Kind.LIVING, A);
        records.hold(6, 2L, Kind.LIVING, B);
        records.throwOnRemove(5, thrown);
        queue.append(death(5, 1L, A));
        queue.append(death(6, 2L, B));
        RemovalPoll poll = poll();
        poll.run();
        assertEquals(1, poll.failed());
        assertEquals(1, poll.deathDrops());
        assertFalse(records.holds(6));
        assertTrue(dropped.contains(B));
        assertSame(thrown, warnings.drain(FAILURE).getThrown());
    }

    @Test
    void aThrowOutsideAnEventIsSwallowedAndCounted() {
        LinkageError thrown = new LinkageError("test");
        records.hold(5, 1L, Kind.LIVING, A);
        queue.append(death(5, 1L, A));
        RemovalPoll poll = new RemovalPoll(queue, records, dropped, true, () -> {
            throw thrown;
        });
        poll.run();
        assertEquals(1, poll.failed());
        assertSame(thrown, warnings.drain(FAILURE).getThrown());
    }

    @Test
    void theTimeOfEachRunIsAdded() {
        RemovalPoll poll = new RemovalPoll(queue, records, dropped, true, clock(100L, 350L, 1000L, 1010L));
        poll.run();
        poll.run();
        assertEquals(260L, poll.nanos());
    }

    @Test
    void aDropIsLoggedWithItsUuidAndRuleAndOnlyWhenItHappened() {
        records.hold(5, 1L, Kind.LIVING, A);
        records.hold(6, 2L, Kind.LIVING, B);
        records.refuseRemove(6);
        queue.append(death(5, 1L, A));
        queue.append(death(6, 2L, B));
        List<LogRecord> logged = new ArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                if (record.getLevel() == Level.FINE) {
                    logged.add(record);
                }
            }

            @Override
            public void flush() {}

            @Override
            public void close() {}
        };
        Logger logger = Logger.getLogger(RemovalPoll.class.getName());
        Level previous = logger.getLevel();
        handler.setLevel(Level.FINE);
        logger.setLevel(Level.FINE);
        logger.addHandler(handler);
        try {
            poll().run();
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previous);
        }
        assertEquals(1, logged.size());
        assertArrayEquals(new Object[] { A, Verdict.DEATH }, logged.get(0).getParameters());
    }

    @Test
    void aPickupIsDroppedCountedAndRemembered() {
        records.hold(5, 1L, Kind.ITEM, A);
        queue.append(takenRemoval(5, 1L, A, true, false));
        RemovalPoll poll = poll();
        poll.run();
        assertEquals(1, Collections.frequency(records.calls, "remove 5/1"));
        assertEquals(1, poll.pickupDrops());
        assertEquals(0, poll.latePickupDrops());
        assertEquals(0, poll.deathDrops());
        assertEquals(0, poll.projectileDrops());
        assertTrue(dropped.contains(A));
        assertTrue(records.keeps.isEmpty());
    }

    @Test
    void aLatePickupIsCountedApart() {
        records.hold(5, 1L, Kind.ARROW, A);
        queue.append(takenRemoval(5, 1L, A, false, true));
        RemovalPoll poll = poll();
        poll.run();
        assertEquals(1, poll.latePickupDrops());
        assertEquals(0, poll.pickupDrops());
        assertEquals(0, poll.deathDrops());
        assertEquals(0, poll.projectileDrops());
        assertTrue(dropped.contains(A));
        assertTrue(records.keeps.isEmpty());
    }

    @Test
    void aPickupWhoseRemoveFailsIsNotCounted() {
        records.hold(5, 1L, Kind.ITEM, A);
        records.hold(6, 2L, Kind.ITEM, B);
        records.refuseRemove(5);
        records.refuseRemove(6);
        queue.append(takenRemoval(5, 1L, A, true, false));
        queue.append(takenRemoval(6, 2L, B, false, true));
        RemovalPoll poll = poll();
        poll.run();
        assertEquals(0, poll.pickupDrops());
        assertEquals(0, poll.latePickupDrops());
        assertEquals(0, dropped.size());
        assertTrue(records.keeps.isEmpty());
    }

    @Test
    void aPickupIsKeptWhenThePickupRulesAreOff() {
        records.hold(5, 1L, Kind.ITEM, A);
        queue.append(takenRemoval(5, 1L, A, true, true));
        RemovalPoll poll = new RemovalPoll(queue, records, dropped, false, () -> 0L);
        poll.run();
        assertEquals(Collections.singletonList("5/1"), records.keeps);
        assertEquals(0, poll.pickupDrops());
        assertEquals(0, poll.latePickupDrops());
        assertTrue(records.holds(5));
    }

    @Test
    void theKindIsAskedForTheRecordTheEventNames() {
        records.hold(5, 1L, Kind.LIVING, A);
        queue.append(death(5, 1L, A));
        poll().run();
        assertEquals(Arrays.asList("kindOf 5/1", "remove 5/1", "holds " + A), records.calls);
    }

    @Test
    void aHopperDropIsCountedAndRemembered() {
        records.hold(5, 1L, Kind.ITEM, A);
        queue.append(answeredRemoval(5, 1L, A, 4, 1L, true));
        RemovalPoll poll = poll();
        poll.run();
        assertEquals(1, poll.hopperDrops());
        assertEquals(0, poll.pickupDrops());
        assertEquals(0, poll.latePickupDrops());
        assertEquals(0, poll.mergeDrops());
        assertEquals(1, poll.polled());
        assertTrue(dropped.contains(A));
        assertFalse(records.holds(5));
        assertTrue(records.keeps.isEmpty());
    }

    @Test
    void aHopperDropLeavesEntryThatRiseConsumes() {
        records.hold(5, 1L, Kind.ITEM, A);
        records.hold(6, 1L, Kind.ITEM, B);
        queue.append(answeredRemoval(5, 1L, A, 4, 1L, true));
        queue.append(answeredRemoval(6, 1L, B, 4, 1L, false));
        queue.append(rise(9, 4, 1L));
        RemovalPoll poll = poll();
        poll.run();
        assertEquals(1, poll.hopperDrops());
        assertEquals(0, poll.mergeDrops());
        assertTrue(records.holds(6));
        queue.append(EntityStreamEvent.timed(2L, 0L));
        queue.append(EntityStreamEvent.timed(3L, 0L));
        poll.run();
        assertEquals(Collections.singletonList("6/1"), records.keeps);
    }

    @Test
    void aHopperDropWhoseRemoveFailsIsNotCounted() {
        records.hold(5, 1L, Kind.ITEM, A);
        records.hold(6, 1L, Kind.ITEM, B);
        records.refuseRemove(5);
        queue.append(answeredRemoval(5, 1L, A, 4, 1L, true));
        queue.append(answeredRemoval(6, 1L, B, 4, 1L, false));
        queue.append(rise(9, 4, 1L));
        RemovalPoll poll = poll();
        poll.run();
        assertEquals(0, poll.hopperDrops());
        assertFalse(dropped.contains(A));
        assertTrue(records.keeps.isEmpty());
        assertEquals(1, poll.mergeDrops());
        assertFalse(records.holds(6));
    }

    @Test
    void thePollStopsAtPendingItemRemoval() {
        dropped.add(B);
        records.hold(5, 1L, Kind.ITEM, A);
        EntityStreamEvent removal = itemRemoval(5, 1L, A, 4, 1L, ACCEPTING);
        queue.append(removal);
        queue.append(EntityStreamEvent.spawned(9, 3L, B));
        RemovalPoll poll = poll();
        poll.run();
        poll.run();
        assertEquals(0, poll.polled());
        assertEquals(EntityStreamEvent.HOPPER_PENDING, removal.hopper());
        assertTrue(dropped.contains(B));
        assertTrue(records.calls.isEmpty());
        assertEquals(0, poll.hopperTimeouts());
    }

    @Test
    void anAnswerLetsTheNextRunGoOn() {
        dropped.add(B);
        records.hold(5, 1L, Kind.ITEM, A);
        EntityStreamEvent removal = itemRemoval(5, 1L, A, 4, 1L, ACCEPTING);
        queue.append(removal);
        queue.append(EntityStreamEvent.spawned(9, 3L, B));
        RemovalPoll poll = poll();
        poll.run();
        removal.answerHopper(false);
        poll.run();
        assertEquals(2, poll.polled());
        assertFalse(dropped.contains(B));
        assertTrue(records.holds(5));
        assertTrue(records.keeps.isEmpty());
    }

    @Test
    void aRemovalWhoseListenerStoppedAcceptingIsAnsweredNoHopper() {
        records.hold(5, 1L, Kind.ITEM, A);
        boolean[] accepting = { true };
        EntityStreamEvent removal = itemRemoval(5, 1L, A, ItemCounts.UNKNOWN, 1L, () -> accepting[0]);
        queue.append(removal);
        queue.append(EntityStreamEvent.spawned(9, 3L, B));
        RemovalPoll poll = poll();
        poll.run();
        assertEquals(0, poll.polled());
        accepting[0] = false;
        poll.run();
        assertEquals(EntityStreamEvent.HOPPER_NONE, removal.hopper());
        assertEquals(2, poll.polled());
        assertEquals(Collections.singletonList("5/1"), records.keeps);
        assertEquals(0, poll.hopperTimeouts());
    }

    @Test
    void aPendingRemovalWithoutListenerIsAnsweredNoHopper() {
        records.hold(5, 1L, Kind.ITEM, A);
        EntityStreamEvent removal = itemRemoval(5, 1L, A, ItemCounts.UNKNOWN, 1L, null);
        queue.append(removal);
        RemovalPoll poll = poll();
        poll.run();
        assertEquals(EntityStreamEvent.HOPPER_NONE, removal.hopper());
        assertEquals(1, poll.polled());
        assertEquals(0, poll.hopperTimeouts());
    }

    @Test
    void aWaitPastTheBackstopIsAnsweredNoHopperAndCounted() {
        records.hold(5, 1L, Kind.ITEM, A);
        records.hold(6, 2L, Kind.ITEM, B);
        EntityStreamEvent first = itemRemoval(5, 1L, A, ItemCounts.UNKNOWN, 1L, ACCEPTING);
        queue.append(first);
        RemovalPoll poll = poll();
        for (int run = 1; run < RemovalPoll.BACKSTOP_TICKS; run++) {
            poll.run();
        }
        assertEquals(EntityStreamEvent.HOPPER_PENDING, first.hopper());
        assertEquals(0, poll.polled());
        poll.run();
        assertEquals(EntityStreamEvent.HOPPER_NONE, first.hopper());
        assertEquals(1, poll.hopperTimeouts());
        assertEquals(1, poll.polled());
        assertEquals(Level.WARNING, warnings.drain(HOPPER_GIVEN_UP).getLevel());

        EntityStreamEvent second = itemRemoval(6, 2L, B, ItemCounts.UNKNOWN, 1L, ACCEPTING, poll.runs());
        queue.append(second);
        for (int run = 1; run < RemovalPoll.BACKSTOP_TICKS; run++) {
            poll.run();
        }
        assertEquals(EntityStreamEvent.HOPPER_PENDING, second.hopper());
        poll.run();
        assertEquals(EntityStreamEvent.HOPPER_NONE, second.hopper());
        assertEquals(2, poll.hopperTimeouts());
        assertEquals(Arrays.asList("5/1", "6/2"), records.keeps);
    }

    @Test
    void runToEndAnswersEveryWaitWithoutCountingTimeout() {
        records.hold(5, 1L, Kind.ITEM, A);
        EntityStreamEvent removal = itemRemoval(5, 1L, A, ItemCounts.UNKNOWN, 1L, ACCEPTING);
        queue.append(removal);
        queue.append(EntityStreamEvent.spawned(9, 3L, B));
        RemovalPoll poll = poll();
        poll.runToEnd();
        assertEquals(EntityStreamEvent.HOPPER_NONE, removal.hopper());
        assertEquals(2, poll.polled());
        assertEquals(0, poll.hopperTimeouts());
        assertEquals(Collections.singletonList("5/1"), records.keeps);
    }

    @Test
    void anItemWithoutCountIsKeptAtOnce() {
        records.hold(5, 1L, Kind.ITEM, A);
        queue.append(answeredRemoval(5, 1L, A, ItemCounts.UNKNOWN, 1L, false));
        poll().run();
        assertEquals(Collections.singletonList("5/1"), records.keeps);
    }

    @Test
    void anItemWithCountIsNotKeptUntilItsMarkEnds() {
        records.hold(5, 1L, Kind.ITEM, A);
        queue.append(answeredRemoval(5, 1L, A, 4, 1L, false));
        RemovalPoll poll = poll();
        poll.run();
        assertTrue(records.keeps.isEmpty());
        assertTrue(records.holds(5));
        queue.append(EntityStreamEvent.timed(2L, 0L));
        poll.run();
        assertTrue(records.keeps.isEmpty());
        queue.append(EntityStreamEvent.timed(3L, 0L));
        poll.run();
        assertEquals(Collections.singletonList("5/1"), records.keeps);
    }

    @Test
    void runToEndKeepsEveryOpenCandidate() {
        records.hold(5, 1L, Kind.ITEM, A);
        records.hold(6, 2L, Kind.ITEM, B);
        queue.append(answeredRemoval(5, 1L, A, 4, 1L, false));
        queue.append(answeredRemoval(6, 2L, B, 3, 1L, false));
        RemovalPoll poll = poll();
        poll.run();
        assertTrue(records.keeps.isEmpty());
        poll.runToEnd();
        assertEquals(Arrays.asList("5/1", "6/2"), records.keeps);
    }

    @Test
    void runToEndNeverThrows() {
        IllegalStateException thrown = new IllegalStateException("test");
        records.hold(5, 1L, Kind.ITEM, A);
        records.hold(6, 1L, Kind.ITEM, B);
        records.hold(7, 1L, Kind.ITEM, C);
        records.throwOnRestore(5, thrown);
        queue.append(EntityStreamEvent.emptied(5, 1L, facts(30), 1L));
        queue.append(EntityStreamEvent.emptied(6, 1L, facts(30), 1L));
        queue.append(answeredRemoval(7, 1L, C, 4, 1L, false));
        RemovalPoll poll = poll();
        poll.runToEnd();
        assertEquals(1, poll.failed());
        assertEquals(Arrays.asList("5/1 pebble 30", "6/1 pebble 30"), records.restores);
        assertEquals(1, poll.restored());
        assertEquals(Collections.singletonList("7/1"), records.keeps);
        assertSame(thrown, warnings.drain(FAILURE).getThrown());
    }

    @Test
    void aRestoreIsCountedOnlyWhenItWrote() {
        records.answerRestores(false, true, true);
        queue.append(EntityStreamEvent.emptied(5, 1L, facts(30), 1L));
        queue.append(EntityStreamEvent.emptied(6, 1L, facts(20), 1L));
        queue.append(EntityStreamEvent.emptied(7, 1L, facts(10), 1L));
        queue.append(EntityStreamEvent.timed(2L, 0L));
        queue.append(EntityStreamEvent.timed(3L, 0L));
        RemovalPoll poll = poll();
        poll.run();
        assertEquals(Arrays.asList("5/1 pebble 30", "6/1 pebble 20", "7/1 pebble 10"), records.restores);
        assertEquals(2, poll.restored());
    }

    @Test
    void aThrowingAnswerTestIsFailureAndAnswersNoHopper() {
        IllegalStateException thrown = new IllegalStateException("test");
        records.hold(5, 1L, Kind.ITEM, A);
        EntityStreamEvent removal = itemRemoval(5, 1L, A, ItemCounts.UNKNOWN, 1L, () -> {
            throw thrown;
        });
        queue.append(removal);
        queue.append(EntityStreamEvent.spawned(9, 3L, B));
        RemovalPoll poll = poll();
        poll.run();
        assertEquals(1, poll.failed());
        assertEquals(EntityStreamEvent.HOPPER_NONE, removal.hopper());
        assertEquals(2, poll.polled());
        assertEquals(Collections.singletonList("5/1"), records.keeps);
        assertSame(thrown, warnings.drain(FAILURE).getThrown());
    }

    @Test
    void theTimeOfRunToEndIsAdded() {
        RemovalPoll poll = new RemovalPoll(queue, records, dropped, true, clock(100L, 350L));
        poll.runToEnd();
        assertEquals(250L, poll.nanos());
    }

    @Test
    void aMergeDropIsCountedAndRemembered() {
        records.hold(5, 1L, Kind.ITEM, A);
        queue.append(answeredRemoval(5, 1L, A, 4, 1L, false));
        queue.append(rise(9, 4, 1L));
        RemovalPoll poll = poll();
        poll.run();
        assertEquals(1, poll.mergeDrops());
        assertEquals(0, poll.hopperDrops());
        assertFalse(records.holds(5));
        assertTrue(dropped.contains(A));
        poll.runToEnd();
        assertTrue(records.keeps.isEmpty());
    }

    @Test
    void aMergeDropWhoseRemoveFailsIsNotCounted() {
        records.hold(5, 1L, Kind.ITEM, A);
        records.refuseRemove(5);
        queue.append(answeredRemoval(5, 1L, A, 4, 1L, false));
        queue.append(rise(9, 4, 1L));
        RemovalPoll poll = poll();
        poll.run();
        assertEquals(1, Collections.frequency(records.calls, "remove 5/1"));
        assertEquals(0, poll.mergeDrops());
        assertFalse(dropped.contains(A));
        assertFalse(records.calls.contains("holds " + A));
    }

    @Test
    void anUnusedCandidateIsKeptExactlyOnce() {
        records.hold(5, 1L, Kind.ITEM, A);
        queue.append(answeredRemoval(5, 1L, A, 4, 1L, false));
        queue.append(EntityStreamEvent.timed(2L, 0L));
        queue.append(EntityStreamEvent.timed(3L, 0L));
        queue.append(EntityStreamEvent.timed(4L, 0L));
        RemovalPoll poll = poll();
        poll.run();
        poll.runToEnd();
        assertEquals(Collections.singletonList("5/1"), records.keeps);
    }

    @Test
    void aRemovalPolledAfterItsRecordWasDrainedIsNoCandidate() {
        queue.append(answeredRemoval(5, 1L, A, 4, 1L, false));
        RemovalPoll poll = poll();
        poll.run();
        assertEquals(Collections.singletonList("5/1"), records.keeps);
        queue.append(rise(9, 4, 1L));
        poll.run();
        assertEquals(0, poll.mergeDrops());
        assertFalse(records.calls.contains("remove 5/1"));
    }

    @Test
    void aSpawnForgetsTheCandidateOfItsId() {
        records.hold(5, 1L, Kind.ITEM, A);
        queue.append(answeredRemoval(5, 1L, A, 4, 1L, false));
        queue.append(EntityStreamEvent.spawned(5, 2L, A));
        queue.append(EntityStreamEvent.timed(2L, 0L));
        queue.append(EntityStreamEvent.timed(3L, 0L));
        RemovalPoll poll = poll();
        poll.run();
        poll.runToEnd();
        assertTrue(records.keeps.isEmpty());
    }

    @Test
    void aDrainedCandidateIsNeverKept() {
        records.hold(5, 1L, Kind.ITEM, A);
        queue.append(answeredRemoval(5, 1L, A, 4, 1L, false));
        RemovalPoll poll = poll();
        poll.run();
        poll.drained(5, 1L);
        queue.append(EntityStreamEvent.timed(2L, 0L));
        queue.append(EntityStreamEvent.timed(3L, 0L));
        poll.run();
        poll.runToEnd();
        assertTrue(records.keeps.isEmpty());
    }

    @Test
    void aDropInsideTheWindowClosesItWithNothingDone() {
        records.hold(5, 1L, Kind.ITEM, A);
        records.hold(6, 1L, Kind.ITEM, B);
        queue.append(EntityStreamEvent.emptied(5, 1L, facts(30), 1L));
        queue.append(EntityStreamEvent.emptied(6, 1L, facts(30), 1L));
        queue.append(answeredRemoval(5, 1L, A, ItemCounts.UNKNOWN, 1L, true));
        EntityStreamEvent pickup = EntityStreamEvent.removed(6, 1L, B, false, false, EntityStreamEvent.HEALTH_UNKNOWN,
                true, false, false, facts(ItemCounts.UNKNOWN), 1L, ACCEPTING, 0L);
        pickup.answerHopper(false);
        queue.append(pickup);
        queue.append(EntityStreamEvent.timed(2L, 0L));
        queue.append(EntityStreamEvent.timed(3L, 0L));
        RemovalPoll poll = poll();
        poll.run();
        poll.runToEnd();
        assertEquals(1, poll.hopperDrops());
        assertEquals(1, poll.pickupDrops());
        assertTrue(records.restores.isEmpty());
    }

    @Test
    void thePollStopsWhileCartWaitIsOpenAndGoesOnWhenItCloses() {
        records.hold(5, 1L, Kind.ITEM, A);
        records.hold(6, 1L, Kind.ITEM, B);
        EntityStreamEvent missed = cartWaiting(5, 1L, A, 0L);
        EntityStreamEvent swept = cartWaiting(6, 1L, B, 0L);
        queue.append(missed);
        queue.append(swept);
        RemovalPoll poll = poll();
        poll.run();
        assertEquals(0, poll.polled());
        missed.closeCartWait(false);
        poll.run();
        assertEquals(1, poll.polled());
        assertEquals(Collections.singletonList("5/1"), records.keeps);
        swept.closeCartWait(true);
        poll.run();
        assertEquals(2, poll.polled());
        assertEquals(1, poll.hopperDrops());
        assertFalse(records.holds(6));
        assertEquals(0, poll.cartWaitTimeouts());
    }

    @Test
    void removalsWaitingOnSilentCartAllEndWithinOneBackstop() {
        records.hold(5, 1L, Kind.ITEM, A);
        records.hold(6, 1L, Kind.ITEM, B);
        records.hold(7, 1L, Kind.ITEM, C);
        RemovalPoll poll = poll();
        queue.append(cartWaiting(5, 1L, A, poll.runs()));
        for (int run = 1; run <= 50; run++) {
            poll.run();
        }
        assertEquals(50L, poll.runs());
        queue.append(cartWaiting(6, 1L, B, poll.runs()));
        queue.append(cartWaiting(7, 1L, C, poll.runs()));
        for (int run = 51; run < RemovalPoll.BACKSTOP_TICKS; run++) {
            poll.run();
        }
        assertEquals(0, poll.polled());
        poll.run();
        assertEquals(1, poll.polled(), "the first ends one backstop after it was built");
        for (int run = RemovalPoll.BACKSTOP_TICKS + 1; run < RemovalPoll.BACKSTOP_TICKS + 50; run++) {
            poll.run();
        }
        assertEquals(1, poll.polled());
        poll.run();
        assertEquals(3, poll.polled(), "the later two end one backstop after they were built, not after the first");
        assertEquals(3, poll.cartWaitTimeouts());
        assertEquals(Arrays.asList("5/1", "6/1", "7/1"), records.keeps);
        warnings.drain(CART_WAIT_GIVEN_UP);
    }

    @Test
    void aGiveUpWithOnlyCartWaitsOpenCountsAsCartWait() {
        records.hold(5, 1L, Kind.ITEM, A);
        records.hold(6, 1L, Kind.ITEM, B);
        RemovalPoll poll = poll();
        EntityStreamEvent first = cartWaiting(5, 1L, A, poll.runs());
        queue.append(first);
        for (int run = 1; run <= RemovalPoll.BACKSTOP_TICKS; run++) {
            poll.run();
        }
        assertEquals(EntityStreamEvent.HOPPER_NONE, first.hopper());
        assertEquals(1, poll.cartWaitTimeouts());
        assertEquals(0, poll.hopperTimeouts());
        assertEquals(Level.WARNING, warnings.drain(CART_WAIT_GIVEN_UP).getLevel());
        first.closeCartWait(true);
        assertEquals(EntityStreamEvent.HOPPER_NONE, first.hopper(), "a wait closed after the give-up changes nothing");
        queue.append(cartWaiting(6, 1L, B, poll.runs()));
        for (int run = 1; run <= RemovalPoll.BACKSTOP_TICKS; run++) {
            poll.run();
        }
        assertEquals(2, poll.cartWaitTimeouts());
        assertEquals(0, poll.hopperTimeouts());
        assertEquals(Arrays.asList("5/1", "6/1"), records.keeps);
    }

    @Test
    void aGiveUpWithTheMarkerUnansweredCountsAsHopperCheck() {
        records.hold(5, 1L, Kind.ITEM, A);
        EntityStreamEvent removal = itemRemoval(5, 1L, A, ItemCounts.UNKNOWN, 1L, ACCEPTING);
        removal.openCartWait();
        queue.append(removal);
        RemovalPoll poll = poll();
        for (int run = 1; run <= RemovalPoll.BACKSTOP_TICKS; run++) {
            poll.run();
        }
        assertEquals(EntityStreamEvent.HOPPER_NONE, removal.hopper());
        assertEquals(1, poll.hopperTimeouts());
        assertEquals(0, poll.cartWaitTimeouts());
        warnings.drain(HOPPER_GIVEN_UP);
    }

    @Test
    void aStoppedListenerAndRunToEndCloseAnOpenWaitUncounted() {
        records.hold(5, 1L, Kind.ITEM, A);
        records.hold(6, 1L, Kind.ITEM, B);
        EntityStreamEvent stopped = itemRemoval(5, 1L, A, ItemCounts.UNKNOWN, 1L, () -> false);
        stopped.answerHopper(false);
        stopped.openCartWait();
        queue.append(stopped);
        RemovalPoll poll = poll();
        poll.run();
        assertEquals(1, poll.polled());
        stopped.closeCartWait(true);
        assertEquals(EntityStreamEvent.HOPPER_NONE, stopped.hopper());
        EntityStreamEvent atEnd = cartWaiting(6, 1L, B, poll.runs());
        queue.append(atEnd);
        poll.runToEnd();
        assertEquals(2, poll.polled());
        atEnd.closeCartWait(true);
        assertEquals(EntityStreamEvent.HOPPER_NONE, atEnd.hopper());
        assertEquals(0, poll.cartWaitTimeouts());
        assertEquals(0, poll.hopperTimeouts());
        assertEquals(Arrays.asList("5/1", "6/1"), records.keeps);
    }

    @Test
    void theRunCountCountsRunsOnly() {
        RemovalPoll poll = poll();
        assertEquals(0L, poll.runs());
        poll.run();
        poll.run();
        poll.runToEnd();
        assertEquals(2L, poll.runs());
    }

    @Test
    void aMarkerAnswerAtTheBackstopIsNoTimeout() {
        records.hold(5, 1L, Kind.ITEM, A);
        EntityStreamEvent[] removal = new EntityStreamEvent[1];
        int[] asked = { 0 };
        removal[0] = itemRemoval(5, 1L, A, ItemCounts.UNKNOWN, 1L, () -> {
            asked[0]++;
            if (asked[0] == RemovalPoll.BACKSTOP_TICKS) {
                removal[0].answerHopper(true);
            }
            return true;
        });
        queue.append(removal[0]);
        RemovalPoll poll = poll();
        for (int run = 1; run <= RemovalPoll.BACKSTOP_TICKS; run++) {
            poll.run();
        }
        assertEquals(EntityStreamEvent.HOPPER_AT, removal[0].hopper());
        assertEquals(0, poll.hopperTimeouts());
        assertEquals(1, poll.hopperDrops());
    }

    @Test
    void aThrowingOutcomeCostsOnlyItself() {
        IllegalStateException removeThrown = new IllegalStateException("remove");
        records.hold(5, 1L, Kind.ITEM, A);
        records.hold(6, 1L, Kind.ITEM, B);
        records.hold(7, 1L, Kind.ITEM, C);
        records.hold(8, 1L, Kind.ITEM, C);
        records.throwOnRemove(5, removeThrown);
        records.throwOnKept(7, new IllegalStateException("kept"));
        queue.append(answeredRemoval(5, 1L, A, 4, 1L, false));
        queue.append(answeredRemoval(6, 1L, B, 3, 1L, false));
        queue.append(rise(9, 7, 1L));
        queue.append(answeredRemoval(7, 1L, C, 2, 1L, false));
        queue.append(answeredRemoval(8, 1L, C, 1, 1L, false));
        RemovalPoll poll = poll();
        poll.run();
        assertEquals(1, poll.mergeDrops());
        assertFalse(records.holds(6));
        poll.runToEnd();
        assertEquals(2, poll.failed());
        assertEquals(Collections.singletonList("8/1"), records.keeps);
        assertSame(removeThrown, warnings.drain(FAILURE).getThrown());
    }

    private static EntityStreamEvent mobRemoval(int id, long spawnNumber, UUID uuid) {
        return EntityStreamEvent.removed(id, spawnNumber, uuid, false, false, EntityStreamEvent.HEALTH_UNKNOWN, false,
                false, false, null, 0L, null, 0L);
    }

    private static void listedMob(FakeRecords held, int id, UUID uuid) {
        held.hold(id, 1L, Kind.LIVING, uuid);
        held.answerMobFacts(id, StayPut.LISTED);
    }

    private void appendTime() {
        timeCount++;
        queue.append(EntityStreamEvent.timed(timeCount, gameTime));
        gameTime += 20L;
    }

    private static void run(RemovalPoll poll) {
        poll.setting(true);
        poll.player(0.0, 64.0, 0.0);
        poll.run();
    }

    private void stay(RemovalPoll poll) {
        queue.append(EntityStreamEvent.started());
        for (long passed = 0L; passed <= 1_800L; passed += 20L) {
            appendTime();
            run(poll);
        }
    }

    // Five packets 20 apart: the fifth is 100 past the last before the removal, so the mark falls due in its run.
    private void hold(RemovalPoll poll) {
        for (int run = 0; run < 5; run++) {
            appendTime();
            run(poll);
        }
    }

    private static void settle(RemovalPoll poll) {
        for (int run = 0; run < StayPut.SETTLE_RUNS; run++) {
            run(poll);
        }
    }

    @Test
    void aStayPutDropIsCountedAndRemembered() {
        listedMob(records, 5, A);
        RemovalPoll poll = poll();
        stay(poll);
        queue.append(mobRemoval(5, 1L, A));
        run(poll);
        assertTrue(records.holds(5));
        hold(poll);
        settle(poll);
        assertEquals(1, poll.stayPutDrops());
        assertEquals(0, poll.deathDrops());
        assertTrue(dropped.contains(A));
        assertFalse(records.holds(5));
        assertTrue(records.keeps.isEmpty());
        assertEquals(0, poll.failed());
    }

    @Test
    void aStayPutDropWhoseRemoveFailsIsNotCounted() {
        listedMob(records, 5, A);
        records.refuseRemove(5);
        RemovalPoll poll = poll();
        stay(poll);
        queue.append(mobRemoval(5, 1L, A));
        run(poll);
        hold(poll);
        settle(poll);
        assertEquals(1, Collections.frequency(records.calls, "remove 5/1"));
        assertEquals(0, poll.stayPutDrops());
        assertFalse(dropped.contains(A));
        assertFalse(records.calls.contains("holds " + A));
        assertTrue(records.keeps.isEmpty());
    }

    @Test
    void aStayPutOutcomeThatThrowsIsCountedAndTheRunGoesOn() {
        listedMob(records, 5, A);
        listedMob(records, 6, B);
        records.throwOnKept(5, new IllegalStateException("kept 5"));
        records.throwOnKept(6, new IllegalStateException("kept 6"));
        RemovalPoll poll = poll();
        stay(poll);
        queue.append(mobRemoval(5, 1L, A));
        queue.append(mobRemoval(6, 1L, B));
        run(poll);
        assertEquals(0, poll.failed());
        poll.setting(false);
        assertEquals(2, poll.failed());

        FakeRecords throwingRemoves = new FakeRecords();
        listedMob(throwingRemoves, 7, B);
        listedMob(throwingRemoves, 8, C);
        throwingRemoves.throwOnRemove(7, new IllegalStateException("remove 7"));
        throwingRemoves.throwOnRemove(8, new IllegalStateException("remove 8"));
        RemovalPoll second = new RemovalPoll(queue, throwingRemoves, dropped, true, () -> 0L);
        stay(second);
        queue.append(mobRemoval(7, 1L, B));
        queue.append(mobRemoval(8, 1L, C));
        run(second);
        hold(second);
        for (int run = 1; run < StayPut.SETTLE_RUNS; run++) {
            run(second);
        }
        assertEquals(0, second.failed());
        throwingRemoves.hold(9, 1L, Kind.LIVING, A);
        queue.append(death(9, 1L, A));
        second.setting(true);
        second.player(0.0, 64.0, 0.0);
        assertEquals(2, second.failed());
        second.run();
        assertEquals(1, second.deathDrops());
        assertEquals(2, second.failed());
        assertEquals(2, warnings.drainAll(FAILURE).size());
    }

    @Test
    void aMarkedMobIsNotKeptUntilItsMarkEnds() {
        listedMob(records, 5, A);
        RemovalPoll poll = poll();
        stay(poll);
        queue.append(mobRemoval(5, 1L, A));
        run(poll);
        run(poll);
        assertTrue(records.keeps.isEmpty());
        queue.append(EntityStreamEvent.restart());
        run(poll);
        assertEquals(Collections.singletonList("5/1"), records.keeps);
        hold(poll);
        settle(poll);
        poll.runToEnd();
        assertEquals(Collections.singletonList("5/1"), records.keeps);
        assertEquals(0, poll.stayPutDrops());
    }

    @Test
    void aRestartEventReachesTheRule() {
        listedMob(records, 5, A);
        listedMob(records, 6, B);
        RemovalPoll poll = poll();
        stay(poll);
        queue.append(mobRemoval(5, 1L, A));
        run(poll);
        assertTrue(records.keeps.isEmpty());
        queue.append(EntityStreamEvent.restart());
        queue.append(mobRemoval(6, 1L, B));
        run(poll);
        assertEquals(Arrays.asList("5/1", "6/1"), records.keeps);
        hold(poll);
        settle(poll);
        assertEquals(0, poll.stayPutDrops());
    }

    @Test
    void aProofWinsOverTheStayPutRule() {
        listedMob(records, 5, A);
        listedMob(records, 6, B);
        RemovalPoll poll = poll();
        stay(poll);
        queue.append(death(5, 1L, A));
        queue.append(mobRemoval(6, 1L, B));
        run(poll);
        assertEquals(1, poll.deathDrops());
        assertEquals(0, poll.stayPutDrops());
        hold(poll);
        settle(poll);
        assertEquals(1, Collections.frequency(records.calls, "remove 5/1"));
        assertEquals(1, poll.stayPutDrops());
        assertFalse(records.holds(6));
        assertTrue(records.keeps.isEmpty());
    }

    @Test
    void onlyLivingKindsAreOffered() {
        records.hold(5, 1L, Kind.ITEM, A);
        records.answerMobFacts(5, StayPut.LISTED);
        listedMob(records, 6, B);
        RemovalPoll poll = poll();
        stay(poll);
        queue.append(takenRemoval(5, 1L, A, false, false));
        queue.append(mobRemoval(6, 1L, B));
        run(poll);
        assertEquals(Collections.singletonList("5/1"), records.keeps);
        hold(poll);
        settle(poll);
        assertEquals(1, poll.stayPutDrops());
        assertTrue(records.holds(5));
        assertFalse(records.holds(6));
    }

    @Test
    void theSettingIsTakenBeforeTheRunsEvents() {
        listedMob(records, 5, A);
        listedMob(records, 6, B);
        RemovalPoll poll = poll();
        stay(poll);
        queue.append(mobRemoval(5, 1L, A));
        run(poll);
        assertTrue(records.keeps.isEmpty());
        poll.setting(false);
        assertEquals(Collections.singletonList("5/1"), records.keeps);
        poll.player(0.0, 64.0, 0.0);
        queue.append(mobRemoval(6, 1L, B));
        poll.run();
        assertEquals(Arrays.asList("5/1", "6/1"), records.keeps);
    }

    @Test
    void theReadIsTakenBeforeTheRunsEvents() {
        listedMob(records, 5, A);
        listedMob(records, 6, B);
        RemovalPoll poll = poll();
        stay(poll);
        queue.append(mobRemoval(5, 1L, A));
        run(poll);
        assertTrue(records.keeps.isEmpty());
        poll.setting(true);
        poll.noPlayer();
        assertEquals(Collections.singletonList("5/1"), records.keeps);
        queue.append(mobRemoval(6, 1L, B));
        poll.run();
        assertEquals(Arrays.asList("5/1", "6/1"), records.keeps);
    }

    @Test
    void runToEndDropsNothingByThisRule() {
        listedMob(records, 5, A);
        RemovalPoll poll = poll();
        stay(poll);
        queue.append(mobRemoval(5, 1L, A));
        run(poll);
        assertTrue(records.keeps.isEmpty());
        for (int packet = 0; packet < 40; packet++) {
            appendTime();
        }
        poll.runToEnd();
        assertEquals(0, poll.stayPutDrops());
        assertEquals(Collections.singletonList("5/1"), records.keeps);
        assertTrue(records.holds(5));
    }

    @Test
    void aDrainForgetsTheStayPutMark() {
        listedMob(records, 5, A);
        RemovalPoll poll = poll();
        stay(poll);
        queue.append(mobRemoval(5, 1L, A));
        run(poll);
        assertTrue(records.keeps.isEmpty());
        poll.drained(5, 1L);
        queue.append(EntityStreamEvent.restart());
        run(poll);
        poll.runToEnd();
        assertTrue(records.keeps.isEmpty());
        assertEquals(0, poll.stayPutDrops());
    }

    @Test
    void aSpawnEventReachesTheRule() {
        listedMob(records, 5, A);
        RemovalPoll poll = poll();
        stay(poll);
        queue.append(mobRemoval(5, 1L, A));
        run(poll);
        assertTrue(records.keeps.isEmpty());
        queue.append(EntityStreamEvent.spawned(5, 2L, A));
        run(poll);
        assertEquals(Collections.singletonList("5/1"), records.keeps);
        hold(poll);
        settle(poll);
        assertEquals(0, poll.stayPutDrops());
    }

    @Test
    void aHiddenEventReachesTheRule() {
        listedMob(records, 5, A);
        listedMob(records, 6, B);
        RemovalPoll poll = poll();
        stay(poll);
        queue.append(EntityStreamEvent.hidden(A));
        queue.append(EntityStreamEvent.spawned(5, 1L, A));
        queue.append(mobRemoval(5, 1L, A));
        queue.append(mobRemoval(6, 1L, B));
        run(poll);
        assertEquals(Collections.singletonList("5/1"), records.keeps);
    }

    @Test
    void theRidingAnswerReachesTheRule() {
        listedMob(records, 5, A);
        listedMob(records, 6, B);
        RemovalPoll poll = poll();
        stay(poll);
        queue.append(EntityStreamEvent.removed(5, 1L, A, false, false, EntityStreamEvent.HEALTH_UNKNOWN, false, false,
                true, null, 0L, null, 0L));
        queue.append(mobRemoval(6, 1L, B));
        run(poll);
        assertEquals(Collections.singletonList("5/1"), records.keeps);
    }

    @Test
    void aTimedEventFeedsBothClocks() {
        records.hold(5, 1L, Kind.ITEM, A);
        listedMob(records, 6, B);
        RemovalPoll poll = poll();
        stay(poll);
        long last = gameTime - 20L;
        queue.append(answeredRemoval(5, 1L, A, 4, timeCount, false));
        queue.append(mobRemoval(6, 1L, B));
        run(poll);
        assertTrue(records.keeps.isEmpty());
        queue.append(EntityStreamEvent.timed(timeCount + 1L, last + 50L));
        queue.append(EntityStreamEvent.timed(timeCount + 2L, last + 100L));
        run(poll);
        assertEquals(Collections.singletonList("5/1"), records.keeps);
        for (int run = 1; run < StayPut.SETTLE_RUNS; run++) {
            run(poll);
        }
        assertEquals(0, poll.stayPutDrops());
        run(poll);
        assertEquals(1, poll.stayPutDrops());
        assertFalse(records.holds(6));
    }

    private static final class FakeRecords implements RemovalPoll.Records {
        private final Map<Integer, Long> spawnNumbers = new HashMap<>();
        private final Map<Integer, Kind> kinds = new HashMap<>();
        private final Map<Integer, UUID> uuids = new HashMap<>();
        private final Map<Integer, Throwable> kindThrows = new HashMap<>();
        private final Map<Integer, Throwable> removeThrows = new HashMap<>();
        private final Map<Integer, Throwable> restoreThrows = new HashMap<>();
        private final Map<Integer, Throwable> keptThrows = new HashMap<>();
        private final Set<Integer> refusedRemoves = new HashSet<>();
        private final Deque<Boolean> restoreAnswers = new ArrayDeque<>();
        private final Map<Integer, Integer> mobFacts = new HashMap<>();
        final List<String> calls = new ArrayList<>();
        final List<String> keeps = new ArrayList<>();
        final List<String> restores = new ArrayList<>();

        void hold(int id, long spawnNumber, Kind kind, UUID uuid) {
            spawnNumbers.put(id, spawnNumber);
            kinds.put(id, kind);
            uuids.put(id, uuid);
        }

        boolean holds(int id) {
            return spawnNumbers.containsKey(id);
        }

        boolean holds(int id, long spawnNumber) {
            Long held = spawnNumbers.get(id);
            return held != null && held == spawnNumber;
        }

        void throwOn(int id, Throwable thrown) {
            kindThrows.put(id, thrown);
        }

        void throwOnRemove(int id, Throwable thrown) {
            removeThrows.put(id, thrown);
        }

        void refuseRemove(int id) {
            refusedRemoves.add(id);
        }

        void throwOnKept(int id, Throwable thrown) {
            keptThrows.put(id, thrown);
        }

        void throwOnRestore(int id, Throwable thrown) {
            restoreThrows.put(id, thrown);
        }

        void answerMobFacts(int id, int facts) {
            mobFacts.put(id, facts);
        }

        void answerRestores(boolean... answers) {
            for (boolean answer : answers) {
                restoreAnswers.add(answer);
            }
        }

        @Override
        public int mobFacts(int id, long spawnNumber) {
            Integer facts = mobFacts.get(id);
            return facts != null && holds(id, spawnNumber) ? facts : 0;
        }

        @Override
        public Kind kindOf(int id, long spawnNumber) {
            calls.add("kindOf " + id + "/" + spawnNumber);
            rethrow(kindThrows.get(id));
            return holds(id, spawnNumber) ? kinds.get(id) : Kind.OTHER;
        }

        @Override
        public boolean remove(int id, long spawnNumber) {
            calls.add("remove " + id + "/" + spawnNumber);
            rethrow(removeThrows.get(id));
            if (refusedRemoves.contains(id) || !holds(id, spawnNumber)) {
                return false;
            }
            spawnNumbers.remove(id);
            kinds.remove(id);
            uuids.remove(id);
            return true;
        }

        @Override
        public boolean holdsUuid(UUID uuid) {
            calls.add("holds " + uuid);
            return uuids.containsValue(uuid);
        }

        @Override
        public void kept(int id, long spawnNumber) {
            rethrow(keptThrows.get(id));
            keeps.add(id + "/" + spawnNumber);
        }

        @Override
        public boolean restore(int id, long spawnNumber, Object key, int count) {
            restores.add(id + "/" + spawnNumber + " " + key + " " + count);
            rethrow(restoreThrows.get(id));
            Boolean answer = restoreAnswers.poll();
            return answer == null || answer;
        }

        private static void rethrow(@Nullable Throwable thrown) {
            if (thrown instanceof RuntimeException) {
                throw (RuntimeException) thrown;
            }
            if (thrown instanceof Error) {
                throw (Error) thrown;
            }
        }
    }
}
