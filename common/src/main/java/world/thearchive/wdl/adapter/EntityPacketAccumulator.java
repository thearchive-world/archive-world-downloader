// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.HashMap;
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

import world.thearchive.wdl.core.CountedGameTime;
import world.thearchive.wdl.core.DroppedEntities;
import world.thearchive.wdl.core.EntityBudget;
import world.thearchive.wdl.core.EntityStreamEvent;
import world.thearchive.wdl.core.EntityStreamQueue;
import world.thearchive.wdl.core.ItemCounts;
import world.thearchive.wdl.core.PickupAdjacency;
import world.thearchive.wdl.core.PlayerEntityIds;
import world.thearchive.wdl.core.RemovalPoll;
import world.thearchive.wdl.core.RemovalRules;

/**
 * A removal alone evicts nothing: it does not tell death from unload, and evicting on it would defeat holding entities
 * independent of unload. A removal takes a record out early only when {@link #removalPoll} judged it a drop by
 * {@link RemovalRules}: a death, a projectile's end or a player's pickup. Stale state is otherwise superseded: a fresh
 * {@link #spawn} for a reused id replaces the prior entity wholesale (a new identity, all post-spawn state cleared, its
 * end, burst and take marks with it).
 *
 * <p>A chunk key is dimension-local (the overworld and the nether share the whole position space), so every held entity
 * also carries the dimension it was announced in. A key held for the world the player left must not match a captured
 * position in the world they entered.
 *
 * <p>A record whose removal {@link #removalPoll} judged a keep is finished: the server no longer shows the entity to
 * this client, and {@link #kept} moves a snapshot of it out of the records in view into a store, where it is still
 * held. A vehicle with riders, or a record ever re-homed as a rider, stays among the records in view, so it still moves
 * and drains with its stack. A newer record wins over a stored copy of its id: a drop or drain of a record of that id,
 * a later keep of it, or a drain of the copy's chunk while a record of that id is in view discards the copy.
 *
 * <p>State is taken one chunk at a time by {@link #dropChunk}: the main thread drains a chunk's entities and store
 * copies and removes them from here as that chunk leaves the keep-hot window, so this stays bounded as the player roams
 * and a drained entity is never re-promoted (the no-double-write property). A rider is positioned client-side at its
 * vehicle, so the server need not move it; {@link #recordPassengers} and {@link #reposition} re-home each rider to its
 * vehicle's chunk so vehicle and riders drain in one batch and the reconstruct can nest them.
 *
 * <p>Threading: the inbound tee writes (every mutator but {@link #remove} and {@link #kept}) and resolves relative
 * moves ({@link #positionOf}) on the single Netty event-loop thread, while the client main thread reads and drains
 * ({@link #chunks}/{@link #dropChunk}/{@link #dropUuid}/{@link #holdsUuid}/{@link #heldDimensions} and the counters),
 * runs {@link #removalPoll}, which calls {@link #remove} and {@link #kept}, and reads {@link #dropped}. The map of
 * records in view is concurrent, the mutable per-entity fields are volatile for cross-thread visibility except the end,
 * burst and take marks and the stored item count, which only the Netty thread reads and writes, and the per-entity
 * writes for one id are all on that one Netty thread. The pickup adjacency, the counted game time and the player ids
 * are the Netty thread's alone, the player ids from the moment the capture is switched on: their creator fills them
 * before that. The main thread removes a record only if the map still holds that same record, so one the Netty thread
 * replaced in between is neither written from its old state nor deleted.
 *
 * <p>The count of held records per UUID is changed by both threads, each change on the thread that made the change to
 * the map it pairs with and only when that change happened: {@link #spawn} counts the new record up before it puts it,
 * so a drain that takes it at once finds its count already up, and then counts down the record its put replaced; the
 * main thread counts down a record only when its conditional remove took it. A record moved into the store is not
 * counted down, and a copy is counted down when it leaves the store. Only the main thread writes the store; the Netty
 * thread reads its by-id map, in the budget test of {@link #spawn} and in {@link #tracks}, and its size, which the main
 * thread publishes at every change.
 */
class EntityPacketAccumulator<P, V, E> implements RemovalPoll.Records {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static final long BYTES_PER_MEGABYTE = 1_024L * 1_024L;

    private static final int[] NO_PASSENGERS = new int[0];

    private static final long NOT_TAKEN = Long.MIN_VALUE;

    private final Map<Integer, Held<P, V, E>> byId = new ConcurrentHashMap<>();

    private final Map<UUID, Integer> heldPerUuid = new ConcurrentHashMap<>();

    private final Map<Integer, Stored<P, V, E>> storedById = new ConcurrentHashMap<>();

    private final Map<String, Long2ObjectOpenHashMap<IntSet>> storedByChunk = new HashMap<>();

    private final Map<UUID, IntSet> storedByUuid = new HashMap<>();

    private volatile int storedCount;

    private int storedPeak;

    private long replacedCopies;

    private volatile EntityBudget budget;

    private final Function<P, RemovalRules.Kind> kinds;

    private final EntityStreamQueue events = new EntityStreamQueue();

    private final DroppedEntities dropped = new DroppedEntities();

    private final RemovalPoll removalPoll;

    private final PlayerEntityIds players;

    private final PickupAdjacency adjacency = new PickupAdjacency();

    private final CountedGameTime gameTime = new CountedGameTime();

    private volatile String streamDimension;

    private volatile long spawnCount;

    private volatile long entitiesSkipped;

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
        private volatile boolean rider;
        private boolean endSignal;
        private boolean burstSignal;
        private long takenAt = NOT_TAKEN;
        // The count of the stack the server last sent at the item's data id, less what collectors that are not players
        // took since. A stack sent at that id is recorded whatever the entity's kind, so the count means something
        // only for an item.
        private int serverCount = ItemCounts.UNKNOWN;

        private Held(UUID uuid, String dimension, long chunkPos, EntityPos pos, P spawn, long spawnNumber) {
            this.uuid = uuid;
            this.dimension = dimension;
            this.chunkPos = chunkPos;
            this.pos = pos;
            this.spawn = spawn;
            this.spawnNumber = spawnNumber;
        }
    }

    private record Stored<P, V, E>(String dimension, PacketEntity<P, V, E> entity) {}

    EntityPacketAccumulator(String dimension, Function<P, RemovalRules.Kind> kinds, EntityBudget budget,
            PlayerEntityIds players, boolean pickupRules) {
        this.streamDimension = dimension;
        this.kinds = kinds;
        this.budget = budget;
        this.players = players;
        this.removalPoll = new RemovalPoll(events, this, dropped, pickupRules, System::nanoTime);
    }

    /**
     * Fed in packet order rather than from the client's live level, because the marker is teed before the main thread
     * applies it and the spawns that follow it on the wire are already the new world's.
     */
    public void enterDimension(String dimension) {
        this.streamDimension = dimension;
    }

    /**
     * Once the budget is reached, a new id is skipped and counted, while an id already held or stored is not; the
     * fed-spawn tally still ticks so the finish reconciliation stays honest about what arrived.
     */
    public void spawn(int id, UUID uuid, long chunkPos, EntityPos pos, P spawn) {
        long spawnNumber = ++spawnCount;
        if (!byId.containsKey(id) && !storedById.containsKey(id) && budget.reached(byId.size(), storedCount)) {
            if (entitiesSkipped == 0) {
                LOGGER.info("entity memory budget reached ({} MB estimated of {} MB); new entities are skipped and "
                        + "counted as lost until the download stops",
                        budget.estimateBytes(byId.size(), storedCount) / BYTES_PER_MEGABYTE,
                        budget.budgetBytes() / BYTES_PER_MEGABYTE);
            }
            entitiesSkipped++;
        } else {
            countUp(uuid);
            Held<P, V, E> previous = byId.put(id, new Held<>(uuid, streamDimension, chunkPos, pos, spawn, spawnNumber));
            if (previous != null) {
                countDown(previous.uuid);
            }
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
        players.remove(id);
        Held<P, V, E> held = byId.get(id);
        if (held != null) {
            events.append(EntityStreamEvent.removed(id, held.spawnNumber, held.uuid, held.endSignal, held.burstSignal,
                    health, adjacency.takenRightBefore(id), held.takenAt != NOT_TAKEN && gameTime.live(held.takenAt)));
        }
    }

    void noteTake(int collectedId, int collectorId, int amount) {
        boolean byPlayer = players.contains(collectorId);
        adjacency.take(collectedId, byPlayer);
        Held<P, V, E> held = byId.get(collectedId);
        if (held == null) {
            return;
        }
        if (!byPlayer) {
            held.serverCount = ItemCounts.afterTakeByOther(held.serverCount, amount);
        } else if (ItemCounts.takeMatches(held.serverCount, amount)) {
            held.takenAt = gameTime.count();
        }
    }

    void recordServerCount(int id, int count) {
        Held<P, V, E> held = byId.get(id);
        if (held != null) {
            held.serverCount = ItemCounts.fromServer(count);
        }
    }

    void noteOtherPacket() {
        adjacency.other();
    }

    void noteGameTime(long gameTime) {
        this.gameTime.time(gameTime);
    }

    void notePlayerSpawn(int id) {
        players.add(id);
    }

    void noteLogin(int downloaderId) {
        players.login(downloaderId);
    }

    void noteRespawn() {
        players.respawn();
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
        if (held == null || held.spawnNumber != spawnNumber || !takeHeld(id, held)) {
            return false;
        }
        discardStored(id);
        return true;
    }

    long entitiesSkipped() {
        return entitiesSkipped;
    }

    int heldCount() {
        return byId.size();
    }

    int storedCount() {
        return storedCount;
    }

    int storedPeak() {
        return storedPeak;
    }

    long replacedCopies() {
        return replacedCopies;
    }

    EntityBudget budget() {
        return budget;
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
        return byId.containsKey(id) || storedById.containsKey(id);
    }

    public LongSet chunks(String dimension) {
        LongSet result = new LongLinkedOpenHashSet();
        for (Held<P, V, E> held : byId.values()) {
            if (dimension.equals(held.dimension)) {
                result.add(held.chunkPos);
            }
        }
        Long2ObjectOpenHashMap<IntSet> storedChunks = storedByChunk.get(dimension);
        if (storedChunks != null) {
            result.addAll(storedChunks.keySet());
        }
        return result;
    }

    public List<PacketEntity<P, V, E>> dropChunk(String dimension, long chunkPos) {
        List<PacketEntity<P, V, E>> drained = drain(
                held -> held.chunkPos == chunkPos && dimension.equals(held.dimension));
        Long2ObjectOpenHashMap<IntSet> storedChunks = storedByChunk.get(dimension);
        IntSet storedIds = storedChunks != null ? storedChunks.get(chunkPos) : null;
        if (storedIds != null) {
            for (int id : storedIds.toIntArray()) {
                if (byId.containsKey(id)) {
                    discardStored(id);
                } else {
                    Stored<P, V, E> stored = takeStored(id);
                    if (stored != null) {
                        drained.add(stored.entity());
                    }
                }
            }
        }
        return drained;
    }

    public int dropUuid(UUID uuid) {
        int taken = drain(held -> held.uuid.equals(uuid)).size();
        IntSet storedIds = storedByUuid.get(uuid);
        if (storedIds != null) {
            for (int id : storedIds.toIntArray()) {
                if (takeStored(id) != null) {
                    taken++;
                }
            }
        }
        return taken;
    }

    @Override
    public boolean holdsUuid(UUID uuid) {
        return heldPerUuid.containsKey(uuid);
    }

    @Override
    public void kept(int id, long spawnNumber) {
        Held<P, V, E> held = byId.get(id);
        if (held == null || held.spawnNumber != spawnNumber || held.passengers.length > 0 || held.rider) {
            return;
        }
        PacketEntity<P, V, E> copy = snapshot(id, held);
        if (!byId.remove(id, held)) {
            return;
        }
        discardStored(id);
        storedById.put(id, new Stored<>(held.dimension, copy));
        Long2ObjectOpenHashMap<IntSet> storedChunks = storedByChunk.computeIfAbsent(held.dimension,
                dimension -> new Long2ObjectOpenHashMap<>());
        IntSet chunkIds = storedChunks.get(copy.chunkPos());
        if (chunkIds == null) {
            chunkIds = new IntOpenHashSet();
            storedChunks.put(copy.chunkPos(), chunkIds);
        }
        chunkIds.add(id);
        storedByUuid.computeIfAbsent(copy.uuid(), uuid -> new IntOpenHashSet(1)).add(id);
        storedCount = storedById.size();
        storedPeak = Math.max(storedPeak, storedCount);
    }

    public Set<String> heldDimensions() {
        Set<String> result = new LinkedHashSet<>();
        for (Held<P, V, E> held : byId.values()) {
            result.add(held.dimension);
        }
        result.addAll(storedByChunk.keySet());
        return result;
    }

    private List<PacketEntity<P, V, E>> drain(Predicate<Held<P, V, E>> take) {
        List<PacketEntity<P, V, E>> drained = new ArrayList<>();
        for (Map.Entry<Integer, Held<P, V, E>> entry : byId.entrySet()) {
            int id = entry.getKey();
            Held<P, V, E> held = entry.getValue();
            if (take.test(held) && takeHeld(id, held)) {
                drained.add(snapshot(id, held));
                discardStored(id);
            }
        }
        return drained;
    }

    private void countUp(UUID uuid) {
        heldPerUuid.merge(uuid, 1, Integer::sum);
    }

    private void countDown(UUID uuid) {
        heldPerUuid.computeIfPresent(uuid, (key, count) -> count == 1 ? null : count - 1);
    }

    private boolean takeHeld(int id, Held<P, V, E> held) {
        if (!byId.remove(id, held)) {
            return false;
        }
        countDown(held.uuid);
        return true;
    }

    private @Nullable Stored<P, V, E> takeStored(int id) {
        Stored<P, V, E> stored = storedById.remove(id);
        if (stored == null) {
            return null;
        }
        PacketEntity<P, V, E> entity = stored.entity();
        storedByChunk.computeIfPresent(stored.dimension(), (dimension, storedChunks) -> {
            IntSet chunkIds = storedChunks.get(entity.chunkPos());
            chunkIds.remove(id);
            if (chunkIds.isEmpty()) {
                storedChunks.remove(entity.chunkPos());
            }
            return storedChunks.isEmpty() ? null : storedChunks;
        });
        storedByUuid.computeIfPresent(entity.uuid(), (uuid, uuidIds) -> {
            uuidIds.remove(id);
            return uuidIds.isEmpty() ? null : uuidIds;
        });
        countDown(entity.uuid());
        storedCount = storedById.size();
        return stored;
    }

    private void discardStored(int id) {
        if (takeStored(id) != null) {
            replacedCopies++;
        }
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
                rider.rider = true;
                pending.addElements(pending.size(), rider.passengers);
            }
        }
    }
}
