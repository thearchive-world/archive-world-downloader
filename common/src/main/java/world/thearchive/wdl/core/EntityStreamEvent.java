// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import java.util.UUID;

/**
 * A spawn or removal the stream showed for one record, which its spawn number identifies (a number the stream's holder
 * gives each record it creates, never shared by two records for the same id); the end signal says the server announced
 * that the entity ended, the burst signal that it burst, and a spawn carries neither and {@link #HEALTH_UNKNOWN}.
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

    private EntityStreamEvent(Type type, int id, long spawnNumber, UUID uuid, boolean endSignal, boolean burstSignal,
            float health) {
        this.type = type;
        this.id = id;
        this.spawnNumber = spawnNumber;
        this.uuid = uuid;
        this.endSignal = endSignal;
        this.burstSignal = burstSignal;
        this.health = health;
    }

    public static EntityStreamEvent spawned(int id, long spawnNumber, UUID uuid) {
        return new EntityStreamEvent(Type.SPAWNED, id, spawnNumber, uuid, false, false, HEALTH_UNKNOWN);
    }

    public static EntityStreamEvent removed(int id, long spawnNumber, UUID uuid, boolean endSignal,
            boolean burstSignal, float health) {
        return new EntityStreamEvent(Type.REMOVED, id, spawnNumber, uuid, endSignal, burstSignal, health);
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
}
