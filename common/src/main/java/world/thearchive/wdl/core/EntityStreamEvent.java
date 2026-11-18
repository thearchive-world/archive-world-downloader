// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import java.util.UUID;

/**
 * A spawn or removal the stream showed for one record, which its spawn number identifies (a number the stream's holder
 * gives each record it creates, never shared by two records for the same id); the end signal says the server announced
 * that the entity ended, the burst signal that it burst, and a spawn carries neither and {@link #HEALTH_UNKNOWN}.
 *
 * <p>A removal also carries two take signs. Taken right before says the packet before the removal was a player's take
 * naming the entity, with nothing between but packets that set one slot or every slot of any container, the
 * downloader's inventory included, or the cursor item; taken late says a player's take marked the record and the mark
 * is still live ({@link CountedGameTime#live}). A spawn carries neither.
 */
public final class EntityStreamEvent {
    enum Type {
        SPAWNED, REMOVED
    }

    public static final float HEALTH_UNKNOWN = Float.NaN;

    private final Type type;
    private final int id;
    private final long spawnNumber;
    private final UUID uuid;
    private final boolean endSignal;
    private final boolean burstSignal;
    private final float health;
    private final boolean takenRightBefore;
    private final boolean takenLate;

    private EntityStreamEvent(Type type, int id, long spawnNumber, UUID uuid, boolean endSignal, boolean burstSignal,
            float health, boolean takenRightBefore, boolean takenLate) {
        this.type = type;
        this.id = id;
        this.spawnNumber = spawnNumber;
        this.uuid = uuid;
        this.endSignal = endSignal;
        this.burstSignal = burstSignal;
        this.health = health;
        this.takenRightBefore = takenRightBefore;
        this.takenLate = takenLate;
    }

    public static EntityStreamEvent spawned(int id, long spawnNumber, UUID uuid) {
        return new EntityStreamEvent(Type.SPAWNED, id, spawnNumber, uuid, false, false, HEALTH_UNKNOWN, false, false);
    }

    public static EntityStreamEvent removed(int id, long spawnNumber, UUID uuid, boolean endSignal,
            boolean burstSignal, float health, boolean takenRightBefore, boolean takenLate) {
        return new EntityStreamEvent(Type.REMOVED, id, spawnNumber, uuid, endSignal, burstSignal, health,
                takenRightBefore, takenLate);
    }

    Type type() {
        return type;
    }

    int id() {
        return id;
    }

    long spawnNumber() {
        return spawnNumber;
    }

    UUID uuid() {
        return uuid;
    }

    boolean endSignal() {
        return endSignal;
    }

    boolean burstSignal() {
        return burstSignal;
    }

    float health() {
        return health;
    }

    boolean takenRightBefore() {
        return takenRightBefore;
    }

    boolean takenLate() {
        return takenLate;
    }
}
