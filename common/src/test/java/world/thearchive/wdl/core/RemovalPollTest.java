// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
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

    @RegisterExtension
    final JulCapture warnings = JulCapture.of(RemovalPoll.class);

    private final EntityStreamQueue queue = new EntityStreamQueue();
    private final FakeRecords records = new FakeRecords();
    private final DroppedEntities dropped = new DroppedEntities();

    private static EntityStreamEvent death(int id, long spawnNumber, UUID uuid) {
        return EntityStreamEvent.removed(id, spawnNumber, uuid, true, false, 0.0f, false, false);
    }

    private static EntityStreamEvent takenRemoval(int id, long spawnNumber, UUID uuid, boolean rightBefore,
            boolean late) {
        return EntityStreamEvent.removed(id, spawnNumber, uuid, false, false, EntityStreamEvent.HEALTH_UNKNOWN,
                rightBefore, late);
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
        queue.append(EntityStreamEvent.removed(6, 2L, B, true, false, EntityStreamEvent.HEALTH_UNKNOWN, false, false));
        RemovalPoll poll = poll();
        poll.run();
        assertEquals(1, poll.projectileDrops());
        assertEquals(0, poll.deathDrops());
        assertTrue(dropped.contains(B));
    }

    @Test
    void aKeptRemovalTouchesNothing() {
        records.hold(5, 1L, Kind.LIVING, A);
        queue.append(EntityStreamEvent.removed(5, 1L, A, false, false, 0.0f, false, false));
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
        queue.append(EntityStreamEvent.removed(7, 3L, A, true, false, 5.0f, false, false));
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

    private static final class FakeRecords implements RemovalPoll.Records {
        private final Map<Integer, Long> spawnNumbers = new HashMap<>();
        private final Map<Integer, Kind> kinds = new HashMap<>();
        private final Map<Integer, UUID> uuids = new HashMap<>();
        private final Map<Integer, Throwable> kindThrows = new HashMap<>();
        private final Map<Integer, Throwable> removeThrows = new HashMap<>();
        private final Set<Integer> refusedRemoves = new HashSet<>();
        final List<String> calls = new ArrayList<>();
        final List<String> keeps = new ArrayList<>();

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
            keeps.add(id + "/" + spawnNumber);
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
