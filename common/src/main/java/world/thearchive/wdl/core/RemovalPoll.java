// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Applies the queued stream events to the held records in queue order, dropping a record only when the rules judge its
 * removal a drop and its remove succeeds, and reporting every removal judged a keep through {@link Records#kept};
 * {@link #run()} never throws, counting each failure and logging the first.
 *
 * <p>A keep is reported only when no rule can still drop that removal, so a removal that a rule can decide only later
 * is reported as a keep only once that rule has decided.
 */
public final class RemovalPoll {
    private static final Logger LOGGER = Logger.getLogger(RemovalPoll.class.getName());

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
    }

    private final EntityStreamQueue queue;
    private final Records records;
    private final DroppedEntities dropped;
    private final boolean pickupRules;
    private final LongSupplier nanoClock;
    private long polled;
    private long deathDrops;
    private long projectileDrops;
    private long pickupDrops;
    private long latePickupDrops;
    private long failed;
    private long nanos;

    public RemovalPoll(EntityStreamQueue queue, Records records, DroppedEntities dropped, boolean pickupRules,
            LongSupplier nanoClock) {
        this.queue = queue;
        this.records = records;
        this.dropped = dropped;
        this.pickupRules = pickupRules;
        this.nanoClock = nanoClock;
    }

    public void run() {
        try {
            long start = nanoClock.getAsLong();
            EntityStreamEvent event;
            while ((event = queue.poll()) != null) {
                polled++;
                try {
                    apply(event);
                } catch (Throwable e) {
                    fail(e);
                }
            }
            nanos += nanoClock.getAsLong() - start;
        } catch (Throwable e) {
            fail(e);
        }
    }

    private void apply(EntityStreamEvent event) {
        UUID uuid = event.uuid();
        if (event.type() == EntityStreamEvent.Type.SPAWNED) {
            dropped.remove(uuid);
            return;
        }
        RemovalRules.Verdict verdict = RemovalRules.decide(records.kindOf(event.id(), event.spawnNumber()), event,
                pickupRules);
        if (verdict == RemovalRules.Verdict.KEEP) {
            records.kept(event.id(), event.spawnNumber());
            return;
        }
        if (!records.remove(event.id(), event.spawnNumber())) {
            return;
        }
        if (verdict == RemovalRules.Verdict.DEATH) {
            deathDrops++;
        } else if (verdict == RemovalRules.Verdict.PROJECTILE_END) {
            projectileDrops++;
        } else if (verdict == RemovalRules.Verdict.PICKUP) {
            pickupDrops++;
        } else {
            latePickupDrops++;
        }
        if (!records.holdsUuid(uuid)) {
            dropped.add(uuid);
        }
        LOGGER.log(Level.FINE, "dropped entity {0}: {1}", new Object[] { uuid, verdict });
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

    public long failed() {
        return failed;
    }

    public long nanos() {
        return nanos;
    }
}
