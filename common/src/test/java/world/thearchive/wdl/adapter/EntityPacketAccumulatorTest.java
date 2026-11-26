// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.core.EntityBudget;
import world.thearchive.wdl.core.EntityStreamEvent;
import world.thearchive.wdl.core.HopperArea;
import world.thearchive.wdl.core.HopperRule;
import world.thearchive.wdl.core.ItemCounts;
import world.thearchive.wdl.core.ItemFacts;
import world.thearchive.wdl.core.PlayerEntityIds;
import world.thearchive.wdl.core.RemovalPoll;
import world.thearchive.wdl.core.RemovalRules;
import world.thearchive.wdl.core.StayPut;
import world.thearchive.wdl.testsupport.LogCapture;

class EntityPacketAccumulatorTest {
    private static final UUID UUID_A = new UUID(0, 1);
    private static final UUID UUID_B = new UUID(0, 2);
    private static final UUID UUID_C = new UUID(0, 3);
    private static final long CHUNK = 100L;
    private static final long FAR = 200L;
    private static final long ELSEWHERE = 300L;
    private static final String OVERWORLD = "overworld";
    private static final String NETHER = "the_nether";
    private static final int DOWNLOADER = 50;
    private static final int NO_PLAYER = 77;
    private static final int OTHER_PLAYER = 30;
    private static final int ITEM_DATA = 8;
    private static final String STONE = "stone";
    private static final String LISTED_MOB = "living listed";
    private static final Object MOB_DATA_IDS = new Object();
    private static final int SETTLE_RUNS = 20;
    private static final HopperRule HOPPER_RULE = new HopperRule(new HopperArea(
            new double[][] { { 0.0, 0.6875, 0.0, 1.0, 2.0, 1.0 } }, new double[] { -0.5, 0.0, -0.5 },
            new double[] { -0.49, 0.0, -0.49, 0.49, 0.7, 0.49 }, 2.0, 96.0, 16.0));

    private static EntityPacketAccumulator<String, String, String> accumulator() {
        return accumulator(EntityBudget.ofBytes(Long.MAX_VALUE));
    }

    private static EntityPacketAccumulator<String, String, String> accumulator(EntityBudget budget) {
        return accumulator(budget, true);
    }

    private static EntityPacketAccumulator<String, String, String> accumulator(EntityBudget budget,
            boolean pickupRules) {
        return accumulator(budget, pickupRules, EntityPacketAccumulatorTest::kindOf);
    }

    private static EntityPacketAccumulator<String, String, String> accumulator(EntityBudget budget,
            boolean pickupRules, Function<String, RemovalRules.Kind> kinds) {
        PlayerEntityIds players = new PlayerEntityIds();
        players.login(DOWNLOADER);
        return new EntityPacketAccumulator<>(OVERWORLD, kinds, EntityPacketAccumulatorTest::isItem,
                EntityPacketAccumulatorTest::isHopperCart, EntityPacketAccumulatorTest::cartSpeedSquared,
                HOPPER_RULE, value -> value,
                (dataId, stackKey, count) -> "restored " + dataId + " " + stackKey + " " + count, value -> false,
                EntityPacketAccumulatorTest::mobFactsOf, budget, players, pickupRules);
    }

    private static EntityPacketAccumulator<String, TestValue, String> valueAccumulator() {
        PlayerEntityIds players = new PlayerEntityIds();
        players.login(DOWNLOADER);
        return new EntityPacketAccumulator<>(OVERWORLD, EntityPacketAccumulatorTest::kindOf,
                EntityPacketAccumulatorTest::isItem, EntityPacketAccumulatorTest::isHopperCart,
                EntityPacketAccumulatorTest::cartSpeedSquared, HOPPER_RULE, value -> value.inner,
                (dataId, stackKey, count) -> new TestValue(dataId, new TestStack(stackKey, count)),
                value -> value.inner instanceof TestStack && ((TestStack) value.inner).count == 0,
                EntityPacketAccumulatorTest::mobFactsOf, EntityBudget.ofBytes(Long.MAX_VALUE), players, true);
    }

    private static int mobFactsOf(String spawn, Map<Integer, ?> synced, Map<Integer, String> equipment,
            Object dataIds) {
        return dataIds == MOB_DATA_IDS && spawn.equals(LISTED_MOB) ? StayPut.LISTED : 0;
    }

    private static boolean isItem(String spawn) {
        return spawn.startsWith("item");
    }

    private static boolean isHopperCart(String spawn) {
        return spawn.startsWith("hopper-cart");
    }

    private static double cartSpeedSquared(String spawn) {
        if (!isHopperCart(spawn)) {
            throw new AssertionError("cartSpeedSquared asked of " + spawn + ", which is no hopper cart");
        }
        return spawn.endsWith("-rolling") ? 1.0 : 0.0;
    }

    private static RemovalRules.Kind kindOf(String spawn) {
        if (spawn.startsWith("living")) {
            return RemovalRules.Kind.LIVING;
        }
        if (spawn.startsWith("thrown")) {
            return RemovalRules.Kind.THROWN;
        }
        if (spawn.startsWith("firework")) {
            return RemovalRules.Kind.FIREWORK;
        }
        if (spawn.startsWith("item")) {
            return RemovalRules.Kind.ITEM;
        }
        if (spawn.startsWith("arrow")) {
            return RemovalRules.Kind.ARROW;
        }
        if (spawn.startsWith("xp-orb")) {
            return RemovalRules.Kind.XP_ORB;
        }
        return RemovalRules.Kind.OTHER;
    }

    private static void spawnAt(EntityPacketAccumulator<String, ?, String> accumulator, int id, UUID uuid,
            String spawn) {
        accumulator.spawn(id, uuid, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), spawn);
    }

    private static void keep(EntityPacketAccumulator<String, String, String> accumulator, int id) {
        noteRemoved(accumulator, id, 5.0f);
        accumulator.removalPoll().run();
    }

    private static void kill(EntityPacketAccumulator<String, String, String> accumulator, int id) {
        accumulator.recordEndSignal(id);
        noteRemoved(accumulator, id, 0.0f);
        accumulator.removalPoll().run();
    }

    private static void removeAndPoll(EntityPacketAccumulator<String, String, String> accumulator, int id) {
        noteRemoved(accumulator, id, EntityStreamEvent.HEALTH_UNKNOWN);
        accumulator.removalPoll().run();
    }

    private static void noteRemoved(EntityPacketAccumulator<String, ?, String> accumulator, int id, float health) {
        EntityStreamEvent event = accumulator.noteRemoved(id, health, null, 0.0, 0.0, 0, MOB_DATA_IDS);
        if (event != null) {
            accumulator.append(ImmutableList.of(event));
        }
    }

    @Test
    void aSpawnedEntityDrainsByItsChunk() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(7, UUID_A, CHUNK, new EntityPos(1.0, 64.0, 2.0, 0f, 0f), "spawn-packet");

        List<PacketEntity<String, String, String>> drained = accumulator.dropChunk(OVERWORLD, CHUNK);

        assertEquals(1, drained.size());
        assertEquals(UUID_A, drained.get(0).uuid(), "the save-layer UUID rides from the spawn");
        assertEquals("spawn-packet", drained.get(0).spawn(), "the spawn payload is held for reconstruction");
        assertTrue(drained.get(0).synced().isEmpty(), "no SetEntityData seen yet");
        assertEquals(ImmutableSet.of(), accumulator.chunks(OVERWORLD), "drained entries leave the accumulator");
        assertFalse(accumulator.dropChunk(OVERWORLD, CHUNK).size() > 0, "a re-drain of the same chunk yields nothing");
    }

    @Test
    void spawnSeedsThePositionOntoTheDrainRecord() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(7, UUID_A, CHUNK, new EntityPos(1.5, 64.0, 2.5, 45f, 10f), "spawn-packet");

        EntityPos pos = accumulator.dropChunk(OVERWORLD, CHUNK).get(0).pos();

        assertEquals(1.5, pos.x());
        assertEquals(64.0, pos.y());
        assertEquals(2.5, pos.z());
        assertEquals(45f, pos.yRot());
        assertEquals(10f, pos.xRot());
    }

    @Test
    void syncedValuesMergeByKeyWithTheLatestWinning() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(7, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "spawn-packet");
        accumulator.recordData(7, 8, "item=apple");
        accumulator.recordData(7, 9, "rotation=2");
        accumulator.recordData(7, 8, "item=sword");

        List<String> synced = accumulator.dropChunk(OVERWORLD, CHUNK).get(0).synced();

        assertEquals(2, synced.size(), "one value per accessor id, not one per packet");
        assertTrue(synced.contains("item=sword"), "the latest value for an accessor wins");
        assertTrue(synced.contains("rotation=2"));
        assertFalse(synced.contains("item=apple"), "the superseded value is gone");
    }

    @Test
    void equipmentMergesBySlotWithTheLatestWinning() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(7, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "mob");
        accumulator.recordEquipment(7, 0, "head=helmet");
        accumulator.recordEquipment(7, 1, "chest=plate");
        accumulator.recordEquipment(7, 0, "head=crown");

        List<String> equipment = accumulator.dropChunk(OVERWORLD, CHUNK).get(0).equipment();

        assertEquals(2, equipment.size(), "one value per slot, not one per packet");
        assertTrue(equipment.contains("head=crown"), "the latest value for a slot wins");
        assertTrue(equipment.contains("chest=plate"));
        assertFalse(equipment.contains("head=helmet"), "the superseded slot value is gone");
    }

    @Test
    void passengersAreReplacedWholesale() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(7, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "vehicle");
        accumulator.recordPassengers(7, new int[] { 10, 11 });
        accumulator.recordPassengers(7, new int[] { 12 });

        assertArrayEquals(new int[] { 12 }, accumulator.dropChunk(OVERWORLD, CHUNK).get(0).passengers());
    }

    @Test
    void theLeashHolderIsRecordedAndDefaultsToNone() {
        EntityPacketAccumulator<String, String, String> unleashed = accumulator();
        unleashed.spawn(7, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "mob");
        assertEquals(0, unleashed.dropChunk(OVERWORLD, CHUNK).get(0).leashHolderId(), "no link seen, no leash");

        EntityPacketAccumulator<String, String, String> leashed = accumulator();
        leashed.spawn(7, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "mob");
        leashed.recordLeash(7, 42);
        assertEquals(42, leashed.dropChunk(OVERWORLD, CHUNK).get(0).leashHolderId());
    }

    @Test
    void aRepositionedEntityReHomesToTheChunkItEndsIn() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(7, UUID_A, CHUNK, new EntityPos(1.0, 64.0, 2.0, 0f, 0f), "mob");

        accumulator.reposition(7, FAR, new EntityPos(300.0, 70.0, 305.0, 90f, 5f));

        assertEquals(ImmutableSet.of(FAR), accumulator.chunks(OVERWORLD), "re-homed to the new chunk");
        assertTrue(accumulator.dropChunk(OVERWORLD, CHUNK).isEmpty(), "no longer drains from the old chunk");
        EntityPos pos = accumulator.dropChunk(OVERWORLD, FAR).get(0).pos();
        assertEquals(300.0, pos.x(), "the final position rides the drain record");
        assertEquals(305.0, pos.z());
        assertEquals(90f, pos.yRot());
    }

    @Test
    void positionOfReturnsTheCurrentPositionAndNullForUnknown() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(7, UUID_A, CHUNK, new EntityPos(1.0, 64.0, 2.0, 30f, 0f), "mob");

        EntityPos pos = accumulator.positionOf(7);
        assertEquals(1.0, pos.x());
        assertEquals(2.0, pos.z());
        assertEquals(30f, pos.yRot());
        assertNull(accumulator.positionOf(8), "an unspawned id has no position");
    }

    @Test
    void postSpawnPacketsForAnUnknownIdAreIgnored() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.recordData(7, 8, "item=apple");
        accumulator.recordEquipment(7, 0, "head=helmet");
        accumulator.recordPassengers(7, new int[] { 10 });
        accumulator.recordLeash(7, 42);
        accumulator.reposition(7, FAR, new EntityPos(1, 1, 1, 0f, 0f));

        assertEquals(ImmutableSet.of(), accumulator.chunks(OVERWORLD), "no spawn, no entry");
        assertNull(accumulator.positionOf(7));
    }

    @Test
    void tracksReportsWhetherAnIdHasBeenSpawned() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(7, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "spawn-packet");

        assertTrue(accumulator.tracks(7), "a spawned id is tracked");
        assertFalse(accumulator.tracks(8), "an unspawned id is not");
    }

    @Test
    void drainingOneChunkLeavesTheOthersIntact() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(1, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "in-chunk");
        accumulator.spawn(2, UUID_B, FAR, new EntityPos(0, 0, 0, 0f, 0f), "other-chunk");

        assertEquals(ImmutableSet.of(CHUNK, FAR), accumulator.chunks(OVERWORLD));
        assertEquals(1, accumulator.dropChunk(OVERWORLD, CHUNK).size(), "only the drained chunk");
        assertEquals(ImmutableSet.of(FAR), accumulator.chunks(OVERWORLD), "the other chunk is still held");
    }

    @Test
    void settingPassengersReHomesTheRidersToTheVehiclesChunk() {
        // A rider is positioned client-side at its vehicle, so the server need not move it; left alone its accumulated
        // chunk would lag the vehicle and they would drain in different batches and fail to nest.
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(1, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "vehicle");
        accumulator.spawn(2, UUID_B, FAR, new EntityPos(0, 0, 0, 0f, 0f), "rider"); // a different chunk at spawn

        accumulator.recordPassengers(1, new int[] { 2 });

        assertEquals(ImmutableSet.of(CHUNK), accumulator.chunks(OVERWORLD), "the rider joined the vehicle's chunk");
        assertEquals(2, accumulator.dropChunk(OVERWORLD, CHUNK).size(), "vehicle and rider drain in one batch");
    }

    @Test
    void movingTheVehicleCarriesItsRidersToTheNewChunk() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(1, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "vehicle");
        accumulator.spawn(2, UUID_B, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "rider");
        accumulator.recordPassengers(1, new int[] { 2 });

        accumulator.reposition(1, FAR, new EntityPos(300, 64, 305, 0f, 0f));

        assertEquals(ImmutableSet.of(FAR), accumulator.chunks(OVERWORLD),
                "the rider followed the vehicle to the new chunk");
        assertEquals(2, accumulator.dropChunk(OVERWORLD, FAR).size(), "vehicle and rider still drain together");
    }

    @Test
    void aPassengerArrivingAfterItsVehiclesSetPassengersIsNotReHomed() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(1, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "vehicle");
        accumulator.recordPassengers(1, new int[] { 2 });
        accumulator.spawn(2, UUID_B, FAR, new EntityPos(0, 0, 0, 0f, 0f), "rider");

        assertEquals(ImmutableSet.of(CHUNK, FAR), accumulator.chunks(OVERWORLD),
                "the late rider is not re-homed to the vehicle");
        assertEquals(1, accumulator.dropChunk(OVERWORLD, CHUNK).size(), "only the vehicle drains from its chunk");
        assertEquals(1, accumulator.dropChunk(OVERWORLD, FAR).size(), "the rider drains standalone from its own chunk");
    }

    @Test
    void aRiderTwoLevelsDeepFollowsTheStackToTheVehiclesChunk() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(1, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "minecart");
        accumulator.spawn(2, UUID_B, FAR, new EntityPos(0, 0, 0, 0f, 0f), "mount");
        accumulator.spawn(3, new UUID(0, 3), FAR, new EntityPos(0, 0, 0, 0f, 0f), "rider");
        accumulator.recordPassengers(2, new int[] { 3 }); // the inner seat first, or one level would reach it anyway

        accumulator.recordPassengers(1, new int[] { 2 });

        assertEquals(ImmutableSet.of(CHUNK), accumulator.chunks(OVERWORLD),
                "the whole stack joined the vehicle's chunk");
        List<PacketEntity<String, String, String>> drained = accumulator.dropChunk(OVERWORLD, CHUNK);
        assertEquals(3, drained.size(), "so all three drain in one batch and nest");
        // The mount's list is one id long, which is the shape that lets a worklist wrapping the held array rather than
        // copying it overwrite the vehicle's own passengers in place with its rider's.
        assertArrayEquals(new int[] { 2 }, passengersOf(drained, 1), "the walk left the vehicle's own list alone");
        assertArrayEquals(new int[] { 3 }, passengersOf(drained, 2), "and the mount's, which it walked through");
    }

    @Test
    void everyRiderOfOneVehicleFollowsIt() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(1, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "boat");
        accumulator.spawn(2, UUID_B, FAR, new EntityPos(0, 0, 0, 0f, 0f), "mount");
        accumulator.spawn(3, new UUID(0, 3), FAR, new EntityPos(0, 0, 0, 0f, 0f), "first rider");
        accumulator.spawn(4, new UUID(0, 4), FAR, new EntityPos(0, 0, 0, 0f, 0f), "second rider");
        accumulator.recordPassengers(2, new int[] { 3, 4 });

        accumulator.recordPassengers(1, new int[] { 2 });

        assertEquals(ImmutableSet.of(CHUNK), accumulator.chunks(OVERWORLD), "both riders joined the vehicle's chunk");
        assertEquals(4, accumulator.dropChunk(OVERWORLD, CHUNK).size(), "so all four drain in one batch");
    }

    private static int[] passengersOf(List<PacketEntity<String, String, String>> drained, int id) {
        return drained.stream().filter(entity -> entity.id() == id).findFirst().get().passengers();
    }

    @Test
    void aPassengerCycleTerminates() throws Exception {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(1, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "vehicle");
        accumulator.spawn(2, UUID_B, CHUNK, new EntityPos(0, 0, 0, 30f, 0f), "rider");
        accumulator.recordPassengers(1, new int[] { 2 });

        // A lost cycle guard spins forever: a same-thread call hangs the gate, a non-daemon thread outlives
        // the suite, and a JUnit Timeout is same-thread by default so it is not read until the method returns.
        Thread walk = new Thread(() -> {
            accumulator.recordPassengers(2, new int[] { 1 }); // the rider names its own vehicle back
            accumulator.reposition(1, FAR, new EntityPos(300, 64, 305, 0f, 0f));
        });
        walk.setDaemon(true);
        walk.start();
        walk.join(10_000);

        assertFalse(walk.isAlive(), "each id is re-homed once and the walk ends");
        assertPosition(new EntityPos(300, 64, 305, 30f, 0f), accumulator.positionOf(2), "the rider");
        assertPosition(new EntityPos(300, 64, 305, 0f, 0f), accumulator.positionOf(1), "the vehicle as it was");
        assertEquals(ImmutableSet.of(FAR), accumulator.chunks(OVERWORLD),
                "and the cycle re-homes to the vehicle's chunk");
        assertEquals(2, accumulator.dropChunk(OVERWORLD, FAR).size(), "both still drain together");
    }

    @Test
    void aReusedIdReplacesThePriorEntityAndClearsAllItsState() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(7, UUID_A, CHUNK, new EntityPos(1, 1, 1, 0f, 0f), "old");
        accumulator.recordData(7, 8, "item=apple");
        accumulator.recordEquipment(7, 0, "head=helmet");
        accumulator.recordPassengers(7, new int[] { 10 });
        accumulator.recordLeash(7, 42);
        accumulator.spawn(7, UUID_B, CHUNK, new EntityPos(2, 2, 2, 0f, 0f), "new");

        PacketEntity<String, String, String> drained = accumulator.dropChunk(OVERWORLD, CHUNK).get(0);

        assertEquals(UUID_B, drained.uuid(), "the latest spawn's UUID");
        assertEquals("new", drained.spawn());
        assertTrue(drained.synced().isEmpty(), "the prior synced item did not carry over");
        assertTrue(drained.equipment().isEmpty(), "the prior equipment did not carry over");
        assertEquals(0, drained.passengers().length, "the prior passengers did not carry over");
        assertEquals(0, drained.leashHolderId(), "the prior leash did not carry over");
    }

    @Test
    void aSpawnPastTheBudgetIsSkippedAndAddsNoCount() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator(EntityBudget.ofBytes(2 * 1_024L));
        spawnAt(accumulator, 1, UUID_A, "living");
        spawnAt(accumulator, 2, UUID_B, "living");
        assertEquals(0, accumulator.entitiesSkipped(), "two records reach the budget without passing it");

        accumulator.dropped().add(UUID_C);
        spawnAt(accumulator, 3, UUID_C, "living");

        assertFalse(accumulator.tracks(3), "the spawn at the budget is skipped");
        assertEquals(1, accumulator.entitiesSkipped());
        assertFalse(accumulator.holdsUuid(UUID_C), "a skipped spawn adds no count");
        assertEquals(3, accumulator.spawnCount(), "the fed-spawn tally counts the skipped spawn as received");
        accumulator.removalPoll().run();
        assertFalse(accumulator.dropped().contains(UUID_C), "a skipped spawn still appends its event");
    }

    @Test
    void anIdAlreadyHeldIsNotSkippedAtTheBudget() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator(EntityBudget.ofBytes(2 * 1_024L));
        spawnAt(accumulator, 1, UUID_A, "living");
        spawnAt(accumulator, 2, UUID_C, "living");

        accumulator.spawn(2, UUID_B, FAR, new EntityPos(2, 2, 2, 0f, 0f), "replacement");

        assertEquals(0, accumulator.entitiesSkipped(), "a reused id is a replacement, not growth");
        assertTrue(accumulator.tracks(2));
        List<PacketEntity<String, String, String>> drained = accumulator.dropChunk(OVERWORLD, FAR);
        assertEquals(1, drained.size(), "the replacement re-homed to its new chunk");
        assertEquals(2, drained.get(0).id());
        assertEquals(UUID_B, drained.get(0).uuid());
    }

    @Test
    void anIdInTheStoreIsNotSkippedAtTheBudget() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator(EntityBudget.ofBytes(1_024L + 640L));
        spawnAt(accumulator, 1, UUID_A, "living");
        keep(accumulator, 1);
        spawnAt(accumulator, 2, UUID_B, "living");

        spawnAt(accumulator, 1, UUID_A, "living");

        assertEquals(0, accumulator.entitiesSkipped(), "the entity came back, so its id is not a new one");
        kill(accumulator, 1);
        assertFalse(accumulator.tracks(1), "and its kill is seen");
    }

    @Test
    void storeCopiesWeighLessThanHeldRecordsAtTheBudget() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator(EntityBudget.ofBytes(2 * 1_024L));
        spawnAt(accumulator, 1, UUID_A, "living");
        spawnAt(accumulator, 2, UUID_B, "living");
        keep(accumulator, 1);
        keep(accumulator, 2);

        spawnAt(accumulator, 3, UUID_C, "living");
        assertEquals(0, accumulator.entitiesSkipped(), "two copies weigh 1,280 bytes, where two records weigh 2,048");

        spawnAt(accumulator, 4, new UUID(0, 4), "living");
        assertEquals(1, accumulator.entitiesSkipped(), "two copies and a record weigh 2,304 bytes");
    }

    @Test
    void anEntityOfOneDimensionIsInvisibleToTheSameChunkKeyInAnother() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(1, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "left-behind");
        accumulator.enterDimension(NETHER);
        accumulator.spawn(2, UUID_B, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "just-arrived");

        List<PacketEntity<String, String, String>> entered = accumulator.dropChunk(NETHER, CHUNK);

        assertEquals(1, entered.size(), "only the entity announced in the dimension being read");
        assertEquals(UUID_B, entered.get(0).uuid());
        assertEquals(ImmutableSet.of(CHUNK), accumulator.chunks(OVERWORLD),
                "the entity of the other dimension is held");
        assertEquals(UUID_A, accumulator.dropChunk(OVERWORLD, CHUNK).get(0).uuid(),
                "and drains under the dimension it was announced in, which is the folder it belongs in");
    }

    @Test
    void aRespawnIntoTheSameDimensionOrphansNothing() {
        // A death sends the same dimension marker a portal does.
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(1, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "mob");

        accumulator.enterDimension(OVERWORLD);

        assertEquals(ImmutableSet.of(CHUNK), accumulator.chunks(OVERWORLD), "the held entity is still this world's");
        assertEquals(1, accumulator.dropChunk(OVERWORLD, CHUNK).size());
    }

    @Test
    void everyDimensionHeldForIsReportedSoTheFinishCanSettleThemSeparately() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(1, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "this-world");
        accumulator.enterDimension(NETHER);
        accumulator.spawn(2, UUID_B, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "other-world");
        accumulator.spawn(3, new UUID(0, 3), FAR, new EntityPos(0, 0, 0, 0f, 0f), "other-world-elsewhere");

        assertEquals(ImmutableSet.of(OVERWORLD, NETHER), accumulator.heldDimensions(),
                "both worlds are named, so neither can be settled by the other's captured positions");
        assertEquals(ImmutableSet.of(CHUNK, FAR), accumulator.chunks(NETHER), "and each names only its own chunks");
        assertEquals(1, accumulator.dropChunk(NETHER, CHUNK).size(), "draining one leaves the other world alone");
        assertEquals(ImmutableSet.of(CHUNK), accumulator.chunks(OVERWORLD));
        assertEquals(ImmutableSet.of(OVERWORLD, NETHER), accumulator.heldDimensions(),
                "the nether still holds its other chunk, so it is still named");
    }

    @Test
    void aRiderHeldForAnotherDimensionIsNotReHomedToTheVehicle() {
        // A proxy switching the player to another backend server reaches the client as a respawn the download follows,
        // and that server numbers its entities from its own counter, so a vehicle can name a passenger id still held
        // for an entity of the world the player left. Where the two worlds' dimension ids differ, re-homing on the id
        // alone would move that entity to a chunk position taken from the other world.
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(1, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "vehicle");
        // This world's entity is seated under the recycled id, so descending past that id would re-home an
        // entity of this world from a passenger list belonging to another one.
        accumulator.spawn(3, new UUID(0, 3), ELSEWHERE, new EntityPos(0, 0, 0, 0f, 0f), "this world, seated below");
        accumulator.enterDimension(NETHER);
        accumulator.spawn(2, UUID_B, FAR, new EntityPos(0, 0, 0, 0f, 0f), "recycled id, another world");
        accumulator.recordPassengers(2, new int[] { 3 });

        accumulator.recordPassengers(1, new int[] { 2 });

        assertEquals(ImmutableSet.of(FAR), accumulator.chunks(NETHER),
                "the entity of the other world kept its own chunk");
        assertEquals(ImmutableSet.of(CHUNK, ELSEWHERE), accumulator.chunks(OVERWORLD),
                "and the walk stopped at it rather than reaching through it");
        assertEquals(1, accumulator.dropChunk(OVERWORLD, CHUNK).size(), "so the vehicle drains alone");
    }

    @Test
    void aRiderTakesItsVehiclesPositionWithItsOwnRotation() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(1, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "vehicle");
        accumulator.spawn(2, UUID_B, CHUNK, new EntityPos(5, 1, 5, 30f, 10f), "rider");

        accumulator.recordPassengers(1, new int[] { 2 });
        assertPosition(new EntityPos(0, 0, 0, 30f, 10f), accumulator.positionOf(2),
                "the passengers packet seats it at its vehicle");

        accumulator.reposition(1, FAR, new EntityPos(300, 64, 305, 90f, 5f));
        assertPosition(new EntityPos(300, 64, 305, 30f, 10f), accumulator.positionOf(2),
                "the vehicle's move carries it along, with its own rotation");

        noteRemoved(accumulator, 1, EntityStreamEvent.HEALTH_UNKNOWN);

        assertPosition(new EntityPos(300, 64, 305, 30f, 10f), accumulator.positionOf(2),
                "and the vehicle's removal leaves it there");
    }

    @Test
    void theReHomeHandsTheVehiclesPositionDownTheStackButNotToAnotherDimension() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(1, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "vehicle");
        accumulator.spawn(2, UUID_B, CHUNK, new EntityPos(0, 0, 0, 30f, 0f), "mount");
        accumulator.spawn(3, UUID_C, CHUNK, new EntityPos(0, 0, 0, 60f, 0f), "rider of the mount");
        accumulator.enterDimension(NETHER);
        accumulator.spawn(4, new UUID(0, 4), FAR, new EntityPos(7, 7, 7, 0f, 0f), "recycled id, another world");
        accumulator.recordPassengers(2, new int[] { 3 });
        accumulator.recordPassengers(1, new int[] { 2, 4 });
        accumulator.reposition(1, ELSEWHERE, new EntityPos(300, 64, 305, 0f, 0f));

        assertPosition(new EntityPos(300, 64, 305, 30f, 0f), accumulator.positionOf(2), "the mount");
        assertPosition(new EntityPos(300, 64, 305, 60f, 0f), accumulator.positionOf(3), "the rider of the mount");
        assertPosition(new EntityPos(7, 7, 7, 0f, 0f), accumulator.positionOf(4),
                "the entity held for another dimension keeps its own");
    }

    @Test
    void holdsUuidSeesHeldFrame() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(7, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "spawn-packet");

        assertTrue(accumulator.holdsUuid(UUID_A));
        assertFalse(accumulator.holdsUuid(UUID_B));
    }

    @Test
    void aKilledEntityLeavesOnThePoll() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "living");
        accumulator.recordEndSignal(7);
        noteRemoved(accumulator, 7, 0.0f);

        accumulator.removalPoll().run();

        assertFalse(accumulator.tracks(7));
        assertEquals(1, accumulator.removalPoll().deathDrops());
        assertTrue(accumulator.dropped().contains(UUID_A), "the dropped entity is remembered");
        assertTrue(accumulator.dropChunk(OVERWORLD, CHUNK).isEmpty(), "so it is never written");
    }

    @Test
    void anEntityThatOnlyLeftViewStaysHeld() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "living");
        noteRemoved(accumulator, 7, 0.0f);

        accumulator.removalPoll().run();

        assertTrue(accumulator.tracks(7), "a removal with no end signal is not a death");
        assertEquals(0, accumulator.removalPoll().deathDrops());
        assertEquals(0, accumulator.removalPoll().projectileDrops());
        assertEquals(1, accumulator.dropChunk(OVERWORLD, CHUNK).size(), "and the entity is still written");
    }

    @Test
    void nothingLeavesBeforeThePoll() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "living");
        accumulator.recordEndSignal(7);

        noteRemoved(accumulator, 7, 0.0f);

        assertTrue(accumulator.tracks(7), "only the poll removes a record");
    }

    @Test
    void anEndSignalEndsThrownEntitiesAndBurstEndsFireworks() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "thrown");
        spawnAt(accumulator, 8, UUID_B, "firework");
        accumulator.recordEndSignal(7);
        accumulator.recordBurstSignal(8);
        noteRemoved(accumulator, 7, EntityStreamEvent.HEALTH_UNKNOWN);
        noteRemoved(accumulator, 8, EntityStreamEvent.HEALTH_UNKNOWN);

        accumulator.removalPoll().run();

        assertFalse(accumulator.tracks(7));
        assertFalse(accumulator.tracks(8));
        assertEquals(2, accumulator.removalPoll().projectileDrops());
    }

    @Test
    void theMarksDieWithTheRecordTheNextSpawnReplaces() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "living");
        accumulator.recordEndSignal(7);
        spawnAt(accumulator, 7, UUID_A, "living");
        noteRemoved(accumulator, 7, 0.0f);
        spawnAt(accumulator, 8, UUID_B, "firework");
        accumulator.recordBurstSignal(8);
        spawnAt(accumulator, 8, UUID_B, "firework");
        noteRemoved(accumulator, 8, EntityStreamEvent.HEALTH_UNKNOWN);

        accumulator.removalPoll().run();

        assertTrue(accumulator.tracks(7), "the new record carries no end signal");
        assertEquals(0, accumulator.removalPoll().deathDrops());
        assertTrue(accumulator.tracks(8), "the new record carries no burst signal");
        assertEquals(0, accumulator.removalPoll().projectileDrops());
    }

    @Test
    void aRemovalQueuedBeforeTheRespawnDoesNotDropTheNewRecord() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "living");
        accumulator.recordEndSignal(7);
        noteRemoved(accumulator, 7, 0.0f);
        spawnAt(accumulator, 7, UUID_A, "living");

        accumulator.removalPoll().run();

        assertTrue(accumulator.tracks(7), "the removal named the record the respawn replaced");
        assertEquals(0, accumulator.removalPoll().deathDrops());
        assertFalse(accumulator.dropped().contains(UUID_A));
    }

    @Test
    void aUuidStillHeldUnderAnotherIdIsNotRememberedAsDropped() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "living");
        spawnAt(accumulator, 9, UUID_A, "living");
        accumulator.recordEndSignal(7);
        noteRemoved(accumulator, 7, 0.0f);

        accumulator.removalPoll().run();

        assertFalse(accumulator.tracks(7));
        assertTrue(accumulator.tracks(9));
        assertFalse(accumulator.dropped().contains(UUID_A), "a record still holds that UUID");
    }

    @Test
    void aRemovalOfAnIdNotHeldAppendsNothing() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        noteRemoved(accumulator, 99, 0.0f);

        accumulator.removalPoll().run();

        assertEquals(0, accumulator.removalPoll().polled());
    }

    @Test
    void aSpawnTakesItsUuidOutOfTheRememberedDrops() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.dropped().add(UUID_A);
        spawnAt(accumulator, 7, UUID_A, "living");

        accumulator.removalPoll().run();

        assertFalse(accumulator.dropped().contains(UUID_A));
        assertEquals(1, accumulator.removalPoll().polled());
    }

    @Test
    void theRecordIsRemovedOnlyUnderItsOwnSpawnNumber() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "living");
        long spawnNumber = accumulator.spawnCount();

        assertFalse(accumulator.remove(7, spawnNumber + 1), "another spawn number names another record");
        assertTrue(accumulator.tracks(7));
        assertTrue(accumulator.remove(7, spawnNumber));
        assertFalse(accumulator.tracks(7));
        assertFalse(accumulator.remove(7, spawnNumber), "a record is removed once");
    }

    @Test
    void theKindComesFromTheHeldSpawn() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "thrown");
        long spawnNumber = accumulator.spawnCount();

        assertEquals(RemovalRules.Kind.THROWN, accumulator.kindOf(7, spawnNumber));
        assertEquals(RemovalRules.Kind.OTHER, accumulator.kindOf(7, spawnNumber + 1), "not the record of that number");
        assertEquals(RemovalRules.Kind.OTHER, accumulator.kindOf(8, spawnNumber), "no record under that id");
    }

    @Test
    void theLatestSyncedValueIsReadBack() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "living");
        accumulator.recordData(7, 3, "a");
        accumulator.recordData(7, 3, "b");

        assertEquals("b", accumulator.syncedValue(7, 3));
        assertNull(accumulator.syncedValue(7, 4), "no value for that key");
        assertNull(accumulator.syncedValue(8, 3), "no record under that id");
    }

    @Test
    void theCountFollowsEachPutReplaceAndRemove() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "living");
        assertTrue(accumulator.holdsUuid(UUID_A));

        spawnAt(accumulator, 7, UUID_B, "living");
        assertFalse(accumulator.holdsUuid(UUID_A), "the replaced record's UUID is counted down");
        assertTrue(accumulator.holdsUuid(UUID_B));

        assertTrue(accumulator.remove(7, accumulator.spawnCount()));
        assertFalse(accumulator.holdsUuid(UUID_A));
        assertFalse(accumulator.holdsUuid(UUID_B), "the removed record's UUID is counted down");
    }

    @Test
    void aUuidHeldUnderTwoIdsIsCountedTwice() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "living");
        long firstSpawnNumber = accumulator.spawnCount();
        spawnAt(accumulator, 9, UUID_A, "living");

        accumulator.remove(7, firstSpawnNumber);
        assertTrue(accumulator.holdsUuid(UUID_A), "the record under the other id still carries it");

        accumulator.remove(9, accumulator.spawnCount());
        assertFalse(accumulator.holdsUuid(UUID_A));
    }

    @Test
    void theCountFollowsEveryDrain() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "living");
        accumulator.dropChunk(OVERWORLD, CHUNK);
        assertFalse(accumulator.holdsUuid(UUID_A), "a chunk drain counts down");
    }

    @Test
    void aKeptRecordMovesToTheStoreAndStaysHeld() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "living");

        keep(accumulator, 7);

        assertTrue(accumulator.tracks(7));
        assertTrue(accumulator.holdsUuid(UUID_A), "a stored copy is still held");
        assertEquals(1, accumulator.storedCount());
        assertEquals(0, accumulator.heldCount(), "it left the records in view");
        assertNull(accumulator.positionOf(7), "a stored entity gets no moves");
        assertTrue(accumulator.chunks(OVERWORLD).contains(CHUNK), "its chunk is still named");
    }

    @Test
    void aKeepOfTheReplacedRecordDoesNothing() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "living");

        accumulator.kept(7, accumulator.spawnCount() + 1);

        assertEquals(0, accumulator.storedCount());
        assertEquals(1, accumulator.heldCount());
    }

    @Test
    void aDrainReturnsTheChunksStoreCopiesWithItsHeldRecords() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "living");
        spawnAt(accumulator, 8, UUID_B, "living");
        keep(accumulator, 7);

        List<PacketEntity<String, String, String>> drained = accumulator.dropChunk(OVERWORLD, CHUNK);

        assertEquals(ImmutableSet.of(7, 8), idsOf(drained), "the store copy drains with the record in view");
        assertEquals(2, drained.size());
        assertFalse(accumulator.tracks(7));
        assertFalse(accumulator.tracks(8));
        assertEquals(0, accumulator.storedCount());
        assertFalse(accumulator.holdsUuid(UUID_A), "a written copy is counted down");
        assertFalse(accumulator.holdsUuid(UUID_B));
    }

    @Test
    void aStoreCopyIsDiscardedWhenTheRecordOfItsIdIsDropped() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "living");
        keep(accumulator, 7);
        spawnAt(accumulator, 7, UUID_A, "living");

        kill(accumulator, 7);

        assertFalse(accumulator.tracks(7), "the kill takes the older copy with the record");
        assertEquals(0, accumulator.storedCount());
        assertEquals(1, accumulator.replacedCopies());
        assertFalse(accumulator.holdsUuid(UUID_A));
        assertTrue(accumulator.dropped().contains(UUID_A), "so the poll sees no copy left and remembers the drop");
    }

    @Test
    void aStoreCopyIsDiscardedWhenTheRecordOfItsIdIsDrained() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "living");
        keep(accumulator, 7);
        accumulator.spawn(7, UUID_A, FAR, new EntityPos(0, 0, 0, 0f, 0f), "living");

        List<PacketEntity<String, String, String>> drained = accumulator.dropChunk(OVERWORLD, FAR);

        assertEquals(1, drained.size());
        assertEquals(7, drained.get(0).id());
        assertFalse(accumulator.chunks(OVERWORLD).contains(CHUNK), "the older copy left its own chunk with it");
        assertEquals(1, accumulator.replacedCopies());
    }

    @Test
    void aStoreCopyIsDiscardedWhenItsIdIsHeldElsewhereAtTheDrain() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "older");
        keep(accumulator, 7);
        accumulator.spawn(7, UUID_A, FAR, new EntityPos(0, 0, 0, 0f, 0f), "newer");

        assertTrue(accumulator.dropChunk(OVERWORLD, CHUNK).isEmpty(), "the record in view is the newer state");
        assertEquals(1, accumulator.replacedCopies());
        assertTrue(accumulator.tracks(7));
        assertFalse(accumulator.chunks(OVERWORLD).contains(CHUNK));

        List<PacketEntity<String, String, String>> drained = accumulator.dropChunk(OVERWORLD, FAR);
        assertEquals(1, drained.size());
        assertEquals("newer", drained.get(0).spawn());
    }

    @Test
    void aSecondKeepReplacesTheFirstCopyOfItsId() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "older");
        keep(accumulator, 7);
        spawnAt(accumulator, 7, UUID_A, "newer");
        keep(accumulator, 7);

        assertEquals(1, accumulator.storedCount());
        assertEquals(1, accumulator.replacedCopies());
        assertTrue(accumulator.holdsUuid(UUID_A));
        List<PacketEntity<String, String, String>> drained = accumulator.dropChunk(OVERWORLD, CHUNK);
        assertEquals(1, drained.size());
        assertEquals("newer", drained.get(0).spawn());
        assertFalse(accumulator.holdsUuid(UUID_A));
    }

    @Test
    void chunksAndHeldDimensionsIncludeTheStore() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "living");
        accumulator.enterDimension(NETHER);
        accumulator.spawn(8, UUID_B, FAR, new EntityPos(0, 0, 0, 0f, 0f), "living");
        keep(accumulator, 7);
        keep(accumulator, 8);

        assertEquals(ImmutableSet.of(CHUNK), accumulator.chunks(OVERWORLD));
        assertEquals(ImmutableSet.of(FAR), accumulator.chunks(NETHER));
        assertEquals(ImmutableSet.of(OVERWORLD, NETHER), accumulator.heldDimensions());

        assertEquals(1, accumulator.dropChunk(OVERWORLD, CHUNK).size());
        assertEquals(1, accumulator.dropChunk(NETHER, FAR).size());
        assertEquals(ImmutableSet.of(), accumulator.chunks(OVERWORLD));
        assertEquals(ImmutableSet.of(), accumulator.chunks(NETHER));
        assertEquals(ImmutableSet.of(), accumulator.heldDimensions(), "an emptied store names no dimension");
    }

    @Test
    void aKeptVehicleWithRidersStaysHeld() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 1, UUID_A, "vehicle");
        spawnAt(accumulator, 2, UUID_B, "rider");
        accumulator.recordPassengers(1, new int[] { 2 });

        keep(accumulator, 1);

        assertEquals(2, accumulator.heldCount());
        assertEquals(0, accumulator.storedCount());
    }

    @Test
    void aKeptRiderStaysHeld() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 1, UUID_A, "vehicle");
        spawnAt(accumulator, 2, UUID_B, "rider");
        accumulator.recordPassengers(1, new int[] { 2 });

        keep(accumulator, 2);

        assertEquals(2, accumulator.heldCount());
        assertEquals(0, accumulator.storedCount());
        List<PacketEntity<String, String, String>> drained = accumulator.dropChunk(OVERWORLD, CHUNK);
        assertEquals(ImmutableSet.of(1, 2), idsOf(drained));
        assertArrayEquals(new int[] { 2 }, passengersOf(drained, 1), "the vehicle still names its rider");
    }

    @Test
    void theStoredPeakStaysAfterTheStoreShrinks() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "living");
        accumulator.spawn(8, UUID_B, FAR, new EntityPos(0, 0, 0, 0f, 0f), "living");
        keep(accumulator, 7);
        keep(accumulator, 8);

        accumulator.dropChunk(OVERWORLD, FAR);

        assertEquals(1, accumulator.storedCount());
        assertEquals(2, accumulator.storedPeak(), "the peak is the most copies stored at once, not the current size");
    }

    @Test
    void tracksAnswersForTheStoreCopy() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "living");

        keep(accumulator, 7);

        assertTrue(accumulator.tracks(7));
        assertNull(accumulator.positionOf(7));
    }

    @Test
    void aPlayersTakeRightBeforeTheRemovalDropsAnItem() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "item");

        accumulator.noteTake(7, DOWNLOADER, 1);
        removeAndPoll(accumulator, 7);

        assertEquals(1, accumulator.removalPoll().pickupDrops());
        assertFalse(accumulator.tracks(7));
        assertTrue(accumulator.dropped().contains(UUID_A), "the picked-up item is remembered");
    }

    @Test
    void aTakeByAnUnseenCollectorDropsNothing() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "item");

        accumulator.noteTake(7, NO_PLAYER, 1);
        removeAndPoll(accumulator, 7);

        assertTrue(accumulator.tracks(7), "a collector never seen as a player is no player");
        assertEquals(0, accumulator.removalPoll().pickupDrops());
        assertEquals(0, accumulator.removalPoll().latePickupDrops());
    }

    @Test
    void anotherPacketBetweenTakeAndRemovalLeavesOnlyTheLateRule() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "item");

        accumulator.noteTake(7, DOWNLOADER, 1);
        accumulator.noteOtherPacket();
        removeAndPoll(accumulator, 7);

        assertEquals(1, accumulator.removalPoll().latePickupDrops());
        assertEquals(0, accumulator.removalPoll().pickupDrops());
        assertFalse(accumulator.tracks(7));
    }

    @Test
    void aRemovalNamingSeveralIdsAfterTakeCarriesTheTakeOnlyForTheTakenId() {
        for (int[] order : new int[][] { { 1, 2 }, { 2, 1 } }) {
            EntityPacketAccumulator<String, String, String> accumulator = accumulator();
            spawnAt(accumulator, 1, UUID_A, "item");
            spawnAt(accumulator, 2, UUID_B, "item");

            accumulator.noteTake(2, DOWNLOADER, 1);
            for (int id : order) {
                noteRemoved(accumulator, id, EntityStreamEvent.HEALTH_UNKNOWN);
            }
            accumulator.removalPoll().run();

            String removalOrder = order[0] + " then " + order[1];
            assertEquals(1, accumulator.removalPoll().pickupDrops(), removalOrder);
            assertEquals(0, accumulator.removalPoll().latePickupDrops(), removalOrder);
            assertFalse(accumulator.tracks(2), removalOrder);
            assertTrue(accumulator.tracks(1), "the id not taken is kept: " + removalOrder);
            assertEquals(1, accumulator.storedCount(), removalOrder);
        }
    }

    @Test
    void aMarkEndsAfterTwoCountedTimePackets() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "item");
        spawnAt(accumulator, 8, UUID_B, "item");
        accumulator.noteTake(7, DOWNLOADER, 1);
        accumulator.noteTake(8, DOWNLOADER, 1);
        accumulator.noteOtherPacket();

        accumulator.noteGameTime(1000L);
        removeAndPoll(accumulator, 8);
        accumulator.noteGameTime(1020L);
        removeAndPoll(accumulator, 7);

        assertEquals(1, accumulator.removalPoll().latePickupDrops(), "one counted packet leaves the mark live");
        assertFalse(accumulator.tracks(8));
        assertTrue(accumulator.tracks(7), "the second counted packet ends the mark");
    }

    @Test
    void aMarkHoldsTheCountAtItsTake() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "item");
        spawnAt(accumulator, 8, UUID_B, "item");
        accumulator.noteGameTime(1000L);
        accumulator.noteGameTime(1020L);
        accumulator.noteGameTime(1040L);
        accumulator.noteTake(7, DOWNLOADER, 1);
        accumulator.noteTake(8, DOWNLOADER, 1);
        accumulator.noteOtherPacket();

        accumulator.noteGameTime(1060L);
        removeAndPoll(accumulator, 8);
        accumulator.noteGameTime(1080L);
        removeAndPoll(accumulator, 7);

        assertEquals(1, accumulator.removalPoll().latePickupDrops(), "one counted packet after the take");
        assertFalse(accumulator.tracks(8));
        assertTrue(accumulator.tracks(7), "the second counted packet after the take ends the mark");
    }

    @Test
    void aMarkEndsWhenGameTimeStepsBack() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "item");
        accumulator.noteGameTime(1000L);

        accumulator.noteTake(7, DOWNLOADER, 1);
        accumulator.noteOtherPacket();
        accumulator.noteGameTime(900L);
        removeAndPoll(accumulator, 7);

        assertTrue(accumulator.tracks(7));
        assertEquals(0, accumulator.removalPoll().latePickupDrops());
    }

    @Test
    void aNewSpawnForTheIdEndsTheMark() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "item-taken");

        accumulator.noteTake(7, DOWNLOADER, 1);
        accumulator.noteOtherPacket();
        spawnAt(accumulator, 7, UUID_B, "item-new");
        removeAndPoll(accumulator, 7);

        assertEquals(0, accumulator.removalPoll().latePickupDrops());
        List<PacketEntity<String, String, String>> drained = accumulator.dropChunk(OVERWORLD, CHUNK);
        assertEquals(1, drained.size());
        assertEquals("item-new", drained.get(0).spawn(), "the new record is held");
    }

    @Test
    void aTakeWhoseAmountDiffersFromTheStoredCountSetsNoMark() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "item");
        accumulator.recordServerCount(7, 10, null, ITEM_DATA);

        accumulator.noteTake(7, DOWNLOADER, 7);
        accumulator.noteOtherPacket();
        removeAndPoll(accumulator, 7);

        assertTrue(accumulator.tracks(7));
        assertEquals(0, accumulator.removalPoll().latePickupDrops());
    }

    @Test
    void aTakeWhoseAmountMatchesTheStoredCountSetsTheMark() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "item");
        accumulator.recordServerCount(7, 10, null, ITEM_DATA);

        accumulator.noteTake(7, DOWNLOADER, 10);
        accumulator.noteOtherPacket();
        removeAndPoll(accumulator, 7);

        assertEquals(1, accumulator.removalPoll().latePickupDrops());
        assertFalse(accumulator.tracks(7));
    }

    @Test
    void aTakeByCollectorThatIsNoPlayerLowersTheCountAndMarksNothing() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "item");
        accumulator.recordServerCount(7, 10, null, ITEM_DATA);

        accumulator.noteTake(7, NO_PLAYER, 4);
        accumulator.noteTake(7, DOWNLOADER, 6);
        accumulator.noteOtherPacket();
        removeAndPoll(accumulator, 7);

        assertEquals(1, accumulator.removalPoll().latePickupDrops(), "6 matches 10 less the mob's 4");
        assertFalse(accumulator.tracks(7));

        spawnAt(accumulator, 8, UUID_B, "item");
        accumulator.recordServerCount(8, 10, null, ITEM_DATA);
        accumulator.noteTake(8, NO_PLAYER, 4);
        removeAndPoll(accumulator, 8);

        assertTrue(accumulator.tracks(8), "a mob's take alone marks nothing");
        assertEquals(1, accumulator.removalPoll().latePickupDrops());
        assertEquals(0, accumulator.removalPoll().pickupDrops());
    }

    @Test
    void aCountOfZeroOrBelowLeavesTheAmountUntested() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "item");
        accumulator.recordServerCount(7, -56, null, ITEM_DATA);

        accumulator.noteTake(7, DOWNLOADER, 7);
        accumulator.noteOtherPacket();
        removeAndPoll(accumulator, 7);

        assertEquals(1, accumulator.removalPoll().latePickupDrops());
    }

    @Test
    void aTakeWithNoAmountIsPlayersTakeOfAnyCount() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "item");
        accumulator.recordServerCount(7, 10, null, ITEM_DATA);

        accumulator.noteTake(7, DOWNLOADER, ItemCounts.NO_AMOUNT);
        accumulator.noteOtherPacket();
        removeAndPoll(accumulator, 7);

        assertEquals(1, accumulator.removalPoll().latePickupDrops());
    }

    @Test
    void aRemovedPlayerNoLongerCollects() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.notePlayerSpawn(OTHER_PLAYER);
        noteRemoved(accumulator, OTHER_PLAYER, EntityStreamEvent.HEALTH_UNKNOWN);
        spawnAt(accumulator, 7, UUID_A, "item");

        accumulator.noteTake(7, OTHER_PLAYER, 1);
        removeAndPoll(accumulator, 7);

        assertTrue(accumulator.tracks(7));
        assertEquals(0, accumulator.removalPoll().pickupDrops());
    }

    @Test
    void aSpawnedPlayersTakeIsPlayersTake() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.notePlayerSpawn(OTHER_PLAYER);
        spawnAt(accumulator, 7, UUID_A, "item");

        accumulator.noteTake(7, OTHER_PLAYER, 1);
        removeAndPoll(accumulator, 7);

        assertEquals(1, accumulator.removalPoll().pickupDrops());
        assertFalse(accumulator.tracks(7));
    }

    @Test
    void aTakeForStoredCopyMarksNothing() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "item");
        keep(accumulator, 7);
        long polledBefore = accumulator.removalPoll().polled();

        accumulator.noteTake(7, DOWNLOADER, 1);
        accumulator.removalPoll().run();

        assertEquals(polledBefore, accumulator.removalPoll().polled(), "a take appends nothing");
        assertEquals(1, accumulator.storedCount());
        assertEquals(0, accumulator.heldCount());
        List<PacketEntity<String, String, String>> drained = accumulator.dropChunk(OVERWORLD, CHUNK);
        assertEquals(1, drained.size(), "the store's copy is still there");
        assertEquals(UUID_A, drained.get(0).uuid());
        assertEquals("item", drained.get(0).spawn());
    }

    @Test
    void aTakeForDrainedRecordIsNotJudged() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "item");

        accumulator.noteTake(7, DOWNLOADER, 1);
        accumulator.noteOtherPacket();
        List<PacketEntity<String, String, String>> drained = accumulator.dropChunk(OVERWORLD, CHUNK);
        removeAndPoll(accumulator, 7);

        assertEquals(1, drained.size());
        assertEquals(7, drained.get(0).id());
        assertEquals(1, accumulator.removalPoll().polled(), "only the spawn reaches the poll");
        assertEquals(0, accumulator.removalPoll().latePickupDrops());
    }

    @Test
    void noPickupIsDroppedWhenThePickupRulesAreOff() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator(EntityBudget.ofBytes(Long.MAX_VALUE),
                false);
        spawnAt(accumulator, 7, UUID_A, "item");

        accumulator.noteTake(7, DOWNLOADER, 1);
        removeAndPoll(accumulator, 7);

        assertTrue(accumulator.tracks(7));
        assertEquals(0, accumulator.removalPoll().pickupDrops());
        assertEquals(0, accumulator.removalPoll().latePickupDrops());
    }

    @Test
    void holdsUuidAgreesWithTheWalkAcrossRandomOperations() {
        long seed = 20_261_116L;
        Random random = new Random(seed);
        long[] chunks = { CHUNK, FAR, ELSEWHERE, 400L };
        UUID[] uuids = new UUID[16];
        for (int index = 0; index < uuids.length; index++) {
            uuids[index] = new UUID(2, index);
        }
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        Map<Integer, ModelRecord> held = new HashMap<>();
        Map<Integer, ModelRecord> stored = new HashMap<>();
        for (int step = 0; step < 100_000; step++) {
            int id = random.nextInt(64);
            int operation = random.nextInt(9);
            if (operation < 4) {
                ModelRecord record = new ModelRecord(uuids[random.nextInt(uuids.length)],
                        chunks[random.nextInt(chunks.length)]);
                accumulator.spawn(id, record.uuid, record.chunk, new EntityPos(0, 0, 0, 0f, 0f), "living");
                held.put(id, record);
            } else if (operation == 4) {
                kill(accumulator, id);
                if (held.remove(id) != null) {
                    stored.remove(id);
                }
            } else if (operation < 7) {
                keep(accumulator, id);
                ModelRecord record = held.get(id);
                if (record != null && record.passengers.length == 0 && !record.rider) {
                    held.remove(id);
                    stored.put(id, record);
                }
            } else if (operation == 7) {
                int[] riders = new int[random.nextInt(3)];
                for (int index = 0; index < riders.length; index++) {
                    riders[index] = random.nextInt(64);
                }
                accumulator.recordPassengers(id, riders);
                ModelRecord vehicle = held.get(id);
                if (vehicle != null) {
                    vehicle.passengers = riders.clone();
                    reHomeInModel(held, vehicle);
                }
            } else {
                long chunk = chunks[random.nextInt(chunks.length)];
                accumulator.dropChunk(OVERWORLD, chunk);
                held.entrySet().removeIf(entry -> {
                    boolean taken = entry.getValue().chunk == chunk;
                    if (taken) {
                        stored.remove(entry.getKey());
                    }
                    return taken;
                });
                stored.values().removeIf(record -> record.chunk == chunk);
            }
            Set<UUID> modelUuids = new HashSet<>();
            held.values().forEach(record -> modelUuids.add(record.uuid));
            stored.values().forEach(record -> modelUuids.add(record.uuid));
            int finalStep = step;
            for (UUID uuid : uuids) {
                assertEquals(modelUuids.contains(uuid), accumulator.holdsUuid(uuid),
                        () -> "seed " + seed + ", step " + finalStep + ", UUID " + uuid);
            }
            for (int heldId = 0; heldId < 64; heldId++) {
                int finalId = heldId;
                assertEquals(held.containsKey(heldId) || stored.containsKey(heldId), accumulator.tracks(heldId),
                        () -> "seed " + seed + ", step " + finalStep + ", id " + finalId);
            }
            assertEquals(stored.size(), accumulator.storedCount(), () -> "seed " + seed + ", step " + finalStep);
            Set<Long> modelChunks = new HashSet<>();
            held.values().forEach(record -> modelChunks.add(record.chunk));
            stored.values().forEach(record -> modelChunks.add(record.chunk));
            assertEquals(modelChunks, accumulator.chunks(OVERWORLD), () -> "seed " + seed + ", step " + finalStep);
        }
    }

    @Test
    void twoThreadsLeaveTheCountEqualToTheRecount() throws Exception {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        long[] chunks = new long[8];
        for (int index = 0; index < chunks.length; index++) {
            chunks[index] = 100L + index;
        }
        UUID[] uuids = new UUID[1_000];
        for (int id = 0; id < uuids.length; id++) {
            uuids[id] = new UUID(3, id);
        }
        CountDownLatch start = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicInteger operations = new AtomicInteger();
        Thread network = new Thread(() -> {
            try {
                start.await();
                Random networkRandom = new Random(1L);
                for (int step = 0; step < 200_000; step++) {
                    int id = networkRandom.nextInt(uuids.length);
                    int operation = networkRandom.nextInt(3);
                    if (operation == 0) {
                        accumulator.spawn(id, uuids[id], chunks[networkRandom.nextInt(chunks.length)],
                                new EntityPos(0, 0, 0, 0f, 0f), "living");
                    } else if (operation == 1) {
                        accumulator.recordEndSignal(id);
                        noteRemoved(accumulator, id, 0.0f);
                    } else {
                        noteRemoved(accumulator, id, 5.0f);
                    }
                    operations.incrementAndGet();
                }
            } catch (Throwable e) {
                failure.set(e);
            }
        });
        network.setDaemon(true);
        network.start();
        Random mainRandom = new Random(2L);
        long deadline = System.nanoTime() + 30_000_000_000L;
        start.countDown();
        while (network.isAlive() && System.nanoTime() - deadline < 0) {
            accumulator.removalPoll().run();
            accumulator.dropChunk(OVERWORLD, chunks[mainRandom.nextInt(chunks.length)]);
        }
        network.join(10_000);
        assertFalse(network.isAlive(), "the network thread's operations end");
        accumulator.removalPoll().run();

        assertNull(failure.get(), () -> "the network thread threw " + failure.get());
        assertEquals(200_000, operations.get());
        Set<UUID> heldUuids = new HashSet<>();
        for (UUID uuid : uuids) {
            if (accumulator.holdsUuid(uuid)) {
                heldUuids.add(uuid);
            }
        }
        Set<UUID> drainedUuids = new HashSet<>();
        for (String dimension : ImmutableList.copyOf(accumulator.heldDimensions())) {
            for (long chunk : accumulator.chunks(dimension).toLongArray()) {
                for (PacketEntity<String, String, String> frame : accumulator.dropChunk(dimension, chunk)) {
                    assertTrue(drainedUuids.add(frame.uuid()), "no UUID is written twice: " + frame.uuid());
                }
            }
        }
        assertEquals(heldUuids, drainedUuids, "the count names exactly the UUIDs the drain writes");
        for (UUID uuid : uuids) {
            assertFalse(accumulator.holdsUuid(uuid));
        }
        assertEquals(0, accumulator.heldCount());
        assertEquals(0, accumulator.storedCount());
    }

    @Test
    void aRiseOfKnownCountAppendsRise() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        removedAnsweredNone(accumulator, 1, UUID_A, STONE, 4);
        spawnAt(accumulator, 2, UUID_B, "item");
        itemPacket(accumulator, 2, STONE, 10);
        itemPacket(accumulator, 2, STONE, 14);

        accumulator.removalPoll().run();

        assertEquals(1, accumulator.removalPoll().mergeDrops());
        assertFalse(accumulator.tracks(1), "the absorbed item is no longer held");
        assertTrue(accumulator.dropped().contains(UUID_A), "and its UUID is remembered as dropped");
    }

    @Test
    void theFirstCountIsBaseline() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        removedAnsweredNone(accumulator, 1, UUID_A, STONE, 4);
        spawnAt(accumulator, 2, UUID_B, "item");
        itemPacket(accumulator, 2, STONE, 4);

        accumulator.removalPoll().run();

        assertEquals(0, accumulator.removalPoll().mergeDrops());
        assertTrue(accumulator.tracks(1));
    }

    @Test
    void aCountAfterAnUnknownOneIsBaseline() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        removedAnsweredNone(accumulator, 1, UUID_A, STONE, 4);
        spawnAt(accumulator, 2, UUID_B, "item");
        itemPacket(accumulator, 2, STONE, 10);
        itemPacket(accumulator, 2, STONE, -1);
        itemPacket(accumulator, 2, STONE, 4);

        accumulator.removalPoll().run();

        assertEquals(0, accumulator.removalPoll().mergeDrops());
        assertTrue(accumulator.tracks(1));
    }

    @Test
    void aFallIsNoRise() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        removedAnsweredNone(accumulator, 1, UUID_A, STONE, 4);
        spawnAt(accumulator, 2, UUID_B, "item");
        itemPacket(accumulator, 2, STONE, 10);
        itemPacket(accumulator, 2, STONE, 6);

        accumulator.removalPoll().run();
        assertEquals(0, accumulator.removalPoll().mergeDrops(), "10 to 6 is a fall");

        itemPacket(accumulator, 2, STONE, 10);
        accumulator.removalPoll().run();
        assertEquals(1, accumulator.removalPoll().mergeDrops(), "6 to 10 is a rise of 4");
    }

    @Test
    void aRiseIsMeasuredAgainstTheStoredCountNotTheStack() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        removedAnsweredNone(accumulator, 1, UUID_A, STONE, 6);
        spawnAt(accumulator, 2, UUID_B, "item");
        itemPacket(accumulator, 2, STONE, 10);
        accumulator.noteTake(2, NO_PLAYER, 4);
        itemPacket(accumulator, 2, STONE, 12);

        accumulator.removalPoll().run();

        assertEquals(1, accumulator.removalPoll().mergeDrops(), "the stored 6 rose to 12, a rise of A's 6");
    }

    @Test
    void aStackOnAnotherKindIsNoItemCount() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        removedAnsweredNone(accumulator, 1, UUID_A, STONE, 4);
        spawnAt(accumulator, 2, UUID_B, "firework");
        itemPacket(accumulator, 2, STONE, 10);
        itemPacket(accumulator, 2, STONE, 14);

        accumulator.removalPoll().run();

        assertEquals(0, accumulator.removalPoll().mergeDrops());
        assertTrue(accumulator.tracks(1));
    }

    @Test
    void aRiseMatchesAnItemWhoseFirstPacketCarriedEveryValue() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        spawnAt(accumulator, 1, UUID_A, "item");
        spawnAt(accumulator, 2, UUID_B, "item");
        firstPacket(accumulator, 1, 3, false);
        firstPacket(accumulator, 2, 10, false);
        removedAnsweredNone(accumulator, 1);
        itemPacket(accumulator, 2, STONE, 13);

        accumulator.removalPoll().run();

        assertEquals(1, accumulator.removalPoll().mergeDrops());
    }

    @Test
    void anotherSyncedValueKeepsItApart() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        spawnAt(accumulator, 1, UUID_A, "item");
        spawnAt(accumulator, 2, UUID_B, "item");
        firstPacket(accumulator, 1, 3, true);
        firstPacket(accumulator, 2, 10, false);
        removedAnsweredNone(accumulator, 1);
        itemPacket(accumulator, 2, STONE, 13);

        accumulator.removalPoll().run();

        assertEquals(0, accumulator.removalPoll().mergeDrops());
        assertTrue(accumulator.tracks(1));
    }

    @Test
    void aMobsTakeThatEmptiesTheCountOpensTheWindow() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        spawnAt(accumulator, 1, UUID_A, "item");
        TestValue sent = itemPacket(accumulator, 1, STONE, 30);
        accumulator.noteTake(1, NO_PLAYER, 30);
        stackOf(sent).count = 0;
        accumulator.noteGameTime(1000L);
        accumulator.noteGameTime(1020L);

        accumulator.removalPoll().run();

        assertStack(accumulator.syncedValue(1, ITEM_DATA), STONE, 30);
        assertEquals(1, accumulator.removalPoll().restored());
    }

    @Test
    void aMobsPartialTakeOpensNoWindow() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        spawnAt(accumulator, 1, UUID_A, "item");
        TestValue sent = itemPacket(accumulator, 1, STONE, 30);
        accumulator.noteTake(1, NO_PLAYER, 10);
        stackOf(sent).count = 0;
        accumulator.noteGameTime(1000L);
        accumulator.noteGameTime(1020L);

        accumulator.removalPoll().run();

        assertSame(sent, accumulator.syncedValue(1, ITEM_DATA), "the emptied value stays");
        assertEquals(0, accumulator.removalPoll().restored());
    }

    @Test
    void aCountFromTheServerInsideTheWindowIsNotOverwritten() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        spawnAt(accumulator, 1, UUID_A, "item");
        TestValue sent = itemPacket(accumulator, 1, STONE, 30);
        accumulator.noteTake(1, NO_PLAYER, 30);
        stackOf(sent).count = 0;
        TestValue newer = itemPacket(accumulator, 1, STONE, 25);
        accumulator.noteGameTime(1000L);
        accumulator.noteGameTime(1020L);

        accumulator.removalPoll().run();

        assertSame(newer, accumulator.syncedValue(1, ITEM_DATA), "the server's value wins");
        assertStack(newer, STONE, 25);
        assertEquals(0, accumulator.removalPoll().restored());
    }

    @Test
    void aRemovalInsideTheWindowLeavesTheStackAlone() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        spawnAt(accumulator, 1, UUID_A, "item");
        TestValue sent = itemPacket(accumulator, 1, STONE, 30);
        accumulator.noteTake(1, NO_PLAYER, 30);
        stackOf(sent).count = 0;
        accumulator.noteGameTime(1000L);
        removedAnsweredNone(accumulator, 1);
        accumulator.noteGameTime(1020L);

        accumulator.removalPoll().run();

        assertEquals(1, accumulator.storedCount());
        List<PacketEntity<String, TestValue, String>> drained = accumulator.dropChunk(OVERWORLD, CHUNK);
        assertEquals(1, drained.size());
        assertEquals(ImmutableList.of(sent), drained.get(0).synced(), "the stored copy holds the emptied value");
        assertEquals(0, accumulator.removalPoll().restored());
    }

    @Test
    void aRemovalAfterTheWindowStoresTheRestoredStack() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        spawnAt(accumulator, 1, UUID_A, "item");
        TestValue sent = itemPacket(accumulator, 1, STONE, 30);
        accumulator.noteTake(1, NO_PLAYER, 30);
        stackOf(sent).count = 0;
        accumulator.noteGameTime(1000L);
        accumulator.noteGameTime(1020L);
        removedAnsweredNone(accumulator, 1);

        accumulator.removalPoll().run();

        assertEquals(1, accumulator.storedCount());
        List<PacketEntity<String, TestValue, String>> drained = accumulator.dropChunk(OVERWORLD, CHUNK);
        assertEquals(1, drained.size());
        assertEquals(1, drained.get(0).synced().size());
        assertStack(drained.get(0).synced().get(0), STONE, 30);
    }

    @Test
    void anItemRemovalCarriesItsFacts() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        accumulator.spawn(1, UUID_A, CHUNK, new EntityPos(1.5, 64.0, 2.5, 0f, 0f), "item");
        itemPacket(accumulator, 1, STONE, 5);

        ItemFacts facts = removal(accumulator, 1, () -> true).facts();

        assertTrue(facts != null, "an item removal carries facts");
        assertEquals(OVERWORLD, facts.dimension());
        assertEquals(1.5, facts.x());
        assertEquals(64.0, facts.y());
        assertEquals(2.5, facts.z());
        assertEquals(ImmutableList.of(STONE), facts.key(), "the stack key, and no other synced value");
        assertEquals(5, facts.count());
    }

    @Test
    void aRemovalInAnotherDimensionIsAnsweredNoHopperAtOnce() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        spawnAt(accumulator, 1, UUID_A, "item");
        accumulator.enterDimension(NETHER);

        EntityStreamEvent event = removal(accumulator, 1, () -> true);

        assertEquals(EntityStreamEvent.HOPPER_NONE, event.hopper());
    }

    @Test
    void aRemovalWithNoListenerIsAnsweredNoHopperAtOnce() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        spawnAt(accumulator, 1, UUID_A, "item");

        EntityStreamEvent event = removal(accumulator, 1, null);

        assertEquals(EntityStreamEvent.HOPPER_NONE, event.hopper());
    }

    @Test
    void aRemovalInCartsReachIsAnsweredAtHopperAtOnce() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        spawnAt(accumulator, 10, UUID_C, "hopper-cart");
        spawnAt(accumulator, 1, UUID_A, "item");

        EntityStreamEvent event = removal(accumulator, 1, () -> true);

        assertEquals(EntityStreamEvent.HOPPER_AT, event.hopper());
    }

    @Test
    void aRemovalInAnotherDimensionIsNoHopperEvenInCartsReach() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        spawnAt(accumulator, 10, UUID_C, "hopper-cart");
        spawnAt(accumulator, 1, UUID_A, "item");
        accumulator.enterDimension(NETHER);

        EntityStreamEvent event = removal(accumulator, 1, () -> true);

        assertEquals(EntityStreamEvent.HOPPER_NONE, event.hopper(), "the dimension is judged before the cart");
    }

    @Test
    void aCartsReachIsAnsweredAtHopperWithNoListener() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        spawnAt(accumulator, 10, UUID_C, "hopper-cart");
        spawnAt(accumulator, 1, UUID_A, "item");

        EntityStreamEvent event = removal(accumulator, 1, null);

        assertEquals(EntityStreamEvent.HOPPER_AT, event.hopper(), "the cart is judged before the missing listener");
    }

    @Test
    void aMovedCartReachesFromWhereItMoved() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        spawnAt(accumulator, 10, UUID_C, "hopper-cart");
        accumulator.spawn(1, UUID_A, FAR, new EntityPos(40.0, 0.0, 0.0, 0f, 0f), "item");
        accumulator.spawn(2, UUID_B, CHUNK, new EntityPos(0.0, 0.0, 0.0, 0f, 0f), "item");

        accumulator.reposition(10, FAR, new EntityPos(40.0, 0.0, 0.0, 0f, 0f));

        assertEquals(EntityStreamEvent.HOPPER_AT, removal(accumulator, 1, () -> true).hopper());
        assertEquals(EntityStreamEvent.HOPPER_PENDING, removal(accumulator, 2, () -> true).hopper());
    }

    @Test
    void aDrainedCartNoLongerReaches() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        accumulator.spawn(10, UUID_C, CHUNK, new EntityPos(5.0, 64.0, 5.0, 0f, 0f), "hopper-cart");
        accumulator.spawn(1, UUID_A, FAR, new EntityPos(5.0, 64.0, 5.0, 0f, 0f), "item");

        accumulator.dropChunk(OVERWORLD, CHUNK);
        EntityStreamEvent event = removal(accumulator, 1, () -> true);

        assertEquals(EntityStreamEvent.HOPPER_PENDING, event.hopper());
    }

    @Test
    void aRemovedCartStillReachesAnItemOfTheSamePacket() {
        for (int[] packet : new int[][] { { 1, 10 }, { 10, 1 } }) {
            EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
            spawnAt(accumulator, 10, UUID_C, "hopper-cart");
            spawnAt(accumulator, 1, UUID_A, "item");
            spawnAt(accumulator, 2, UUID_B, "item");

            List<EntityStreamEvent> events = new ArrayList<>();
            for (int id : packet) {
                events.add(removal(accumulator, id, () -> true));
            }
            accumulator.noteCartsRemoved(packet);
            EntityStreamEvent item = events.get(packet[0] == 1 ? 0 : 1);
            EntityStreamEvent later = removal(accumulator, 2, () -> true);

            String order = packet[0] + " then " + packet[1];
            assertEquals(EntityStreamEvent.HOPPER_AT, item.hopper(), order);
            assertEquals(EntityStreamEvent.HOPPER_PENDING, later.hopper(), "a later packet: " + order);
        }
    }

    @Test
    void aCartReplacedByAnotherSpawnNoLongerReaches() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        spawnAt(accumulator, 10, UUID_C, "hopper-cart");
        spawnAt(accumulator, 10, UUID_C, "living");
        spawnAt(accumulator, 1, UUID_A, "item");

        EntityStreamEvent event = removal(accumulator, 1, () -> true);

        assertEquals(EntityStreamEvent.HOPPER_PENDING, event.hopper());
    }

    @Test
    void aNonItemRemovalHasNoFactsAndNoWait() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        spawnAt(accumulator, 1, UUID_A, "living");

        EntityStreamEvent event = removal(accumulator, 1, () -> true);

        assertNull(event.facts());
        assertEquals(EntityStreamEvent.HOPPER_NONE, event.hopper());
    }

    @Test
    void aCountedTimePacketAppendsTimedEvent() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        removedAnsweredNone(accumulator, 1, UUID_A, STONE, 4);
        accumulator.removalPoll().run();

        accumulator.noteGameTime(1000L);
        accumulator.noteGameTime(1010L);
        accumulator.removalPoll().run();
        assertEquals(0, accumulator.storedCount(), "1010 is not counted, so the mark is still live");

        accumulator.noteGameTime(1020L);
        accumulator.removalPoll().run();
        assertEquals(1, accumulator.storedCount(), "1000 and 1020 counted, so the mark ended and A was kept");
    }

    @Test
    void aMergeDropRemovesTheCandidateFromTheRecordsInView() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        spawnAt(accumulator, 2, UUID_B, "item");
        itemPacket(accumulator, 2, STONE, 10);
        removedAnsweredNone(accumulator, 1, UUID_A, STONE, 4);
        itemPacket(accumulator, 2, STONE, 14);

        accumulator.removalPoll().run();

        assertFalse(accumulator.tracks(1), "neither in view nor in the store");
        assertEquals(1, accumulator.heldCount(), "only B is held");
        assertEquals(0, accumulator.storedCount());
        assertEquals(1, accumulator.removalPoll().mergeDrops());
    }

    @Test
    void aCandidateStaysInViewUntilItsMarkEnds() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        removedAnsweredNone(accumulator, 1, UUID_A, STONE, 4);

        accumulator.removalPoll().run();
        assertEquals(1, accumulator.heldCount(), "a live candidate stays among the records in view");
        assertEquals(0, accumulator.storedCount());

        accumulator.noteGameTime(1000L);
        accumulator.noteGameTime(1020L);
        accumulator.removalPoll().run();
        assertEquals(0, accumulator.heldCount());
        assertEquals(1, accumulator.storedCount(), "its mark ended unused, so it was kept");
    }

    @Test
    void aDrainedCandidateIsWrittenOnceAndNotDroppedLater() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        removedAnsweredNone(accumulator, 1, UUID_A, STONE, 4);
        accumulator.spawn(3, UUID_C, FAR, new EntityPos(0.0, 0.0, 0.0, 0f, 0f), "item");
        itemPacket(accumulator, 3, STONE, 4);
        removedAnsweredNone(accumulator, 3);
        accumulator.spawn(2, UUID_B, ELSEWHERE, new EntityPos(0.0, 0.0, 0.0, 0f, 0f), "item");
        accumulator.removalPoll().run();

        List<PacketEntity<String, TestValue, String>> drained = accumulator.dropChunk(OVERWORLD, CHUNK);
        itemPacket(accumulator, 2, STONE, 10);
        itemPacket(accumulator, 2, STONE, 14);
        accumulator.removalPoll().run();

        assertEquals(1, drained.size(), "the drain held A once");
        assertEquals(1, drained.get(0).id());
        assertFalse(accumulator.tracks(3), "the rise absorbed C");
        assertEquals(1, accumulator.removalPoll().mergeDrops());
        assertTrue(accumulator.dropChunk(OVERWORLD, CHUNK).isEmpty(), "A is not written again");
    }

    @Test
    void theSeedWindowOpensOnceRequestedAndAgainAfterCancel() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();

        assertFalse(accumulator.openSeedWindow(), "no seeds were asked for");
        accumulator.requestSeeds();
        assertTrue(accumulator.openSeedWindow());
        assertFalse(accumulator.openSeedWindow(), "one window at a time");
        accumulator.cancelSeedWindow();
        assertTrue(accumulator.openSeedWindow(), "a cancelled window leaves the request for a later packet");
        accumulator.publishSeeds(ImmutableList.of(), null);
        accumulator.adoptSeeds();
        assertFalse(accumulator.openSeedWindow(), "adopted seeds end the request");
    }

    @Test
    void aMoveInTheSeedWindowIsReplayedOntoTheSeed() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(1, UUID_A, FAR, new EntityPos(40.0, 0.0, 0.0, 0f, 0f), "item");
        spawnAt(accumulator, 2, UUID_B, "item");
        accumulator.requestSeeds();
        accumulator.openSeedWindow();

        accumulator.moveSeed(10, position -> new double[] { position[0] + 40.0, position[1], position[2] });
        accumulator.publishSeeds(ImmutableList.of(seed(10, 0.0, 0.0, 0.0)), null);
        accumulator.adoptSeeds();

        assertEquals(EntityStreamEvent.HOPPER_AT, removal(accumulator, 1, () -> true).hopper(),
                "the move journalled before the seed existed ran on the seed's position once it was put in");
        assertEquals(EntityStreamEvent.HOPPER_PENDING, removal(accumulator, 2, () -> true).hopper());
    }

    @Test
    void aRemovalInTheSeedWindowLeavesNoSeed() {
        for (boolean held : new boolean[] { false, true }) {
            EntityPacketAccumulator<String, String, String> accumulator = accumulator();
            accumulator.spawn(1, UUID_A, FAR, new EntityPos(0.0, 0.0, 0.0, 0f, 0f), "item");
            if (held) {
                spawnAt(accumulator, 10, UUID_C, "hopper-cart");
            }
            accumulator.requestSeeds();
            accumulator.openSeedWindow();

            if (held) {
                noteRemoved(accumulator, 10, EntityStreamEvent.HEALTH_UNKNOWN);
            }
            accumulator.noteCartsRemoved(new int[] { 10 });
            if (held) {
                accumulator.removalPoll().run();
                accumulator.dropChunk(OVERWORLD, CHUNK);
                assertFalse(accumulator.tracks(10), "precondition: the drain took the kept cart");
            }
            accumulator.publishSeeds(ImmutableList.of(seed(10, 0.0, 0.0, 0.0)), null);
            accumulator.adoptSeeds();

            assertEquals(EntityStreamEvent.HOPPER_PENDING, removal(accumulator, 1, () -> true).hopper(),
                    "held " + held + ": the removal the window journalled took the seed out again");
        }
    }

    @Test
    void aRespawnInTheSeedWindowDropsEverySeed() {
        for (boolean login : new boolean[] { false, true }) {
            EntityPacketAccumulator<String, String, String> accumulator = accumulator();
            spawnAt(accumulator, 1, UUID_A, "item");
            accumulator.spawn(2, UUID_B, FAR, new EntityPos(40.0, 0.0, 0.0, 0f, 0f), "item");
            accumulator.requestSeeds();
            accumulator.openSeedWindow();

            if (login) {
                accumulator.noteLogin(DOWNLOADER);
            } else {
                accumulator.noteRespawn();
            }
            accumulator.publishSeeds(ImmutableList.of(seed(10, 0.0, 0.0, 0.0), seed(11, 40.0, 0.0, 0.0)), null);
            accumulator.adoptSeeds();

            String step = login ? "a login" : "a respawn";
            assertEquals(EntityStreamEvent.HOPPER_PENDING, removal(accumulator, 1, () -> true).hopper(), step);
            assertEquals(EntityStreamEvent.HOPPER_PENDING, removal(accumulator, 2, () -> true).hopper(), step);
        }
    }

    @Test
    void aSpawnInTheSeedWindowKeepsTheSpawnedCart() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 1, UUID_A, "item");
        accumulator.spawn(2, UUID_B, FAR, new EntityPos(40.0, 0.0, 0.0, 0f, 0f), "item");
        accumulator.requestSeeds();
        accumulator.openSeedWindow();

        accumulator.spawn(10, UUID_C, FAR, new EntityPos(40.0, 0.0, 0.0, 0f, 0f), "hopper-cart");
        accumulator.publishSeeds(ImmutableList.of(seed(10, 0.0, 0.0, 0.0)), null);
        accumulator.adoptSeeds();

        assertEquals(EntityStreamEvent.HOPPER_AT, removal(accumulator, 2, () -> true).hopper(),
                "the cart spawned in the window keeps its spawned place");
        assertEquals(EntityStreamEvent.HOPPER_PENDING, removal(accumulator, 1, () -> true).hopper(),
                "the seed of the held id is not put in");
    }

    @Test
    void aThrowInTheReplayDoesNotReplayTwice() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        AtomicInteger first = new AtomicInteger();
        AtomicInteger third = new AtomicInteger();
        IllegalStateException failure = new IllegalStateException("a seed step that fails");
        accumulator.requestSeeds();
        accumulator.openSeedWindow();
        accumulator.seedStep(first::incrementAndGet);
        accumulator.seedStep(() -> {
            throw failure;
        });
        accumulator.seedStep(third::incrementAndGet);
        accumulator.publishSeeds(ImmutableList.of(), null);

        try (LogCapture log = LogCapture.attach(EntityPacketAccumulator.class.getName())) {
            assertDoesNotThrow(accumulator::adoptSeeds);
            accumulator.adoptSeeds();

            assertEquals(1, log.count(), "the failing step is logged once");
            assertSame(failure, log.thrown(0));
        }
        assertEquals(1, first.get(), "the step before the throw ran once");
        assertEquals(1, third.get(), "the step after the throw still ran, once");
        accumulator.seedStep(first::incrementAndGet);
        assertEquals(2, first.get(), "after the window a seed step runs at once");
    }

    @Test
    void aSkippedSpawnDropsTheSeed() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator(EntityBudget.ofBytes(2 * 1_024L));
        spawnAt(accumulator, 1, UUID_A, "item");
        spawnAt(accumulator, 2, UUID_B, "living");
        seedNow(accumulator, seed(10, 0.0, 0.0, 0.0));
        assertEquals(EntityStreamEvent.HOPPER_AT, removal(accumulator, 1, () -> true).hopper(),
                "precondition: the seed reaches the item");

        spawnAt(accumulator, 10, UUID_C, "hopper-cart");

        assertEquals(1, accumulator.entitiesSkipped(), "precondition: the spawn was skipped at the budget");
        assertEquals(EntityStreamEvent.HOPPER_PENDING, removal(accumulator, 1, () -> true).hopper());
    }

    @Test
    void aSeedIsDroppedAtAnySpawnOfItsId() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 1, UUID_A, "item");
        seedNow(accumulator, seed(10, 0.0, 0.0, 0.0));

        spawnAt(accumulator, 10, UUID_C, "living");

        assertEquals(EntityStreamEvent.HOPPER_PENDING, removal(accumulator, 1, () -> true).hopper());
    }

    @Test
    void aSeedIsDroppedAtItsRemovalAfterTheItemsOfItsPacket() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 1, UUID_A, "item");
        spawnAt(accumulator, 2, UUID_B, "item");
        seedNow(accumulator, seed(10, 0.0, 0.0, 0.0));

        EntityStreamEvent item = removal(accumulator, 1, () -> true);
        accumulator.noteCartsRemoved(new int[] { 1, 10 });
        EntityStreamEvent later = removal(accumulator, 2, () -> true);

        assertEquals(EntityStreamEvent.HOPPER_AT, item.hopper(), "the item of the same packet is judged against it");
        assertEquals(EntityStreamEvent.HOPPER_PENDING, later.hopper(), "a later packet's item is not");
    }

    @Test
    void aSeedIsDroppedAtLoginAndAtRespawn() {
        for (boolean login : new boolean[] { false, true }) {
            EntityPacketAccumulator<String, String, String> accumulator = accumulator();
            spawnAt(accumulator, 1, UUID_A, "item");
            seedNow(accumulator, seed(10, 0.0, 0.0, 0.0));

            if (login) {
                accumulator.noteLogin(DOWNLOADER);
            } else {
                accumulator.noteRespawn();
            }

            assertEquals(EntityStreamEvent.HOPPER_PENDING, removal(accumulator, 1, () -> true).hopper(),
                    login ? "a login" : "a respawn");
        }
    }

    @Test
    void aMovingHeldCartsNextMoveAnswersWaitingRemovalAtHopper() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 10, UUID_C, "hopper-cart");
        accumulator.reposition(10, CHUNK, new EntityPos(0.4, 0.0, 0.0, 0f, 0f));
        accumulator.spawn(1, UUID_A, CHUNK, new EntityPos(1.5, 0.0, 0.0, 0f, 0f), "item");

        EntityStreamEvent event = removal(accumulator, 1, () -> true, 1.5, 0.0, 128);
        event.answerHopper(false);
        assertEquals(EntityStreamEvent.HOPPER_PENDING, event.hopper(), "the cart's next position is still to come");

        accumulator.reposition(10, CHUNK, new EntityPos(1.2, 0.0, 0.0, 0f, 0f));

        assertEquals(EntityStreamEvent.HOPPER_AT, event.hopper(), "the reach swept to the next position holds it");
    }

    @Test
    void aRemovalAtTheViewLimitOpensNoWait() {
        for (double distance : new double[] { 79.9, 80.0 }) {
            EntityPacketAccumulator<String, String, String> accumulator = accumulator();
            spawnAt(accumulator, 10, UUID_C, "hopper-cart");
            accumulator.reposition(10, CHUNK, new EntityPos(0.4, 0.0, 0.0, 0f, 0f));
            accumulator.spawn(1, UUID_A, CHUNK, new EntityPos(1.5, 0.0, 0.0, 0f, 0f), "item");

            EntityStreamEvent event = removal(accumulator, 1, () -> true, 1.5 + distance, 0.0, 96);
            event.answerHopper(false);
            accumulator.reposition(10, CHUNK, new EntityPos(1.2, 0.0, 0.0, 0f, 0f));

            assertEquals(distance < 80.0 ? EntityStreamEvent.HOPPER_AT : EntityStreamEvent.HOPPER_NONE,
                    event.hopper(), "an item " + distance + " blocks away at a view of 96 less the margin of 16");
        }
    }

    @Test
    void aRemovalInAnotherDimensionOpensNoWait() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 10, UUID_C, "hopper-cart");
        accumulator.reposition(10, CHUNK, new EntityPos(0.4, 0.0, 0.0, 0f, 0f));
        accumulator.spawn(1, UUID_A, CHUNK, new EntityPos(1.5, 0.0, 0.0, 0f, 0f), "item");
        accumulator.enterDimension(NETHER);

        EntityStreamEvent event = removal(accumulator, 1, () -> true, 1.5, 0.0, 128);

        assertEquals(EntityStreamEvent.HOPPER_NONE, event.hopper(),
                "an item of the world the stream left is answered no hopper, with no wait left open on its old cart");
    }

    @Test
    void aRemovalWithNoListenerOpensNoWait() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 10, UUID_C, "hopper-cart");
        accumulator.reposition(10, CHUNK, new EntityPos(0.4, 0.0, 0.0, 0f, 0f));
        accumulator.spawn(1, UUID_A, CHUNK, new EntityPos(1.5, 0.0, 0.0, 0f, 0f), "item");

        EntityStreamEvent event = removal(accumulator, 1, null, 1.5, 0.0, 128);

        assertEquals(EntityStreamEvent.HOPPER_NONE, event.hopper(), "answered no hopper, with no wait left open");
    }

    @Test
    void aCartThatSpawnsRollingAnswersNoRemovalAndOpensNoWait() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 10, UUID_C, "hopper-cart-rolling");
        accumulator.reposition(10, CHUNK, pos(0.4));
        spawnAt(accumulator, 1, UUID_A, "item");
        accumulator.spawn(2, UUID_B, CHUNK, pos(1.5), "item");

        assertEquals(EntityStreamEvent.HOPPER_PENDING, removal(accumulator, 1, () -> true).hopper(),
                "a cart that spawned rolling reaches nothing while it waits");
        EntityStreamEvent ahead = removal(accumulator, 2, () -> true, 1.5, 0.0, 128);
        ahead.answerHopper(false);
        assertEquals(EntityStreamEvent.HOPPER_NONE, ahead.hopper(), "no wait was opened on it");
    }

    @Test
    void aSpeedOfExactlyTheLimitIsNotRollingAndOneJustAboveIs() {
        double at = 160 / 8000.0;
        double above = 161 / 8000.0;

        assertFalse(EntityPacketAccumulator.rolling(at * at), "0.02 block a tick is not rolling");
        assertTrue(EntityPacketAccumulator.rolling(above * above), "one wire unit more is");
    }

    @Test
    void aRelativeMoveDoesNotEndTheWaiting() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 10, UUID_C, "hopper-cart-rolling");
        accumulator.spawn(1, UUID_A, CHUNK, pos(0.4), "item");
        accumulator.spawn(2, UUID_B, FAR, pos(40.0), "item");

        accumulator.reposition(10, CHUNK, pos(0.4));

        assertEquals(EntityStreamEvent.HOPPER_PENDING, removal(accumulator, 1, () -> true).hopper(),
                "a relative move leaves the cart waiting");
        accumulator.fullPosition(10, FAR, pos(40.0));
        assertEquals(EntityStreamEvent.HOPPER_AT, removal(accumulator, 2, () -> true).hopper(),
                "so its full position still enters it");
    }

    @Test
    void theFirstFullPositionEntersTheCartThereAndTheNextMoveSweeps() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 10, UUID_C, "hopper-cart-rolling");
        accumulator.spawn(1, UUID_A, FAR, pos(40.0), "item");
        accumulator.spawn(2, UUID_B, FAR, pos(41.5), "item");

        accumulator.fullPosition(10, FAR, pos(40.0));

        assertEquals(EntityStreamEvent.HOPPER_AT, removal(accumulator, 1, () -> true).hopper(),
                "the cart is entered at its full position");
        accumulator.reposition(10, FAR, pos(40.4));
        EntityStreamEvent ahead = removal(accumulator, 2, () -> true, 41.5, 0.0, 128);
        ahead.answerHopper(false);
        assertEquals(EntityStreamEvent.HOPPER_PENDING, ahead.hopper(), "the entered cart moved, so a wait opened");
        accumulator.reposition(10, FAR, pos(41.2));
        assertEquals(EntityStreamEvent.HOPPER_AT, ahead.hopper(), "the reach swept to the next position holds it");
    }

    @Test
    void aLaterFullPositionMovesTheCartAndClosesItsWaitAtHopper() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 10, UUID_C, "hopper-cart");
        accumulator.fullPosition(10, CHUNK, pos(0.4));
        accumulator.spawn(1, UUID_A, CHUNK, pos(1.5), "item");

        EntityStreamEvent event = removal(accumulator, 1, () -> true, 1.5, 0.0, 128);
        event.answerHopper(false);
        assertEquals(EntityStreamEvent.HOPPER_PENDING, event.hopper(),
                "a full position moved the cart as a relative move does, so a wait opened");

        accumulator.fullPosition(10, CHUNK, pos(1.2));

        assertEquals(EntityStreamEvent.HOPPER_AT, event.hopper(), "and the next full position swept the item");
    }

    @Test
    void aFullPositionAfterTheCartsRemovalEntersNothing() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 10, UUID_C, "hopper-cart-rolling");
        spawnAt(accumulator, 1, UUID_A, "item");
        noteRemoved(accumulator, 10, EntityStreamEvent.HEALTH_UNKNOWN);
        accumulator.noteCartsRemoved(new int[] { 10 });

        accumulator.fullPosition(10, CHUNK, pos(0.0));

        assertEquals(EntityStreamEvent.HOPPER_PENDING, removal(accumulator, 1, () -> true).hopper(),
                "the cart's removal ended its waiting");
    }

    @Test
    void aFullPositionAfterTheRecordWasDrainedEntersNothing() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 10, UUID_C, "hopper-cart-rolling");
        accumulator.spawn(1, UUID_A, FAR, pos(40.0), "item");
        accumulator.dropChunk(OVERWORLD, CHUNK);

        accumulator.fullPosition(10, FAR, pos(40.0));

        assertEquals(EntityStreamEvent.HOPPER_PENDING, removal(accumulator, 1, () -> true).hopper());
    }

    @Test
    void aRollingSeedWaitsForItsFirstFullPosition() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 1, UUID_A, "item");
        accumulator.spawn(2, UUID_B, FAR, pos(40.0), "item");

        seedNow(accumulator, rollingSeed(10));

        assertEquals(EntityStreamEvent.HOPPER_PENDING, removal(accumulator, 1, () -> true).hopper(),
                "a rolling seed has no position yet");
        accumulator.moveSeed(10, position -> new double[] { position[0] + 1.0, position[1], position[2] });
        accumulator.teleportSeed(10, 40.0, 0.0, 0.0);
        assertEquals(EntityStreamEvent.HOPPER_AT, removal(accumulator, 2, () -> true).hopper(),
                "its first full position seeds it there");
    }

    @Test
    void aWaitingSeedEndsAtItsRemoval() {
        EntityPacketAccumulator<String, String, String> accumulator = waitingSeedOf10();

        accumulator.noteCartsRemoved(new int[] { 10 });

        assertWaitingSeedEnded(accumulator);
    }

    @Test
    void aWaitingSeedEndsAtSpawnOfItsId() {
        EntityPacketAccumulator<String, String, String> accumulator = waitingSeedOf10();

        spawnAt(accumulator, 10, UUID_C, "living");

        assertWaitingSeedEnded(accumulator);
    }

    @Test
    void aWaitingSeedEndsAtLogin() {
        EntityPacketAccumulator<String, String, String> accumulator = waitingSeedOf10();

        accumulator.noteLogin(DOWNLOADER);

        assertWaitingSeedEnded(accumulator);
    }

    @Test
    void aWaitingSeedEndsAtRespawn() {
        EntityPacketAccumulator<String, String, String> accumulator = waitingSeedOf10();

        accumulator.noteRespawn();

        assertWaitingSeedEnded(accumulator);
    }

    @Test
    void aFullPositionInTheSeedWindowSeedsTheCartInStreamOrder() {
        for (boolean removedAfter : new boolean[] { false, true }) {
            EntityPacketAccumulator<String, String, String> accumulator = accumulator();
            accumulator.spawn(1, UUID_A, FAR, pos(40.0), "item");
            accumulator.requestSeeds();
            accumulator.openSeedWindow();

            accumulator.teleportSeed(10, 40.0, 0.0, 0.0);
            if (removedAfter) {
                accumulator.noteCartsRemoved(new int[] { 10 });
            }
            accumulator.publishSeeds(ImmutableList.of(rollingSeed(10)), null);
            accumulator.adoptSeeds();

            assertEquals(removedAfter ? EntityStreamEvent.HOPPER_PENDING : EntityStreamEvent.HOPPER_AT,
                    removal(accumulator, 1, () -> true).hopper(),
                    "removed after the full position " + removedAfter + ": the journal ran on the waiting seed");
        }
    }

    @Test
    void aRollingSeedOfTrackedIdIsNotKept() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 10, UUID_C, "living");
        spawnAt(accumulator, 1, UUID_A, "item");
        seedNow(accumulator, rollingSeed(10));

        accumulator.teleportSeed(10, 0.0, 0.0, 0.0);

        assertEquals(EntityStreamEvent.HOPPER_PENDING, removal(accumulator, 1, () -> true).hopper());
    }

    @Test
    void aFullPositionOfAnEntityThatIsNoCartMovesItAsBefore() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 3, UUID_C, "item-rolling");
        accumulator.spawn(1, UUID_A, FAR, pos(40.0), "item");

        accumulator.fullPosition(3, FAR, pos(40.0));

        assertEquals(40.0, positionOf(accumulator, 3).x(), "the full position moved the item");
        assertTrue(accumulator.chunks(OVERWORLD).contains(FAR), "and re-homed it to the chunk it ends in");
        assertEquals(EntityStreamEvent.HOPPER_PENDING, removal(accumulator, 1, () -> true).hopper(),
                "an item is never a hopper cart, however fast it spawned");
    }

    @Test
    void aWaitingCartsFullPositionRehomesItsRider() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 10, UUID_C, "hopper-cart-rolling");
        spawnAt(accumulator, 2, UUID_B, "living");
        accumulator.recordPassengers(10, new int[] { 2 });

        accumulator.fullPosition(10, FAR, pos(40.0));

        assertEquals(ImmutableSet.of(FAR), accumulator.chunks(OVERWORLD), "the rider goes with the cart it rides");
    }

    @Test
    void aSecondSpawnOfTheIdIsJudgedOnItsOwnSpeed() {
        for (boolean rollingFirst : new boolean[] { true, false }) {
            EntityPacketAccumulator<String, String, String> accumulator = accumulator();
            spawnAt(accumulator, 1, UUID_A, "item");

            spawnAt(accumulator, 10, UUID_C, rollingFirst ? "hopper-cart-rolling" : "hopper-cart");
            spawnAt(accumulator, 10, UUID_C, rollingFirst ? "hopper-cart" : "hopper-cart-rolling");

            assertEquals(rollingFirst ? EntityStreamEvent.HOPPER_AT : EntityStreamEvent.HOPPER_PENDING,
                    removal(accumulator, 1, () -> true).hopper(),
                    "rolling first " + rollingFirst + ": the second spawn's own speed decides");
        }
    }

    @Test
    void aCartEnteredAfterRespawnCarriesItsRecordsDimension() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 10, UUID_C, "hopper-cart-rolling");
        accumulator.enterDimension(NETHER);
        spawnAt(accumulator, 1, UUID_A, "item");

        accumulator.fullPosition(10, CHUNK, pos(0.0));

        assertEquals(EntityStreamEvent.HOPPER_PENDING, removal(accumulator, 1, () -> true).hopper(),
                "the cart is the world's the player left, so it answers no item of the new one");
    }

    @Test
    void aFullPositionForRollingCartTheBudgetSkippedEntersNothing() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator(EntityBudget.ofBytes(2 * 1_024L));
        spawnAt(accumulator, 1, UUID_A, "item");
        spawnAt(accumulator, 2, UUID_B, "living");
        spawnAt(accumulator, 10, UUID_C, "hopper-cart-rolling");
        assertEquals(1, accumulator.entitiesSkipped(), "precondition: the spawn was skipped at the budget");
        assertFalse(accumulator.tracks(10), "precondition: no record is held for it");

        accumulator.fullPosition(10, CHUNK, pos(0.0));

        assertEquals(EntityStreamEvent.HOPPER_PENDING, removal(accumulator, 1, () -> true).hopper());
    }

    private static EntityPacketAccumulator<String, String, String> waitingSeedOf10() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 1, UUID_A, "item");
        seedNow(accumulator, rollingSeed(10));
        return accumulator;
    }

    private static void assertWaitingSeedEnded(EntityPacketAccumulator<String, String, String> accumulator) {
        accumulator.teleportSeed(10, 0.0, 0.0, 0.0);

        assertEquals(EntityStreamEvent.HOPPER_PENDING, removal(accumulator, 1, () -> true).hopper(),
                "a waiting seed that ended is not seeded at a later full position");
    }

    private static EntityPos positionOf(EntityPacketAccumulator<String, String, String> accumulator, int id) {
        EntityPos position = accumulator.positionOf(id);
        if (position == null) {
            throw new AssertionError("no record held under " + id);
        }
        return position;
    }

    private static void assertPosition(EntityPos expected, @Nullable EntityPos actual, String message) {
        if (actual == null) {
            throw new AssertionError(message + ": no position held");
        }
        assertEquals(expected.x(), actual.x(), message);
        assertEquals(expected.y(), actual.y(), message);
        assertEquals(expected.z(), actual.z(), message);
        assertEquals(expected.yRot(), actual.yRot(), message);
        assertEquals(expected.xRot(), actual.xRot(), message);
    }

    private static EntityPos pos(double x) {
        return new EntityPos(x, 0.0, 0.0, 0f, 0f);
    }

    @Test
    void aListedMobThatLeavesAfterStayIsDropped() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, LISTED_MOB);
        long last = stay(accumulator);

        leaves(accumulator, 7);
        times(accumulator, last);

        assertEquals(1, accumulator.removalPoll().stayPutDrops());
        assertFalse(accumulator.tracks(7), "the mob is no longer held");
        assertTrue(accumulator.dropped().contains(UUID_A), "its UUID is remembered as dropped");
    }

    @Test
    void theSameMobIsKeptWhenThePlayerWasReadElsewhere() {
        for (boolean elsewhere : new boolean[] { false, true }) {
            EntityPacketAccumulator<String, String, String> accumulator = accumulator();
            spawnAt(accumulator, 7, UUID_A, LISTED_MOB);
            long last = stay(accumulator);

            run(accumulator, elsewhere ? 9.0 : 0.0);
            leaves(accumulator, 7);
            times(accumulator, last);

            String read = elsewhere ? "a read 9 blocks off" : "a read at the anchor";
            assertEquals(elsewhere ? 0 : 1, accumulator.removalPoll().stayPutDrops(), read);
            assertEquals(elsewhere, accumulator.storedCount() == 1, read + ": the mob in the store");
        }
    }

    @Test
    void everyTimePacketReachesTheClock() {
        for (long lastPast : new long[] { 95L, 100L }) {
            EntityPacketAccumulator<String, String, String> accumulator = accumulator();
            spawnAt(accumulator, 7, UUID_A, LISTED_MOB);
            accumulator.publishSeeds(ImmutableList.of(), ImmutableList.of());
            accumulator.adoptSeeds();
            waitFrom(accumulator, 1000L, 5L);
            accumulator.noteGameTime(2825L);
            run(accumulator);

            leaves(accumulator, 7);
            accumulator.noteGameTime(2825L + lastPast);
            run(accumulator);
            settle(accumulator);

            assertEquals(lastPast == 100L ? 1 : 0, accumulator.removalPoll().stayPutDrops(),
                    "the hold counts from 2,825, a packet the counted game time does not count, so it ends " + lastPast
                            + " past it only at 100");
        }
    }

    @Test
    void aTimePacketInsideAnOpenSeedWindowCountsAtOnce() {
        EntityPacketAccumulator<String, TestValue, String> accumulator = valueAccumulator();
        removedAnsweredNone(accumulator, 1, UUID_A, STONE, 4);
        accumulator.requestSeeds();
        accumulator.openSeedWindow();

        accumulator.noteGameTime(1000L);
        accumulator.noteGameTime(1020L);
        accumulator.noteGameTime(1040L);
        run(accumulator);

        assertEquals(1, accumulator.storedCount(),
                "the counted game time rose inside the window, so A's mark ended kept");
    }

    @Test
    void aRestartReachesTheRule() {
        for (boolean restart : new boolean[] { false, true }) {
            EntityPacketAccumulator<String, String, String> accumulator = accumulator();
            spawnAt(accumulator, 7, UUID_A, LISTED_MOB);
            long last = stay(accumulator);

            if (restart) {
                accumulator.noteRestart();
            }
            leaves(accumulator, 7);
            times(accumulator, last);

            assertEquals(restart ? 0 : 1, accumulator.removalPoll().stayPutDrops(), "restart " + restart);
        }
    }

    @Test
    void aMobOnLeadCarriesKeepSign() {
        for (boolean lead : new boolean[] { false, true }) {
            EntityPacketAccumulator<String, String, String> accumulator = accumulator();
            spawnAt(accumulator, 7, UUID_A, LISTED_MOB);
            long last = stay(accumulator);

            if (lead) {
                accumulator.recordLeash(7, 42);
            }
            leaves(accumulator, 7);
            times(accumulator, last);

            assertEquals(lead ? 0 : 1, accumulator.removalPoll().stayPutDrops(), "on a lead " + lead);
        }
    }

    @Test
    void aMobSeenTakingAnItemCarriesKeepSign() {
        for (int taken : new int[] { 0, 8, 99 }) {
            EntityPacketAccumulator<String, String, String> accumulator = accumulator();
            spawnAt(accumulator, 7, UUID_A, LISTED_MOB);
            spawnAt(accumulator, 8, UUID_B, "item");
            long last = stay(accumulator);

            if (taken != 0) {
                accumulator.noteTake(taken, 7, 1);
            }
            leaves(accumulator, 7);
            times(accumulator, last);

            String take = taken == 0 ? "no take" : taken == 8 ? "a take of a held item" : "a take of an item not held";
            assertEquals(taken == 0 ? 1 : 0, accumulator.removalPoll().stayPutDrops(), take);
        }
    }

    @Test
    void aMobSeenTakingAnItemKeepsTheSignWhenShownAgainAfterRespawn() {
        for (boolean taken : new boolean[] { false, true }) {
            EntityPacketAccumulator<String, String, String> accumulator = accumulator();
            spawnAt(accumulator, 7, UUID_A, LISTED_MOB);
            long last = stay(accumulator);

            if (taken) {
                accumulator.noteTake(99, 7, 1);
            }
            leaves(accumulator, 7);
            run(accumulator);
            accumulator.noteRespawn();
            spawnAt(accumulator, 7, UUID_A, LISTED_MOB);
            last = waitFrom(accumulator, last + 20L, 20L);
            leaves(accumulator, 7);
            times(accumulator, last);

            String take = taken ? "seen taking an item before the respawn" : "no take";
            assertEquals(taken ? 0 : 1, accumulator.removalPoll().stayPutDrops(), take);
            assertEquals(taken, accumulator.tracks(7), take + ": the mob in the store");
        }
    }

    @Test
    void aSeededMobSeenTakingAnItemKeepsTheSignWhenShown() {
        for (boolean taken : new boolean[] { false, true }) {
            EntityPacketAccumulator<String, String, String> accumulator = accumulator();
            accumulator.publishSeeds(ImmutableList.of(), ImmutableList.of(new SeededMob(40, UUID_C)));
            accumulator.adoptSeeds();

            if (taken) {
                accumulator.noteTake(99, 40, 1);
            }
            leaves(accumulator, 40);
            accumulator.noteRespawn();
            spawnAt(accumulator, 41, UUID_C, LISTED_MOB);
            long last = waitFrom(accumulator, 1000L, 20L);
            leaves(accumulator, 41);
            times(accumulator, last);

            String take = taken ? "seen taking an item while no record held it" : "no take";
            assertEquals(taken ? 0 : 1, accumulator.removalPoll().stayPutDrops(), take);
            assertEquals(taken, accumulator.tracks(41), take + ": the mob in the store");
        }
    }

    @Test
    void aSeededMobSeenTakingAnItemInsideTheSeedWindowKeepsTheSignWhenShown() {
        for (boolean taken : new boolean[] { false, true }) {
            EntityPacketAccumulator<String, String, String> accumulator = accumulator();
            accumulator.requestSeeds();
            assertTrue(accumulator.openSeedWindow(), "precondition: a seed window opens");

            if (taken) {
                accumulator.noteTake(99, 40, 1);
            }
            accumulator.publishSeeds(ImmutableList.of(), ImmutableList.of(new SeededMob(40, UUID_C)));
            accumulator.adoptSeeds();
            leaves(accumulator, 40);
            accumulator.noteRespawn();
            spawnAt(accumulator, 41, UUID_C, LISTED_MOB);
            long last = waitFrom(accumulator, 1000L, 20L);
            leaves(accumulator, 41);
            times(accumulator, last);

            String take = taken ? "seen taking an item before the start read was adopted" : "no take";
            assertEquals(taken ? 0 : 1, accumulator.removalPoll().stayPutDrops(), take);
            assertEquals(taken, accumulator.tracks(41), take + ": the mob in the store");
        }
    }

    @Test
    void aRidingMobIsKept() {
        for (boolean rides : new boolean[] { false, true }) {
            EntityPacketAccumulator<String, String, String> accumulator = accumulator();
            spawnAt(accumulator, 7, UUID_A, LISTED_MOB);
            spawnAt(accumulator, 20, UUID_B, "living");
            long last = stay(accumulator);

            if (rides) {
                accumulator.notePassengers(20, new int[] { 7 });
            }
            leaves(accumulator, 7);
            leaves(accumulator, 20);
            times(accumulator, last);

            assertEquals(rides ? 0 : 1, accumulator.removalPoll().stayPutDrops(), "riding " + rides);
            assertEquals(rides, accumulator.tracks(7), "riding " + rides + ": the mob in the store");
        }
    }

    @Test
    void aRiderOfVehicleNoRecordHoldsIsKept() {
        for (boolean rides : new boolean[] { false, true }) {
            EntityPacketAccumulator<String, String, String> accumulator = accumulator();
            spawnAt(accumulator, 7, UUID_A, LISTED_MOB);
            long last = stay(accumulator);

            if (rides) {
                accumulator.notePassengers(20, new int[] { 7 });
            }
            leaves(accumulator, 7);
            leaves(accumulator, 20);
            times(accumulator, last);

            assertEquals(rides ? 0 : 1, accumulator.removalPoll().stayPutDrops(), "riding " + rides);
        }
    }

    @Test
    void aRiderWhoseVehicleLeftLosesTheSignLater() {
        for (boolean vehicleHeld : new boolean[] { true, false }) {
            EntityPacketAccumulator<String, String, String> accumulator = accumulator();
            spawnAt(accumulator, 7, UUID_A, LISTED_MOB);
            if (vehicleHeld) {
                spawnAt(accumulator, 20, UUID_B, "living");
            }
            long last = stay(accumulator);
            accumulator.notePassengers(20, new int[] { 7 });

            leaves(accumulator, 20);
            accumulator.noteGameTime(last + 20L);
            run(accumulator);
            accumulator.noteGameTime(last + 40L);
            run(accumulator);
            leaves(accumulator, 7);
            times(accumulator, last + 40L);

            String vehicle = vehicleHeld ? "a held vehicle" : "a vehicle no record holds";
            assertFalse(accumulator.tracks(7), vehicle);
            assertTrue(accumulator.dropped().contains(UUID_A), vehicle);
        }
    }

    @Test
    void aSeededMobHiddenAndShownIsKept() {
        for (boolean seeded : new boolean[] { false, true }) {
            EntityPacketAccumulator<String, String, String> accumulator = accumulator();
            accumulator.publishSeeds(ImmutableList.of(),
                    seeded ? ImmutableList.of(new SeededMob(40, UUID_C)) : ImmutableList.of());
            accumulator.adoptSeeds();
            long last = waitFrom(accumulator, 1000L, 20L);

            leaves(accumulator, 40);
            spawnAt(accumulator, 41, UUID_C, LISTED_MOB);
            leaves(accumulator, 41);
            times(accumulator, last);

            assertEquals(seeded ? 0 : 1, accumulator.removalPoll().stayPutDrops(), "seeded " + seeded);
            assertEquals(seeded, accumulator.tracks(41), "seeded " + seeded + ": the mob in the store");
        }
    }

    @Test
    void aHeldMobOfTheStartListIsNotSeeded() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 40, UUID_C, LISTED_MOB);
        accumulator.publishSeeds(ImmutableList.of(), ImmutableList.of(new SeededMob(40, UUID_C)));
        accumulator.adoptSeeds();
        leaves(accumulator, 40);
        run(accumulator);
        assertEquals(1, accumulator.storedCount(), "precondition: the record of 40 was kept into the store");

        accumulator.noteRestart();
        leaves(accumulator, 40);
        spawnAt(accumulator, 41, UUID_C, LISTED_MOB);
        long last = waitFrom(accumulator, 1000L, 20L);
        leaves(accumulator, 41);
        times(accumulator, last);

        assertEquals(1, accumulator.removalPoll().stayPutDrops(),
                "the record took the hiding before the restart, so the later removal of 40 noted nothing after it");
        assertFalse(accumulator.tracks(41), "the showing under 41 earned no sign");
    }

    @Test
    void aMobShownAgainUnderItsOwnIdIsKept() {
        for (int shown : new int[] { 0, 1, 2 }) {
            EntityPacketAccumulator<String, String, String> accumulator = accumulator();
            spawnAt(accumulator, 7, UUID_A, LISTED_MOB);
            long last = stay(accumulator);

            leaves(accumulator, 7);
            run(accumulator);
            UUID again = shown == 2 ? UUID_B : UUID_A;
            if (shown != 0) {
                spawnAt(accumulator, 7, again, LISTED_MOB);
            }
            last = times(accumulator, last);

            String showing = shown == 0 ? "not shown again" : shown == 1 ? "shown again" : "another mob shown as 7";
            assertEquals(shown == 0 ? 1 : 0, accumulator.removalPoll().stayPutDrops(), showing);
            assertEquals(shown == 0, accumulator.dropped().contains(UUID_A), showing + ": the first mob dropped");
            if (shown != 0) {
                last = waitFrom(accumulator, last + 20L, 20L);
                leaves(accumulator, 7);
                times(accumulator, last);

                boolean sign = shown == 1;
                assertEquals(sign ? 0 : 1, accumulator.removalPoll().stayPutDrops(), showing + ": the second leaving");
                assertEquals(sign, accumulator.tracks(7), showing + ": the mob in the store");
                assertEquals(!sign, accumulator.dropped().contains(again), showing + ": its UUID dropped");
            }
        }
    }

    @Test
    void aRecordReplacedBetweenThePollsLookupsNotesNoHiding() {
        for (boolean betweenTheLookups : new boolean[] { false, true }) {
            AtomicReference<Runnable> whileJudged = new AtomicReference<>();
            EntityPacketAccumulator<String, String, String> accumulator = accumulator(
                    EntityBudget.ofBytes(Long.MAX_VALUE), true, spawn -> {
                        Runnable step = whileJudged.getAndSet(null);
                        if (step != null) {
                            step.run();
                        }
                        return kindOf(spawn);
                    });
            spawnAt(accumulator, 7, UUID_A, LISTED_MOB);
            long last = stay(accumulator);

            leaves(accumulator, 7);
            Runnable showOther = () -> spawnAt(accumulator, 7, UUID_B, LISTED_MOB);
            if (betweenTheLookups) {
                whileJudged.set(showOther);
                run(accumulator);
            } else {
                run(accumulator);
                showOther.run();
            }
            last = times(accumulator, last);
            assertEquals(0, accumulator.removalPoll().stayPutDrops(), "precondition: 7 under B is not dropped");

            spawnAt(accumulator, 9, UUID_A, LISTED_MOB);
            leaves(accumulator, 9);
            times(accumulator, last);

            String when = betweenTheLookups ? "B put between the kind and the facts" : "B shown after the poll";
            assertEquals(betweenTheLookups ? 1 : 0, accumulator.removalPoll().stayPutDrops(), when);
            assertEquals(!betweenTheLookups, accumulator.tracks(9), when + ": A shown again in the store");
            assertEquals(betweenTheLookups, accumulator.dropped().contains(UUID_A), when + ": A dropped");
        }
    }

    @Test
    void aLoginForgetsTheSeededMobs() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.publishSeeds(ImmutableList.of(), ImmutableList.of(new SeededMob(40, UUID_C)));
        accumulator.adoptSeeds();

        accumulator.noteLogin(DOWNLOADER);

        assertSeededMobForgotten(accumulator);
    }

    @Test
    void aRespawnForgetsTheSeededMobs() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.publishSeeds(ImmutableList.of(), ImmutableList.of(new SeededMob(40, UUID_C)));
        accumulator.adoptSeeds();

        accumulator.noteRespawn();

        assertSeededMobForgotten(accumulator);
    }

    @Test
    void aLoginInsideAnOpenSeedWindowForgetsTheListItAdopts() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.requestSeeds();
        accumulator.openSeedWindow();

        accumulator.noteLogin(DOWNLOADER);
        accumulator.publishSeeds(ImmutableList.of(), ImmutableList.of(new SeededMob(40, UUID_C)));
        accumulator.adoptSeeds();

        assertSeededMobForgotten(accumulator);
    }

    @Test
    void aRespawnInsideAnOpenSeedWindowForgetsTheListItAdopts() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.requestSeeds();
        accumulator.openSeedWindow();

        accumulator.noteRespawn();
        accumulator.publishSeeds(ImmutableList.of(), ImmutableList.of(new SeededMob(40, UUID_C)));
        accumulator.adoptSeeds();

        assertSeededMobForgotten(accumulator);
    }

    @Test
    void nothingIsAdoptedBeforeThePublication() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, LISTED_MOB);
        spawnAt(accumulator, 8, UUID_B, LISTED_MOB);
        accumulator.adoptSeeds();
        long last = waitFrom(accumulator, 1000L, 20L);

        leaves(accumulator, 7);
        last = times(accumulator, last);
        assertEquals(0, accumulator.removalPoll().stayPutDrops(), "nothing was published, so the rule stayed off");

        accumulator.publishSeeds(ImmutableList.of(), ImmutableList.of());
        accumulator.adoptSeeds();
        last = waitFrom(accumulator, last + 20L, 20L);
        leaves(accumulator, 8);
        times(accumulator, last);
        assertEquals(1, accumulator.removalPoll().stayPutDrops(), "the publication is adopted");
    }

    private static void assertSeededMobForgotten(EntityPacketAccumulator<String, String, String> accumulator) {
        leaves(accumulator, 40);
        spawnAt(accumulator, 41, UUID_C, LISTED_MOB);
        long last = waitFrom(accumulator, 1000L, 20L);
        leaves(accumulator, 41);
        times(accumulator, last);

        assertFalse(accumulator.tracks(41), "no hiding was noted, so the showing earned no sign");
        assertTrue(accumulator.dropped().contains(UUID_C));
    }

    private static void run(EntityPacketAccumulator<String, ?, String> accumulator, double x) {
        RemovalPoll poll = accumulator.removalPoll();
        poll.setting(true);
        poll.player(x, 64.0, 0.0);
        poll.run();
    }

    private static void run(EntityPacketAccumulator<String, ?, String> accumulator) {
        run(accumulator, 0.0);
    }

    /** Adopts an empty start read and stays past the wait; answers the last game time sent. */
    private static long stay(EntityPacketAccumulator<String, ?, String> accumulator) {
        accumulator.publishSeeds(ImmutableList.of(), ImmutableList.of());
        accumulator.adoptSeeds();
        return waitFrom(accumulator, 1000L, 20L);
    }

    /** Stays past the wait from {@code start}; answers the last game time sent. */
    private static long waitFrom(EntityPacketAccumulator<String, ?, String> accumulator, long start, long step) {
        long time = start;
        for (; time <= start + 1820L; time += step) {
            accumulator.noteGameTime(time);
            run(accumulator);
        }
        return time - step;
    }

    private static void leaves(EntityPacketAccumulator<String, ?, String> accumulator, int id) {
        noteRemoved(accumulator, id, EntityStreamEvent.HEALTH_UNKNOWN);
    }

    /** Lets the hold and settle runs pass for a removal after {@code last}; answers the last game time sent. */
    private static long times(EntityPacketAccumulator<String, ?, String> accumulator, long last) {
        long time = last;
        while (time < last + 120L) {
            time += 20L;
            accumulator.noteGameTime(time);
            run(accumulator);
        }
        settle(accumulator);
        return time;
    }

    private static void settle(EntityPacketAccumulator<String, ?, String> accumulator) {
        for (int i = 0; i < SETTLE_RUNS; i++) {
            run(accumulator);
        }
    }

    private static EntityPacketAccumulator.Seed seed(int id, double x, double y, double z) {
        return new EntityPacketAccumulator.Seed(id, OVERWORLD, x, y, z, false);
    }

    private static EntityPacketAccumulator.Seed rollingSeed(int id) {
        return new EntityPacketAccumulator.Seed(id, OVERWORLD, 0.0, 0.0, 0.0, true);
    }

    private static void seedNow(EntityPacketAccumulator<String, ?, String> accumulator,
            EntityPacketAccumulator.Seed... seeds) {
        accumulator.requestSeeds();
        assertTrue(accumulator.openSeedWindow(), "precondition: a seed window opens");
        accumulator.publishSeeds(ImmutableList.copyOf(seeds), null);
        accumulator.adoptSeeds();
    }

    private static TestValue itemPacket(EntityPacketAccumulator<String, TestValue, String> accumulator, int id,
            Object stackKey, int count) {
        TestValue value = new TestValue(ITEM_DATA, new TestStack(stackKey, count));
        accumulator.recordServerCount(id, count, stackKey, ITEM_DATA);
        accumulator.recordData(id, ITEM_DATA, value);
        return value;
    }

    private static void firstPacket(EntityPacketAccumulator<String, TestValue, String> accumulator, int id,
            int count, boolean noGravity) {
        TestValue stack = new TestValue(ITEM_DATA, new TestStack(STONE, count));
        accumulator.recordServerCount(id, count, STONE, ITEM_DATA);
        accumulator.recordData(id, 0, new TestValue(0, (byte) 0));
        accumulator.recordData(id, 1, new TestValue(1, 300));
        accumulator.recordData(id, 3, new TestValue(3, false));
        accumulator.recordData(id, 4, new TestValue(4, false));
        if (noGravity) {
            accumulator.recordData(id, 5, new TestValue(5, true));
        }
        accumulator.recordData(id, ITEM_DATA, stack);
    }

    private static void removedAnsweredNone(EntityPacketAccumulator<String, TestValue, String> accumulator, int id,
            UUID uuid, Object stackKey, int count) {
        spawnAt(accumulator, id, uuid, "item");
        itemPacket(accumulator, id, stackKey, count);
        removedAnsweredNone(accumulator, id);
    }

    private static void removedAnsweredNone(EntityPacketAccumulator<String, TestValue, String> accumulator, int id) {
        EntityStreamEvent event = removal(accumulator, id, () -> true);
        event.answerHopper(false);
        accumulator.append(ImmutableList.of(event));
    }

    private static EntityStreamEvent removal(EntityPacketAccumulator<String, ?, String> accumulator, int id,
            @Nullable BooleanSupplier accepting) {
        return removal(accumulator, id, accepting, 0.0, 0.0, 0);
    }

    private static EntityStreamEvent removal(EntityPacketAccumulator<String, ?, String> accumulator, int id,
            @Nullable BooleanSupplier accepting, double viewX, double viewZ, int viewBlocks) {
        EntityStreamEvent event = accumulator.noteRemoved(id, EntityStreamEvent.HEALTH_UNKNOWN, accepting, viewX, viewZ,
                viewBlocks, MOB_DATA_IDS);
        if (event == null) {
            throw new AssertionError("no record held under " + id);
        }
        return event;
    }

    private static TestStack stackOf(TestValue value) {
        return (TestStack) value.inner;
    }

    private static void assertStack(@Nullable TestValue value, Object stackKey, int count) {
        if (value == null) {
            throw new AssertionError("no value");
        }
        assertEquals(ITEM_DATA, value.dataId);
        assertEquals(stackKey, stackOf(value).key);
        assertEquals(count, stackOf(value).count);
    }

    private static Set<Integer> idsOf(List<PacketEntity<String, String, String>> drained) {
        Set<Integer> ids = new HashSet<>();
        drained.forEach(entity -> ids.add(entity.id()));
        return ids;
    }

    private static void reHomeInModel(Map<Integer, ModelRecord> held, ModelRecord vehicle) {
        Set<Integer> visited = new HashSet<>();
        List<Integer> pending = new ArrayList<>();
        for (int riderId : vehicle.passengers) {
            pending.add(riderId);
        }
        while (!pending.isEmpty()) {
            int riderId = pending.remove(pending.size() - 1);
            if (!visited.add(riderId)) {
                continue;
            }
            ModelRecord rider = held.get(riderId);
            if (rider != null) {
                rider.chunk = vehicle.chunk;
                rider.rider = true;
                for (int next : rider.passengers) {
                    pending.add(next);
                }
            }
        }
    }

    private static final class TestValue {
        private final int dataId;
        private final Object inner;

        private TestValue(int dataId, Object inner) {
            this.dataId = dataId;
            this.inner = inner;
        }
    }

    private static final class TestStack {
        private final Object key;
        private int count;

        private TestStack(Object key, int count) {
            this.key = key;
            this.count = count;
        }
    }

    private static final class ModelRecord {
        private final UUID uuid;
        private long chunk;
        private int[] passengers = new int[0];
        private boolean rider;

        private ModelRecord(UUID uuid, long chunk) {
            this.uuid = uuid;
            this.chunk = chunk;
        }
    }
}
