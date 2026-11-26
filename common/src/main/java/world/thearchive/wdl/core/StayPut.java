// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * The stay-put rule: once the player has stayed in one place, a removed entity of a listed kind that carries no keep
 * sign is marked, and a mark is carried out, dropping the record, unless something takes it off first.
 *
 * <p>A poll run begins with exactly one read: {@link #player} with the place the player is followed at, or
 * {@link #noPlayer} when there is no player to follow. The rule is off while the setting is off, while the start read
 * is not adopted ({@link #started}) or while the place is not known; a reason that begins while none held takes every
 * mark off, and the end of any reason is a restart, with the anchor at the place when it is known. A restart
 * ({@link #restart}, a time packet whose game time is below the last one's or more than
 * {@link CountedGameTime#JUMP_TICKS} past it, a place more than {@link #RADIUS} blocks from the anchor in a straight
 * line with height, which also moves the anchor there) clears the timer, takes every mark off and forgets the hidden
 * UUIDs. The place, the clock, the hidden UUIDs and the signs are followed whether the rule is on or off. The player
 * has stayed while the rule is on and the last time packet is at least {@link #WAIT_TICKS} past the first one since the
 * last restart; with no time packet nothing is marked.
 *
 * <p>A removal is marked when the player has stayed, its facts carry {@link #LISTED} and not {@link #KEEP_SIGN}, it was
 * not riding and its UUID carries no sign. A mark falls due at the first time packet at least {@link #HOLD_TICKS} past
 * the last one before its removal, and is carried out ({@link Outcomes#drop}) by the read of the poll run
 * {@link #SETTLE_RUNS} runs after the one in which it fell due, after that read took effect. A mark is taken off
 * ({@link Outcomes#unused}) by a restart, by the rule going off, by a showing of its UUID and by {@link #close}, and
 * forgotten with nothing reported by {@link #forget}.
 *
 * <p>A removal of a listed kind without {@link #NO_RETURN_SIGN}, and {@link #hidden}, note the UUID as hidden; a
 * showing of a noted UUID gives it the sign, which no restart takes away. The hidden UUIDs and the signs each hold at
 * most {@link #CAPACITY}, forgetting the oldest beyond it. The rule is read and written on one thread, and each mark is
 * taken out before its outcome is reported.
 */
public final class StayPut {
    static final double RADIUS = 8.0;
    static final long WAIT_TICKS = 1800L;
    static final long HOLD_TICKS = 100L;
    static final int SETTLE_RUNS = 20;
    static final int CAPACITY = 100_000;
    public static final int LISTED = 1;
    public static final int KEEP_SIGN = 2;
    public static final int NO_RETURN_SIGN = 4;

    private static final long NOT_DUE = -1L;

    /** What happens to a mark when it leaves. */
    interface Outcomes {
        /** The mark of {@code id} at {@code spawnNumber} is carried out: the record is dropped. */
        void drop(int id, long spawnNumber, UUID uuid);

        /** The mark of {@code id} at {@code spawnNumber} was taken off: the removal is a keep. */
        void unused(int id, long spawnNumber);
    }

    private final Outcomes outcomes;
    private final Deque<Mark> marks = new ArrayDeque<>();
    private final BoundedUuids hiddenUuids;
    private final BoundedUuids signs;
    private boolean settingOn;
    private boolean adopted;
    private boolean placeKnown;
    private double placeX;
    private double placeY;
    private double placeZ;
    private double anchorX;
    private double anchorY;
    private double anchorZ;
    private boolean timeSeen;
    private long lastTime;
    private boolean timerStarted;
    private long timerFirst;
    // Only reads of a player are counted: a run with none takes every mark off, so no mark lives across one.
    private long runs;

    StayPut(Outcomes outcomes) {
        this(outcomes, CAPACITY);
    }

    StayPut(Outcomes outcomes, int capacity) {
        this.outcomes = outcomes;
        hiddenUuids = new BoundedUuids(capacity);
        signs = new BoundedUuids(capacity);
    }

    void setting(boolean on) {
        if (on == settingOn) {
            return;
        }
        settingOn = on;
        if (on) {
            restartAtPlace();
        } else {
            takeOffMarks();
        }
    }

    void player(double x, double y, double z) {
        runs++;
        boolean wasKnown = placeKnown;
        placeX = x;
        placeY = y;
        placeZ = z;
        placeKnown = true;
        if (!wasKnown || outsideAnchor()) {
            restartAtPlace();
        }
        Iterator<Mark> pending = marks.iterator();
        while (pending.hasNext()) {
            Mark mark = pending.next();
            if (mark.dueRun != NOT_DUE && runs - mark.dueRun >= SETTLE_RUNS) {
                pending.remove();
                outcomes.drop(mark.id, mark.spawnNumber, mark.uuid);
            }
        }
    }

    void noPlayer() {
        placeKnown = false;
        takeOffMarks();
    }

    void started() {
        adopted = true;
        restartAtPlace();
    }

    void restart() {
        startOver();
    }

    void clock(long gameTime) {
        if (timeSeen && (gameTime < lastTime || gameTime - lastTime > CountedGameTime.JUMP_TICKS)) {
            startOver();
        }
        timeSeen = true;
        lastTime = gameTime;
        if (!timerStarted) {
            timerStarted = true;
            timerFirst = gameTime;
        }
        for (Mark mark : marks) {
            if (mark.dueRun == NOT_DUE && gameTime - mark.gameTime >= HOLD_TICKS) {
                mark.dueRun = runs;
            }
        }
    }

    /** Whether the removal was marked, which leaves it open until the mark leaves. */
    boolean removed(int id, long spawnNumber, UUID uuid, int mobFacts, boolean riding) {
        if ((mobFacts & (LISTED | NO_RETURN_SIGN)) == LISTED) {
            hiddenUuids.add(uuid);
        }
        if (!stayed() || (mobFacts & (LISTED | KEEP_SIGN)) != LISTED || riding || signs.contains(uuid)) {
            return false;
        }
        marks.addLast(new Mark(id, spawnNumber, uuid, lastTime));
        return true;
    }

    void hidden(UUID uuid) {
        hiddenUuids.add(uuid);
    }

    void spawned(UUID uuid) {
        Iterator<Mark> pending = marks.iterator();
        while (pending.hasNext()) {
            Mark mark = pending.next();
            if (mark.uuid.equals(uuid)) {
                pending.remove();
                outcomes.unused(mark.id, mark.spawnNumber);
            }
        }
        if (hiddenUuids.remove(uuid)) {
            signs.add(uuid);
        }
    }

    void forget(int id, long spawnNumber) {
        marks.removeIf(mark -> mark.id == id && mark.spawnNumber == spawnNumber);
    }

    void close() {
        takeOffMarks();
    }

    private boolean stayed() {
        return settingOn && adopted && placeKnown && timerStarted && lastTime - timerFirst >= WAIT_TICKS;
    }

    private boolean outsideAnchor() {
        double dx = placeX - anchorX;
        double dy = placeY - anchorY;
        double dz = placeZ - anchorZ;
        return dx * dx + dy * dy + dz * dz > RADIUS * RADIUS;
    }

    private void restartAtPlace() {
        if (placeKnown) {
            anchorX = placeX;
            anchorY = placeY;
            anchorZ = placeZ;
        }
        startOver();
    }

    private void startOver() {
        timerStarted = false;
        takeOffMarks();
        hiddenUuids.clear();
    }

    private void takeOffMarks() {
        Mark mark;
        while ((mark = marks.pollFirst()) != null) {
            outcomes.unused(mark.id, mark.spawnNumber);
        }
    }

    private static final class Mark {
        final int id;
        final long spawnNumber;
        final UUID uuid;
        final long gameTime;
        long dueRun = NOT_DUE;

        Mark(int id, long spawnNumber, UUID uuid, long gameTime) {
            this.id = id;
            this.spawnNumber = spawnNumber;
            this.uuid = uuid;
            this.gameTime = gameTime;
        }
    }

    private static final class BoundedUuids {
        private final int capacity;
        private final Set<UUID> entries = new LinkedHashSet<>();

        BoundedUuids(int capacity) {
            this.capacity = capacity;
        }

        void add(UUID uuid) {
            if (entries.add(uuid) && entries.size() > capacity) {
                Iterator<UUID> oldest = entries.iterator();
                oldest.next();
                oldest.remove();
            }
        }

        boolean remove(UUID uuid) {
            return entries.remove(uuid);
        }

        boolean contains(UUID uuid) {
            return entries.contains(uuid);
        }

        void clear() {
            entries.clear();
        }
    }
}
