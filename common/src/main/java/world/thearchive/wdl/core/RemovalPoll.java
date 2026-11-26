// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Applies the queued stream events to the held records in queue order, dropping a record only when the rules judge its
 * removal a drop and its remove succeeds, and reporting every removal judged a keep through {@link Records#kept};
 * {@link #run()} and {@link #runToEnd()} never throw, counting each failure and logging the first.
 *
 * <p>A keep is reported only when no rule can still drop that removal, so a removal that a rule can decide only later
 * is reported as a keep only once that rule has decided. The merge rule is such a rule: a removed item whose facts
 * carry a key and a known count stays a candidate in {@link ItemMarks} while its mark is live, and is reported as a
 * keep when its mark ends without a rise absorbing it, unless a drain or a newer record of its id takes it out first.
 *
 * <p>The stay-put rule ({@link StayPut}) is such a rule too: a living removal that no other rule dropped and that the
 * rule marks stays open while its mark is pending, and is reported as a keep when the mark is taken off; only
 * {@link #player} carries a mark out, and {@link #runToEnd()} keeps every mark still open. Before each {@link #run()}
 * the rule takes its setting, then exactly one read, {@link #player} or {@link #noPlayer}; these never throw, counting
 * each failure.
 *
 * <p>{@link #run()} stops at an item removal whose hopper verdict is still pending and leaves it at the head of the
 * queue, so later events wait for it. It gives the removal up ({@link EntityStreamEvent#giveUp()}) when its listener no
 * longer accepts packets, or once {@link #BACKSTOP_TICKS} runs have passed since the run count it was built at. A
 * give-up at the backstop that judges "no hopper" is counted, as a hopper check when the hopper answer never came and
 * else as a cart wait, and the first of each is logged. A removal of a record closes the restore window its emptying
 * opened, whatever the verdict. {@link #runToEnd()} gives up every pending removal uncounted, applies every event and
 * then closes the marks, reporting every candidate still open as a keep and ending every restore window. The run count
 * may be read on any thread.
 */
public final class RemovalPoll {
    static final int BACKSTOP_TICKS = 100;

    private static final Logger LOGGER = Logger.getLogger(RemovalPoll.class.getName());
    private static final String MERGE = "MERGE";
    private static final String STAY_PUT = "STAY_PUT";

    /** The held records, each named by its id and the spawn number it was created with. */
    public interface Records {
        /** The kind of the record held under {@code id} with {@code spawnNumber}, or {@code OTHER} when none is. */
        RemovalRules.Kind kindOf(int id, long spawnNumber);

        /** Removes the record held under {@code id} only if it has {@code spawnNumber}, and says whether it did. */
        boolean remove(int id, long spawnNumber);

        /** Whether any held record carries {@code uuid}. */
        boolean holdsUuid(UUID uuid);

        /**
         * The removal of {@code id} at {@code spawnNumber} was judged a keep, whether or not a record is held under
         * that pair.
         */
        void kept(int id, long spawnNumber);

        /**
         * Writes the record held under {@code id} with {@code spawnNumber} from the stack {@code key} names at
         * {@code count}, only over a stack the client emptied, and says whether it wrote.
         */
        boolean restore(int id, long spawnNumber, Object key, int count);

        /**
         * The {@link StayPut} facts of the record held under {@code id} with {@code spawnNumber}: its bits
         * {@link StayPut#LISTED}, {@link StayPut#KEEP_SIGN} and {@link StayPut#NO_RETURN_SIGN}, or 0 when no record is.
         */
        int mobFacts(int id, long spawnNumber);
    }

    private final EntityStreamQueue queue;
    private final Records records;
    private final DroppedEntities dropped;
    private final boolean pickupRules;
    private final LongSupplier nanoClock;
    private final ItemMarks marks;
    private final StayPut stayPut;
    private volatile long runs;
    private long polled;
    private long deathDrops;
    private long projectileDrops;
    private long pickupDrops;
    private long latePickupDrops;
    private long hopperDrops;
    private long mergeDrops;
    private long stayPutDrops;
    private long hopperTimeouts;
    private long cartWaitTimeouts;
    private long restored;
    private long failed;
    private long nanos;

    public RemovalPoll(EntityStreamQueue queue, Records records, DroppedEntities dropped, boolean pickupRules,
            LongSupplier nanoClock) {
        this.queue = queue;
        this.records = records;
        this.dropped = dropped;
        this.pickupRules = pickupRules;
        this.nanoClock = nanoClock;
        MarkOutcomes outcomes = new MarkOutcomes();
        this.marks = new ItemMarks(outcomes);
        this.stayPut = new StayPut(outcomes);
    }

    public void setting(boolean cleanUpMobs) {
        guarded(() -> stayPut.setting(cleanUpMobs));
    }

    public void player(double x, double y, double z) {
        guarded(() -> stayPut.player(x, y, z));
    }

    public void noPlayer() {
        guarded(stayPut::noPlayer);
    }

    public void run() {
        runs++;
        poll(false);
    }

    public void runToEnd() {
        poll(true);
    }

    /** A drain took the record held under {@code id} with {@code spawnNumber}, so no mark of it is reported. */
    public void drained(int id, long spawnNumber) {
        marks.forget(id, spawnNumber);
        stayPut.forget(id, spawnNumber);
    }

    private void poll(boolean toEnd) {
        guarded(() -> {
            long start = nanoClock.getAsLong();
            EntityStreamEvent event;
            while ((event = queue.peek()) != null) {
                if (event.hopper() == EntityStreamEvent.HOPPER_PENDING && !answerWait(event, toEnd)) {
                    break;
                }
                queue.poll();
                polled++;
                try {
                    apply(event);
                } catch (Throwable e) {
                    fail(e);
                }
            }
            if (toEnd) {
                marks.close();
                stayPut.close();
            }
            nanos += nanoClock.getAsLong() - start;
        });
    }

    private void guarded(Runnable step) {
        try {
            step.run();
        } catch (Throwable e) {
            fail(e);
        }
    }

    private boolean answerWait(EntityStreamEvent event, boolean toEnd) {
        if (toEnd || !accepting(event)) {
            event.giveUp();
            return true;
        }
        if (runs - event.builtAt() < BACKSTOP_TICKS) {
            return false;
        }
        if (event.giveUp() != EntityStreamEvent.HOPPER_NONE) {
            return true;
        }
        if (!event.markerAnswered()) {
            hopperTimeouts++;
            if (hopperTimeouts == 1) {
                LOGGER.log(Level.WARNING, "hopper check given up after {0} client ticks, judged no hopper; later ones"
                        + " are only counted", BACKSTOP_TICKS);
            }
        } else {
            cartWaitTimeouts++;
            if (cartWaitTimeouts == 1) {
                LOGGER.log(Level.WARNING, "cart wait given up after {0} client ticks, judged no hopper; later ones are"
                        + " only counted", BACKSTOP_TICKS);
            }
        }
        return true;
    }

    private boolean accepting(EntityStreamEvent event) {
        BooleanSupplier accepting = event.accepting();
        if (accepting == null) {
            return false;
        }
        try {
            return accepting.getAsBoolean();
        } catch (Throwable e) {
            fail(e);
            return false;
        }
    }

    private void apply(EntityStreamEvent event) {
        switch (event.type()) {
            case SPAWNED:
                dropped.remove(event.uuid());
                marks.forget(event.id(), event.spawnNumber());
                stayPut.spawned(event.uuid());
                return;
            case ROSE:
                marks.rose(event.id(), factsOf(event), event.previousCount(), event.timeCount());
                return;
            case EMPTIED:
                marks.emptied(event.id(), event.spawnNumber(), factsOf(event), event.timeCount());
                return;
            case TIMED:
                marks.time(event.timeCount());
                stayPut.clock(event.gameTime());
                return;
            case RESTART:
                stayPut.restart();
                return;
            case STARTED:
                stayPut.started();
                return;
            case HIDDEN:
                stayPut.hidden(event.uuid());
                return;
            default:
                applyRemoval(event);
        }
    }

    private static ItemFacts factsOf(EntityStreamEvent event) {
        return Objects.requireNonNull(event.facts(), "a rise and an emptying carry facts");
    }

    private void applyRemoval(EntityStreamEvent event) {
        int id = event.id();
        long spawnNumber = event.spawnNumber();
        marks.forget(id, spawnNumber);
        RemovalRules.Kind kind = records.kindOf(id, spawnNumber);
        RemovalRules.Verdict verdict = RemovalRules.decide(kind, event, pickupRules);
        ItemFacts facts = event.facts();
        if (verdict == RemovalRules.Verdict.KEEP) {
            if (kind == RemovalRules.Kind.ITEM && facts != null) {
                marks.removed(id, spawnNumber, event.uuid(), facts, event.timeCount());
                if (ItemMarks.markKey(facts) != null) {
                    return;
                }
            } else if (kind == RemovalRules.Kind.LIVING && markedByStayPut(event)) {
                return;
            }
            records.kept(id, spawnNumber);
            return;
        }
        if (!records.remove(id, spawnNumber)) {
            return;
        }
        if (verdict == RemovalRules.Verdict.DEATH) {
            deathDrops++;
        } else if (verdict == RemovalRules.Verdict.PROJECTILE_END) {
            projectileDrops++;
        } else if (verdict == RemovalRules.Verdict.PICKUP) {
            pickupDrops++;
        } else if (verdict == RemovalRules.Verdict.LATE_PICKUP) {
            latePickupDrops++;
        } else {
            hopperDrops++;
            if (facts != null) {
                marks.hopperTook(facts, event.timeCount());
            }
        }
        remember(event.uuid(), verdict);
    }

    private boolean markedByStayPut(EntityStreamEvent event) {
        int id = event.id();
        long spawnNumber = event.spawnNumber();
        return stayPut.removed(id, spawnNumber, event.uuid(), records.mobFacts(id, spawnNumber), event.riding());
    }

    private void remember(UUID uuid, Object rule) {
        if (!records.holdsUuid(uuid)) {
            dropped.add(uuid);
        }
        LOGGER.log(Level.FINE, "dropped entity {0}: {1}", new Object[] { uuid, rule });
    }

    private void fail(Throwable failure) {
        failed++;
        if (failed == 1) {
            LOGGER.log(Level.WARNING, "entity removal poll failed; later failures are only counted", failure);
        }
    }

    public long polled() {
        return polled;
    }

    public long deathDrops() {
        return deathDrops;
    }

    public long projectileDrops() {
        return projectileDrops;
    }

    public long pickupDrops() {
        return pickupDrops;
    }

    public long latePickupDrops() {
        return latePickupDrops;
    }

    public long hopperDrops() {
        return hopperDrops;
    }

    public long mergeDrops() {
        return mergeDrops;
    }

    public long stayPutDrops() {
        return stayPutDrops;
    }

    public long hopperTimeouts() {
        return hopperTimeouts;
    }

    public long cartWaitTimeouts() {
        return cartWaitTimeouts;
    }

    public long runs() {
        return runs;
    }

    public long restored() {
        return restored;
    }

    public long failed() {
        return failed;
    }

    public long nanos() {
        return nanos;
    }

    /** Each outcome runs in its own catch, so one that throws costs only itself. */
    private final class MarkOutcomes implements ItemMarks.Outcomes, StayPut.Outcomes {
        @Override
        public void absorbed(int id, long spawnNumber, UUID uuid) {
            try {
                if (records.remove(id, spawnNumber)) {
                    mergeDrops++;
                    remember(uuid, MERGE);
                }
            } catch (Throwable e) {
                fail(e);
            }
        }

        @Override
        public void drop(int id, long spawnNumber, UUID uuid) {
            try {
                if (records.remove(id, spawnNumber)) {
                    stayPutDrops++;
                    remember(uuid, STAY_PUT);
                }
            } catch (Throwable e) {
                fail(e);
            }
        }

        @Override
        public void unused(int id, long spawnNumber) {
            try {
                records.kept(id, spawnNumber);
            } catch (Throwable e) {
                fail(e);
            }
        }

        @Override
        public void restore(int id, long spawnNumber, Object key, int count) {
            try {
                if (records.restore(id, spawnNumber, key, count)) {
                    restored++;
                }
            } catch (Throwable e) {
                fail(e);
            }
        }
    }
}
