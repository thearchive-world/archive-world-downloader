// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import com.google.common.collect.ImmutableList;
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
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import java.util.function.UnaryOperator;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.core.CountedGameTime;
import world.thearchive.wdl.core.DroppedEntities;
import world.thearchive.wdl.core.EntityBudget;
import world.thearchive.wdl.core.EntityStreamEvent;
import world.thearchive.wdl.core.EntityStreamQueue;
import world.thearchive.wdl.core.HopperCarts;
import world.thearchive.wdl.core.HopperRule;
import world.thearchive.wdl.core.ItemCounts;
import world.thearchive.wdl.core.ItemFacts;
import world.thearchive.wdl.core.PickupAdjacency;
import world.thearchive.wdl.core.PlayerEntityIds;
import world.thearchive.wdl.core.RemovalPoll;
import world.thearchive.wdl.core.RemovalRules;
import world.thearchive.wdl.core.RidingGraph;
import world.thearchive.wdl.core.StayPut;

/**
 * A removal alone evicts nothing: it does not tell death from unload, and evicting on it would defeat holding entities
 * independent of unload. A removal takes a record out early only when {@link #removalPoll} judged it a drop. Stale
 * state is otherwise superseded: a fresh {@link #spawn} for a reused id replaces the prior entity wholesale (a new
 * identity, all post-spawn state cleared, its end, burst and take marks with it).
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
 * vehicle: once it is in view, the server's movement updates for a riding entity carry rotations only, and the first
 * position it is sent after it stops riding is absolute, so a rider's held position is never the base of a relative
 * move. {@link #recordPassengers} and {@link #reposition} re-home each rider to its vehicle's chunk, so the stack
 * drains in one batch and the reconstruct nests it, and to its vehicle's position, so a rider written without its
 * vehicle is written at its vehicle's place.
 *
 * <p>A hopper cart already in view when the capture starts never passes {@link #spawn}, so it is seeded. The tee opens
 * a seed window at the top of a packet and queues the seed task, which the main thread runs just before that packet and
 * which publishes the carts it read and, as the stay-put rule's start read, the listed mobs in view but bats; until the
 * first packet routed after that adopts them ({@link #adoptSeeds}), every step on seeds ({@link #seedStep}) is
 * journalled, then replayed on top, so the seeds land in stream order. A seeded mob that no record holds and that the
 * server removes is appended as hidden. Adopting a mob list appends the start; a start read that failed publishes no
 * list, and then no start is ever appended.
 *
 * <p>Threading: the inbound tee writes (every mutator but {@link #remove}, {@link #kept}, {@link #restore},
 * {@link #requestSeeds} and {@link #publishSeeds}) and resolves relative moves ({@link #positionOf}) on the single
 * Netty event-loop thread, while the client main thread reads and drains
 * ({@link #chunks}/{@link #dropChunk}/{@link #holdsUuid}/{@link #heldDimensions} and the counters), runs
 * {@link #removalPoll}, which calls {@link #remove}, {@link #kept}, {@link #restore} and {@link #mobFacts}, reads
 * {@link #dropped}, asks for seeds and runs the seed task. The inbound steps call {@link #noteRestart}, and it is the
 * one step that may also run on another thread (the outbound side of a playback channel), which is safe because it only
 * appends to the concurrent event queue. The map of records in view is concurrent, the mutable per-entity fields are
 * volatile for cross-thread visibility except the end, burst, take and waiting marks, the stored item count and the
 * item key, which only the Netty thread reads and writes. The per-entity writes for one id are all on that one Netty
 * thread but {@link #restore}'s, the one main-thread write to a record's synced map: a conditional replace of the value
 * it read, so a newer value the tee put there in between wins. The item data id is a volatile the Netty thread writes
 * with each count and {@link #restore} reads. The index of hopper carts in view is written by both threads; the main
 * thread's drops name the record's spawn number, so one never takes a newer cart of the id. The seed window, its
 * journal, the waiting seeds, the riding graph and the map of seeded mobs are the Netty thread's alone; the one seed
 * step writing the map is the clear at a login or respawn, so one inside a seed window also forgets the list it adopts.
 * The seed task hands over the carts and the mobs in one volatile object, so the Netty thread never adopts one without
 * the other. The collector UUIDs are a concurrent set and the last removal's mob data ids a volatile, both
 * Netty-written and read by {@link #mobFacts}; the ids are stored before the removal's event exists. A spawn adds its
 * cart before it puts the record, so a drain that takes the record at once finds its cart already there to drop. A
 * waiting cart's first full position enters it inside the map's step for its id, so a drain that took the record first
 * finds nothing entered and one that takes it after drops the entry. The pickup adjacency, the counted game time and
 * the player ids are the Netty thread's alone, the player ids from the moment the capture is switched on: their creator
 * fills them before that. The main thread removes a record only if the map still holds that same record, so one the
 * Netty thread replaced in between is neither written from its old state nor deleted.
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
    private static final Logger LOGGER = LogManager.getLogger(EntityPacketAccumulator.class);

    private static final long BYTES_PER_MEGABYTE = 1_024L * 1_024L;

    private static final int[] NO_PASSENGERS = new int[0];

    private static final long NOT_TAKEN = Long.MIN_VALUE;

    static final double ROLLING_SPEED_SQUARED = 4.0E-4;

    private final Map<Integer, Held<P, V, E>> byId = new ConcurrentHashMap<>();

    private final Map<UUID, Integer> heldPerUuid = new ConcurrentHashMap<>();

    private final Map<Integer, Stored<P, V, E>> storedById = new ConcurrentHashMap<>();

    private final Map<String, Long2ObjectOpenHashMap<IntSet>> storedByChunk = new HashMap<>();

    private volatile int storedCount;

    private int storedPeak;

    private long replacedCopies;

    private volatile EntityBudget budget;

    private final Function<P, RemovalRules.Kind> kinds;

    private final Predicate<P> items;

    private final Predicate<P> hopperCarts;

    private final ToDoubleFunction<P> cartSpeedSquared;

    private final HopperRule hopperRule;

    private final Function<V, Object> innerValue;

    private final RestoredItem<V> restoredItem;

    private final Predicate<V> emptied;

    private final MobFacts<P, V, E> mobFacts;

    private final HopperCarts carts = new HopperCarts();

    private volatile int itemDataId = -1;

    private final EntityStreamQueue events = new EntityStreamQueue();

    private final DroppedEntities dropped = new DroppedEntities();

    private final RemovalPoll removalPoll;

    private final PlayerEntityIds players;

    private final PickupAdjacency adjacency = new PickupAdjacency();

    private final CountedGameTime gameTime = new CountedGameTime();

    private final RidingGraph riding = new RidingGraph();

    private final Map<Integer, UUID> seededMobs = new HashMap<>();

    // By UUID, not on the record: the server keeps a mob that took an item for good, and a new showing does not say so.
    private final Set<UUID> collectors = ConcurrentHashMap.newKeySet();

    private volatile @Nullable Object mobDataIds;

    private volatile String streamDimension;

    private volatile long spawnCount;

    private volatile long entitiesSkipped;

    private volatile boolean seedsWanted;

    private @Nullable List<Runnable> seedJournal;

    private volatile @Nullable Published published;

    private final Map<Integer, String> waitingSeeds = new HashMap<>();

    private static final class Held<P, V, E> {
        private final UUID uuid;
        private final String dimension;
        private final P spawn;
        private final long spawnNumber;
        private final boolean item;
        private final boolean hopperCart;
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
        private @Nullable Object itemKey;
        private boolean cartWaiting;

        private Held(UUID uuid, String dimension, long chunkPos, EntityPos pos, P spawn, long spawnNumber,
                boolean item, boolean hopperCart, boolean cartWaiting) {
            this.uuid = uuid;
            this.dimension = dimension;
            this.chunkPos = chunkPos;
            this.pos = pos;
            this.spawn = spawn;
            this.spawnNumber = spawnNumber;
            this.item = item;
            this.hopperCart = hopperCart;
            this.cartWaiting = cartWaiting;
        }
    }

    interface RestoredItem<V> {
        V value(int dataId, Object stackKey, int count);
    }

    /** The {@link StayPut} facts of a held record. */
    interface MobFacts<P, V, E> {
        int of(P spawn, Map<Integer, V> synced, Map<Integer, E> equipment, Object dataIds);
    }

    private static final class Stored<P, V, E> {
        private final String dimension;
        private final PacketEntity<P, V, E> entity;

        private Stored(String dimension, PacketEntity<P, V, E> entity) {
            this.dimension = dimension;
            this.entity = entity;
        }
    }

    static final class Seed {
        private final int id;
        private final String dimension;
        private final double x;
        private final double y;
        private final double z;
        private final boolean rolling;

        Seed(int id, String dimension, double x, double y, double z, boolean rolling) {
            this.id = id;
            this.dimension = dimension;
            this.x = x;
            this.y = y;
            this.z = z;
            this.rolling = rolling;
        }

        int id() {
            return id;
        }

        String dimension() {
            return dimension;
        }

        double x() {
            return x;
        }

        double y() {
            return y;
        }

        double z() {
            return z;
        }

        boolean rolling() {
            return rolling;
        }
    }

    private static final class Published {
        private final List<Seed> carts;
        private final @Nullable List<SeededMob> mobs;

        private Published(List<Seed> carts, @Nullable List<SeededMob> mobs) {
            this.carts = carts;
            this.mobs = mobs;
        }

        List<Seed> carts() {
            return carts;
        }

        @Nullable
        List<SeededMob> mobs() {
            return mobs;
        }
    }

    EntityPacketAccumulator(String dimension, Function<P, RemovalRules.Kind> kinds, Predicate<P> items,
            Predicate<P> hopperCarts, ToDoubleFunction<P> cartSpeedSquared, HopperRule hopperRule,
            Function<V, Object> innerValue, RestoredItem<V> restoredItem, Predicate<V> emptied,
            MobFacts<P, V, E> mobFacts, EntityBudget budget, PlayerEntityIds players, boolean pickupRules) {
        this.streamDimension = dimension;
        this.kinds = kinds;
        this.items = items;
        this.hopperCarts = hopperCarts;
        this.cartSpeedSquared = cartSpeedSquared;
        this.hopperRule = hopperRule;
        this.innerValue = innerValue;
        this.restoredItem = restoredItem;
        this.emptied = emptied;
        this.mobFacts = mobFacts;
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

    String streamDimension() {
        return streamDimension;
    }

    /**
     * Once the budget is reached, a new id is skipped and counted, while an id already held or stored is not; the
     * fed-spawn tally still ticks so the finish reconciliation stays honest about what arrived.
     */
    public void spawn(int id, UUID uuid, long chunkPos, EntityPos pos, P spawn) {
        carts.drop(id, HopperCarts.SEEDED);
        waitingSeeds.remove(id);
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
            boolean hopperCart = hopperCarts.test(spawn);
            boolean waiting = hopperCart && rolling(cartSpeedSquared.applyAsDouble(spawn));
            if (hopperCart && !waiting) {
                carts.spawned(id, spawnNumber, streamDimension, pos.x(), pos.y(), pos.z());
            }
            Held<P, V, E> previous = byId.put(id, new Held<>(uuid, streamDimension, chunkPos, pos, spawn, spawnNumber,
                    items.test(spawn), hopperCart, waiting));
            if (previous != null) {
                countDown(previous.uuid);
                carts.drop(id, previous.spawnNumber);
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

    public @Nullable EntityStreamEvent noteRemoved(int id, float health, @Nullable BooleanSupplier accepting,
            double viewX, double viewZ, int viewBlocks, Object mobDataIds) {
        players.remove(id);
        boolean rides = riding.riding(id);
        riding.removed(id);
        Held<P, V, E> held = byId.get(id);
        if (held == null) {
            UUID seeded = seededMobs.remove(id);
            if (seeded != null) {
                events.append(EntityStreamEvent.hidden(seeded));
            }
            return null;
        }
        this.mobDataIds = mobDataIds;
        ItemFacts facts = held.item ? facts(held, held.serverCount) : null;
        EntityStreamEvent event = EntityStreamEvent.removed(id, held.spawnNumber, held.uuid, held.endSignal,
                held.burstSignal, health, adjacency.takenRightBefore(id),
                held.takenAt != NOT_TAKEN && gameTime.live(held.takenAt), rides, facts, gameTime.count(), accepting,
                removalPoll.runs());
        if (facts != null) {
            if (!facts.dimension().equals(streamDimension)) {
                event.answerHopper(false);
            } else if (carts.reaches(facts.dimension(), facts.x(), facts.y(), facts.z(), hopperRule)) {
                event.answerHopper(true);
            } else if (accepting == null) {
                event.answerHopper(false);
            } else if (hopperRule.wellInsideView(facts.x(), facts.z(), viewX, viewZ, viewBlocks)) {
                carts.openWaits(event, facts.dimension(), facts.x(), facts.y(), facts.z(), hopperRule);
            }
        }
        return event;
    }

    /**
     * Drops the hopper carts a removal packet named. Call it after the packet's removal events are built, so an item a
     * cart took in the same packet is still judged against the cart, and before they are appended: once a cart's
     * removal is appended the poll may move its record to the store, and the cart would then stay in the index.
     */
    void noteCartsRemoved(int[] ids) {
        for (int id : ids) {
            Held<P, V, E> held = byId.get(id);
            if (held != null) {
                held.cartWaiting = false;
                carts.drop(id, held.spawnNumber);
            }
            seedStep(() -> {
                carts.drop(id, HopperCarts.SEEDED);
                waitingSeeds.remove(id);
            });
        }
    }

    void append(List<EntityStreamEvent> removals) {
        for (EntityStreamEvent removal : removals) {
            events.append(removal);
        }
    }

    void noteTake(int collectedId, int collectorId, int amount) {
        boolean byPlayer = players.contains(collectorId);
        adjacency.take(collectedId, byPlayer);
        Held<P, V, E> collecting = byId.get(collectorId);
        if (collecting != null) {
            collectors.add(collecting.uuid);
        } else {
            seedStep(() -> {
                UUID seeded = seededMobs.get(collectorId);
                if (seeded != null) {
                    collectors.add(seeded);
                }
            });
        }
        Held<P, V, E> held = byId.get(collectedId);
        if (held == null) {
            return;
        }
        if (!byPlayer) {
            int before = held.serverCount;
            held.serverCount = ItemCounts.afterTakeByOther(before, amount);
            if (held.item && before != ItemCounts.UNKNOWN && held.serverCount == ItemCounts.UNKNOWN) {
                events.append(EntityStreamEvent.emptied(collectedId, held.spawnNumber, facts(held, before),
                        gameTime.count()));
            }
        } else if (ItemCounts.takeMatches(held.serverCount, amount)) {
            held.takenAt = gameTime.count();
        }
    }

    void recordServerCount(int id, int count, @Nullable Object stackKey, int dataId) {
        itemDataId = dataId;
        Held<P, V, E> held = byId.get(id);
        if (held == null) {
            return;
        }
        int previous = held.serverCount;
        held.serverCount = ItemCounts.fromServer(count);
        if (!held.item) {
            return;
        }
        if (stackKey != null) {
            held.itemKey = stackKey;
        }
        if (previous != ItemCounts.UNKNOWN && held.serverCount > previous) {
            events.append(EntityStreamEvent.rose(id, held.spawnNumber, facts(held, held.serverCount), previous,
                    gameTime.count()));
        }
    }

    void noteOtherPacket() {
        adjacency.other();
    }

    void noteGameTime(long gameTime) {
        this.gameTime.time(gameTime);
        riding.time(gameTime);
        events.append(EntityStreamEvent.timed(this.gameTime.count(), gameTime));
    }

    void notePassengers(int vehicleId, int[] riderIds) {
        riding.passengers(vehicleId, riderIds);
    }

    void noteRestart() {
        events.append(EntityStreamEvent.restart());
    }

    void notePlayerSpawn(int id) {
        players.add(id);
    }

    void noteLogin(int downloaderId) {
        players.login(downloaderId);
        seedStep(this::dropSeeds);
        seedStep(seededMobs::clear);
        events.append(EntityStreamEvent.restart());
    }

    void noteRespawn() {
        players.respawn();
        seedStep(this::dropSeeds);
        seedStep(seededMobs::clear);
        events.append(EntityStreamEvent.restart());
    }

    private void dropSeeds() {
        carts.dropSeeded();
        waitingSeeds.clear();
    }

    void requestSeeds() {
        seedsWanted = true;
    }

    boolean openSeedWindow() {
        if (!seedsWanted || seedJournal != null) {
            return false;
        }
        seedsWanted = false;
        seedJournal = new ArrayList<>();
        return true;
    }

    /** Closes the window whose seed task was not queued, leaving the request for a later packet. */
    void cancelSeedWindow() {
        seedJournal = null;
        seedsWanted = true;
    }

    /** Publishes the start read: the hopper carts in view, and its mobs or null when the mob read failed. */
    void publishSeeds(List<Seed> seeds, @Nullable List<SeededMob> mobs) {
        published = new Published(ImmutableList.copyOf(seeds), mobs != null ? ImmutableList.copyOf(mobs) : null);
    }

    void adoptSeeds() {
        Published adopted = published;
        if (adopted == null) {
            return;
        }
        published = null;
        List<Runnable> journal = seedJournal;
        seedJournal = null;
        for (Seed seed : adopted.carts()) {
            if (!tracks(seed.id())) {
                if (seed.rolling()) {
                    waitingSeeds.put(seed.id(), seed.dimension());
                } else {
                    carts.seeded(seed.id(), seed.dimension(), seed.x(), seed.y(), seed.z());
                }
            }
        }
        List<SeededMob> mobs = adopted.mobs();
        if (mobs != null) {
            for (SeededMob mob : mobs) {
                if (!tracks(mob.id())) {
                    seededMobs.put(mob.id(), mob.uuid());
                }
            }
        }
        if (journal != null) {
            for (Runnable step : journal) {
                try {
                    step.run();
                } catch (Throwable e) {
                    LOGGER.warn("replaying a hopper cart or seeded mob step onto the start read failed (the later "
                            + "steps still run)", e);
                }
            }
        }
        if (mobs != null) {
            events.append(EntityStreamEvent.started());
        }
    }

    void seedStep(Runnable step) {
        List<Runnable> journal = seedJournal;
        if (journal != null) {
            journal.add(step);
        } else {
            step.run();
        }
    }

    /** As a seed step, moves the seed of {@code id}, if any, along the path {@code path} maps its position to. */
    void moveSeed(int id, UnaryOperator<double[]> path) {
        seedStep(() -> {
            double[] position = carts.position(id, HopperCarts.SEEDED);
            if (position != null) {
                carts.moved(id, HopperCarts.SEEDED, path.apply(position), hopperRule);
            }
        });
    }

    /** As a seed step, puts the seed of {@code id}, if any, at a full position, seeding it there if it waits. */
    void teleportSeed(int id, double x, double y, double z) {
        seedStep(() -> {
            String dimension = waitingSeeds.remove(id);
            if (dimension != null) {
                carts.seeded(id, dimension, x, y, z);
                return;
            }
            double[] position = carts.position(id, HopperCarts.SEEDED);
            if (position != null) {
                carts.moved(id, HopperCarts.SEEDED, new double[] { x, y, z }, hopperRule);
            }
        });
    }

    static boolean rolling(double speedSquared) {
        return speedSquared > ROLLING_SPEED_SQUARED;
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
        carts.drop(id, spawnNumber);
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
        reposition(id, chunkPos, pos, new double[] { pos.x(), pos.y(), pos.z() });
    }

    /** A move whose cart path, its {@code x, y, z} triples in order, ends at {@code pos}. */
    void reposition(int id, long chunkPos, EntityPos pos, double[] path) {
        Held<P, V, E> held = byId.get(id);
        if (held != null) {
            held.chunkPos = chunkPos;
            held.pos = pos;
            if (held.hopperCart) {
                carts.moved(id, held.spawnNumber, path, hopperRule);
            }
            reHomePassengers(held);
        }
    }

    /**
     * For a packet that carries the whole position, never a relative move: it enters a hopper cart that waits for one
     * there, and moves any other record as {@link #reposition} does.
     */
    void fullPosition(int id, long chunkPos, EntityPos pos) {
        Held<P, V, E> held = byId.get(id);
        if (held == null || !held.cartWaiting) {
            reposition(id, chunkPos, pos);
            return;
        }
        held.chunkPos = chunkPos;
        held.pos = pos;
        byId.computeIfPresent(id, (key, current) -> {
            if (current == held) {
                held.cartWaiting = false;
                carts.spawned(id, held.spawnNumber, held.dimension, pos.x(), pos.y(), pos.z());
            }
            return current;
        });
        reHomePassengers(held);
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
                        drained.add(stored.entity);
                    }
                }
            }
        }
        return drained;
    }

    @Override
    public boolean holdsUuid(UUID uuid) {
        return heldPerUuid.containsKey(uuid);
    }

    @Override
    public boolean restore(int id, long spawnNumber, Object key, int count) {
        Held<P, V, E> held = byId.get(id);
        if (held == null || held.spawnNumber != spawnNumber) {
            return false;
        }
        int dataId = itemDataId;
        V value = held.synced.get(dataId);
        if (value == null || !emptied.test(value)) {
            return false;
        }
        return held.synced.replace(dataId, value, restoredItem.value(dataId, ((List<?>) key).get(0), count));
    }

    @Override
    public int mobFacts(int id, long spawnNumber) {
        Held<P, V, E> held = byId.get(id);
        if (held == null || held.spawnNumber != spawnNumber) {
            return 0;
        }
        int facts = mobFacts.of(held.spawn, held.synced, held.equipment,
                Objects.requireNonNull(mobDataIds, "a removal stores the data ids before its event is appended"));
        return held.leashHolderId != 0 || collectors.contains(held.uuid) ? facts | StayPut.KEEP_SIGN : facts;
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
                carts.drop(id, held.spawnNumber);
                removalPoll.drained(id, held.spawnNumber);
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
        PacketEntity<P, V, E> entity = stored.entity;
        storedByChunk.computeIfPresent(stored.dimension, (dimension, storedChunks) -> {
            IntSet chunkIds = storedChunks.get(entity.chunkPos());
            chunkIds.remove(id);
            if (chunkIds.isEmpty()) {
                storedChunks.remove(entity.chunkPos());
            }
            return storedChunks.isEmpty() ? null : storedChunks;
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

    private ItemFacts facts(Held<P, V, E> held, int count) {
        EntityPos pos = held.pos;
        return new ItemFacts(held.dimension, pos.x(), pos.y(), pos.z(), itemKey(held), count);
    }

    private @Nullable Object itemKey(Held<P, V, E> held) {
        Object stackKey = held.itemKey;
        if (stackKey == null) {
            return null;
        }
        int dataId = itemDataId;
        List<Object> key = new ArrayList<>();
        key.add(stackKey);
        for (Map.Entry<Integer, V> value : new TreeMap<>(held.synced).entrySet()) {
            if (value.getKey() != dataId) {
                key.add(ImmutableList.of(value.getKey(), innerValue.apply(value.getValue())));
            }
        }
        return ImmutableList.copyOf(key);
    }

    private static <P, V, E> PacketEntity<P, V, E> snapshot(int id, Held<P, V, E> held) {
        return new PacketEntity<>(id, held.uuid, held.chunkPos, held.pos, held.spawn,
                ImmutableList.copyOf(held.synced.values()), ImmutableList.copyOf(held.equipment.values()),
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
            // A proxy switch to another backend server keeps the download running, and that server's entity ids can
            // collide with ones still held, so a rider held for another dimension can belong to another world;
            // re-homing it would file it under the chunk of a vehicle held for the other dimension.
            if (rider != null && vehicle.dimension.equals(rider.dimension)) {
                rider.chunkPos = vehicle.chunkPos;
                rider.pos = new EntityPos(vehicle.pos.x(), vehicle.pos.y(), vehicle.pos.z(), rider.pos.yRot(),
                        rider.pos.xRot());
                rider.rider = true;
                pending.addElements(pending.size(), rider.passengers);
            }
        }
    }
}
