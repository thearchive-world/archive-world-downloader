// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import world.thearchive.wdl.core.DroppedEntities;
import world.thearchive.wdl.core.EntityStreamEvent;
import world.thearchive.wdl.core.EntityStreamQueue;
import world.thearchive.wdl.core.RemovalPoll;
import world.thearchive.wdl.core.RemovalRules;

/**
 * A removal alone evicts nothing: it does not tell death from unload, and evicting on it would defeat holding entities
 * independent of unload. A removal takes a record out early only when {@link #removalPoll} judged it a drop by
 * {@link RemovalRules}. Stale state is otherwise superseded: a fresh {@link #spawn} for a reused id replaces the prior
 * entity wholesale (a new identity, all post-spawn state cleared, its end and burst marks with it).
 *
 * <p>A chunk key is dimension-local (the overworld and the nether share the whole position space), so every held entity
 * also carries the dimension it was announced in. A key held for the world the player left must not match a captured
 * position in the world they entered.
 *
 * <p>State is taken one chunk at a time by {@link #dropChunk}: the main thread drains a chunk's entities and removes
 * them from here as that chunk leaves the keep-hot window, so this stays bounded as the player roams and a drained
 * entity is never re-promoted (the no-double-write property). A rider is positioned client-side at its vehicle, so the
 * server need not move it; {@link #recordPassengers} and {@link #reposition} re-home each rider to its vehicle's chunk
 * so vehicle and riders drain in one batch and the reconstruct can nest them.
 *
 * <p>Threading: the inbound tee writes (every mutator) and resolves relative moves ({@link #positionOf}) on the single
 * Netty event-loop thread, while the client main thread reads and drains
 * ({@link #chunks}/{@link #dropChunk}/{@link #dropUuid}/{@link #holdsUuid}/{@link #heldDimensions}, plus the finish
 * tallies {@link #spawnCount} and {@link #droppedAtCapacity}), runs {@link #removalPoll} and reads {@link #dropped}.
 * The map is concurrent, the mutable per-entity fields are volatile for cross-thread visibility except the end and
 * burst marks, which only the Netty thread reads and writes, and the per-entity writes for one id are all on that one
 * Netty thread. The main thread removes a record only if the map still holds that same record, so one the Netty thread
 * replaced in between is neither written from its old state nor deleted.
 */
class EntityPacketAccumulator<P, V, E> implements RemovalPoll.Records {
    private static final Logger LOGGER = LogUtils.getLogger();

    /**
     * A removal evicts a record only when the rules judge it a drop (a removal alone does not tell death from unload),
     * and a stationary player drains no hot chunks, so a server minting fresh ids forever (a spawn flood, or hours of
     * farm churn) would otherwise grow the map without bound.
     */
    static final int MAX_TRACKED_ENTITIES = 100_000;

    private static final int[] NO_PASSENGERS = new int[0];

    private final Map<Integer, Held<P, V, E>> byId = new ConcurrentHashMap<>();

    private final Function<P, RemovalRules.Kind> kinds;

    private final EntityStreamQueue events = new EntityStreamQueue();

    private final DroppedEntities dropped = new DroppedEntities();

    private final RemovalPoll removalPoll;

    private volatile String streamDimension;

    private volatile long spawnCount;

    private volatile long droppedAtCapacity;

    private static final class Held<P, V, E> {
        private final UUID uuid;
        private final String dimension;
        private final P spawn;
        private final long spawnNumber;
        private final Map<Integer, V> synced = new ConcurrentHashMap<>();
        private final Map<Integer, E> equipment = new ConcurrentHashMap<>();
        private volatile long chunkPos;
        private volatile EntityPos pos;
        private volatile int[] passengers = NO_PASSENGERS;
        private volatile int leashHolderId;
        private boolean endSignal;
        private boolean burstSignal;

        private Held(UUID uuid, String dimension, long chunkPos, EntityPos pos, P spawn, long spawnNumber) {
            this.uuid = uuid;
            this.dimension = dimension;
            this.chunkPos = chunkPos;
            this.pos = pos;
            this.spawn = spawn;
            this.spawnNumber = spawnNumber;
        }
    }

    EntityPacketAccumulator(String dimension, Function<P, RemovalRules.Kind> kinds) {
        this.streamDimension = dimension;
        this.kinds = kinds;
        this.removalPoll = new RemovalPoll(events, this, dropped, System::nanoTime);
    }

    /**
     * Fed in packet order rather than from the client's live level, because the marker is teed before the main thread
     * applies it and the spawns that follow it on the wire are already the new world's.
     */
    public void enterDimension(String dimension) {
        this.streamDimension = dimension;
    }

    /**
     * A new id past {@link #MAX_TRACKED_ENTITIES} is skipped and counted; the fed-spawn tally still ticks so the finish
     * reconciliation stays honest about what arrived.
     */
    public void spawn(int id, UUID uuid, long chunkPos, EntityPos pos, P spawn) {
        long spawnNumber = ++spawnCount;
        if (byId.size() >= MAX_TRACKED_ENTITIES && !byId.containsKey(id)) {
            if (droppedAtCapacity == 0) {
                LOGGER.info("entity tracking ceiling reached: {} entities already held, skipping new ids until "
                        + "chunks drain; a legitimate capture never reaches this", MAX_TRACKED_ENTITIES);
            }
            droppedAtCapacity++;
        } else {
            byId.put(id, new Held<>(uuid, streamDimension, chunkPos, pos, spawn, spawnNumber));
        }
        events.append(EntityStreamEvent.spawned(id, spawnNumber, uuid));
    }

    public void recordEndSignal(int id) {
        Held<P, V, E> held = byId.get(id);
        if (held != null) {
            held.endSignal = true;
        }
    }

    public void recordBurstSignal(int id) {
        Held<P, V, E> held = byId.get(id);
        if (held != null) {
            held.burstSignal = true;
        }
    }

    public @Nullable V syncedValue(int id, int key) {
        Held<P, V, E> held = byId.get(id);
        return held != null ? held.synced.get(key) : null;
    }

    public void noteRemoved(int id, float health) {
        Held<P, V, E> held = byId.get(id);
        if (held != null) {
            events.append(EntityStreamEvent.removed(id, held.spawnNumber, held.uuid, held.endSignal, held.burstSignal,
                    health));
        }
    }

    public RemovalPoll removalPoll() {
        return removalPoll;
    }

    public DroppedEntities dropped() {
        return dropped;
    }

    @Override
    public RemovalRules.Kind kindOf(int id, long spawnNumber) {
        Held<P, V, E> held = byId.get(id);
        return held != null && held.spawnNumber == spawnNumber ? kinds.apply(held.spawn) : RemovalRules.Kind.OTHER;
    }

    @Override
    public boolean remove(int id, long spawnNumber) {
        Held<P, V, E> held = byId.get(id);
        return held != null && held.spawnNumber == spawnNumber && byId.remove(id, held);
    }

    public long droppedAtCapacity() {
        return droppedAtCapacity;
    }

    public long spawnCount() {
        return spawnCount;
    }

    public void recordData(int id, int key, V value) {
        Held<P, V, E> held = byId.get(id);
        if (held != null) {
            held.synced.put(key, value);
        }
    }

    public void recordEquipment(int id, int key, E value) {
        Held<P, V, E> held = byId.get(id);
        if (held != null) {
            held.equipment.put(key, value);
        }
    }

    public void recordPassengers(int id, int[] passengerIds) {
        Held<P, V, E> held = byId.get(id);
        if (held != null) {
            held.passengers = passengerIds.clone();
            reHomePassengers(held);
        }
    }

    public void recordLeash(int id, int holderId) {
        Held<P, V, E> held = byId.get(id);
        if (held != null) {
            held.leashHolderId = holderId;
        }
    }

    public void reposition(int id, long chunkPos, EntityPos pos) {
        Held<P, V, E> held = byId.get(id);
        if (held != null) {
            held.chunkPos = chunkPos;
            held.pos = pos;
            reHomePassengers(held);
        }
    }

    public void recordRotation(int id, float yRot, float xRot) {
        Held<P, V, E> held = byId.get(id);
        if (held != null) {
            held.pos = new EntityPos(held.pos.x(), held.pos.y(), held.pos.z(), yRot, xRot);
        }
    }

    public @Nullable EntityPos positionOf(int id) {
        Held<P, V, E> held = byId.get(id);
        return held != null ? held.pos : null;
    }

    public boolean tracks(int id) {
        return byId.containsKey(id);
    }

    public LongSet chunks(String dimension) {
        LongSet result = new LongLinkedOpenHashSet();
        for (Held<P, V, E> held : byId.values()) {
            if (dimension.equals(held.dimension)) {
                result.add(held.chunkPos);
            }
        }
        return result;
    }

    public List<PacketEntity<P, V, E>> dropChunk(String dimension, long chunkPos) {
        return drain(held -> held.chunkPos == chunkPos && dimension.equals(held.dimension));
    }

    public int dropUuid(UUID uuid) {
        return drain(held -> held.uuid.equals(uuid)).size();
    }

    @Override
    public boolean holdsUuid(UUID uuid) {
        for (Held<P, V, E> held : byId.values()) {
            if (held.uuid.equals(uuid)) {
                return true;
            }
        }
        return false;
    }

    public Set<String> heldDimensions() {
        Set<String> result = new LinkedHashSet<>();
        for (Held<P, V, E> held : byId.values()) {
            result.add(held.dimension);
        }
        return result;
    }

    private List<PacketEntity<P, V, E>> drain(Predicate<Held<P, V, E>> take) {
        List<PacketEntity<P, V, E>> drained = new ArrayList<>();
        for (Map.Entry<Integer, Held<P, V, E>> entry : byId.entrySet()) {
            Held<P, V, E> held = entry.getValue();
            if (take.test(held) && byId.remove(entry.getKey(), held)) {
                drained.add(snapshot(entry.getKey(), held));
            }
        }
        return drained;
    }

    private static <P, V, E> PacketEntity<P, V, E> snapshot(int id, Held<P, V, E> held) {
        return new PacketEntity<>(id, held.uuid, held.chunkPos, held.pos, held.spawn,
                List.copyOf(held.synced.values()), List.copyOf(held.equipment.values()),
                held.passengers.clone(), held.leashHolderId);
    }

    private void reHomePassengers(Held<P, V, E> vehicle) {
        if (vehicle.passengers.length == 0) {
            return;
        }
        IntSet visited = new IntOpenHashSet();
        IntArrayList pending = new IntArrayList(vehicle.passengers);
        while (!pending.isEmpty()) {
            int riderId = pending.removeInt(pending.size() - 1);
            // A malformed stream can seat a vehicle inside its own rider; visiting each id once ends that walk.
            if (!visited.add(riderId)) {
                continue;
            }
            Held<P, V, E> rider = byId.get(riderId);
            // A Flashback replay of a recording that spans a proxy switch to another backend server with the same
            // registries keeps the recorded entity ids, which can collide with ones still held, so a rider held for
            // another dimension can belong to another world; re-homing it would file it under the chunk of a vehicle
            // held for the other dimension.
            if (rider != null && vehicle.dimension.equals(rider.dimension)) {
                rider.chunkPos = vehicle.chunkPos;
                pending.addElements(pending.size(), rider.passengers);
            }
        }
    }
}
