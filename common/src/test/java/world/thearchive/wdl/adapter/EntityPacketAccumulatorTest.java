// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.core.EntityBudget;
import world.thearchive.wdl.core.EntityStreamEvent;
import world.thearchive.wdl.core.ItemCounts;
import world.thearchive.wdl.core.PlayerEntityIds;
import world.thearchive.wdl.core.RemovalRules;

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

    private static EntityPacketAccumulator<String, String, String> accumulator() {
        return accumulator(EntityBudget.ofBytes(Long.MAX_VALUE));
    }

    private static EntityPacketAccumulator<String, String, String> accumulator(EntityBudget budget) {
        return accumulator(budget, true);
    }

    private static EntityPacketAccumulator<String, String, String> accumulator(EntityBudget budget,
            boolean pickupRules) {
        PlayerEntityIds players = new PlayerEntityIds();
        players.login(DOWNLOADER);
        return new EntityPacketAccumulator<>(OVERWORLD, EntityPacketAccumulatorTest::kindOf, budget, players,
                pickupRules);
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

    private static void spawnAt(EntityPacketAccumulator<String, String, String> accumulator, int id, UUID uuid,
            String spawn) {
        accumulator.spawn(id, uuid, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), spawn);
    }

    private static void keep(EntityPacketAccumulator<String, String, String> accumulator, int id) {
        accumulator.noteRemoved(id, 5.0f);
        accumulator.removalPoll().run();
    }

    private static void kill(EntityPacketAccumulator<String, String, String> accumulator, int id) {
        accumulator.recordEndSignal(id);
        accumulator.noteRemoved(id, 0.0f);
        accumulator.removalPoll().run();
    }

    private static void removeAndPoll(EntityPacketAccumulator<String, String, String> accumulator, int id) {
        accumulator.noteRemoved(id, EntityStreamEvent.HEALTH_UNKNOWN);
        accumulator.removalPoll().run();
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
        assertEquals(Set.of(), accumulator.chunks(OVERWORLD), "drained entries leave the accumulator");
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

        assertEquals(Set.of(FAR), accumulator.chunks(OVERWORLD), "re-homed to the new chunk");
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

        assertEquals(Set.of(), accumulator.chunks(OVERWORLD), "no spawn, no entry");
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

        assertEquals(Set.of(CHUNK, FAR), accumulator.chunks(OVERWORLD));
        assertEquals(1, accumulator.dropChunk(OVERWORLD, CHUNK).size(), "only the drained chunk");
        assertEquals(Set.of(FAR), accumulator.chunks(OVERWORLD), "the other chunk is still held");
    }

    @Test
    void settingPassengersReHomesTheRidersToTheVehiclesChunk() {
        // A rider is positioned client-side at its vehicle, so the server need not move it; left alone its accumulated
        // chunk would lag the vehicle and they would drain in different batches and fail to nest.
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(1, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "vehicle");
        accumulator.spawn(2, UUID_B, FAR, new EntityPos(0, 0, 0, 0f, 0f), "rider"); // a different chunk at spawn

        accumulator.recordPassengers(1, new int[] { 2 });

        assertEquals(Set.of(CHUNK), accumulator.chunks(OVERWORLD), "the rider joined the vehicle's chunk");
        assertEquals(2, accumulator.dropChunk(OVERWORLD, CHUNK).size(), "vehicle and rider drain in one batch");
    }

    @Test
    void movingTheVehicleCarriesItsRidersToTheNewChunk() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(1, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "vehicle");
        accumulator.spawn(2, UUID_B, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "rider");
        accumulator.recordPassengers(1, new int[] { 2 });

        accumulator.reposition(1, FAR, new EntityPos(300, 64, 305, 0f, 0f));

        assertEquals(Set.of(FAR), accumulator.chunks(OVERWORLD), "the rider followed the vehicle to the new chunk");
        assertEquals(2, accumulator.dropChunk(OVERWORLD, FAR).size(), "vehicle and rider still drain together");
    }

    @Test
    void aPassengerArrivingAfterItsVehiclesSetPassengersIsNotReHomed() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(1, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "vehicle");
        accumulator.recordPassengers(1, new int[] { 2 });
        accumulator.spawn(2, UUID_B, FAR, new EntityPos(0, 0, 0, 0f, 0f), "rider");

        assertEquals(Set.of(CHUNK, FAR), accumulator.chunks(OVERWORLD),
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

        assertEquals(Set.of(CHUNK), accumulator.chunks(OVERWORLD), "the whole stack joined the vehicle's chunk");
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

        assertEquals(Set.of(CHUNK), accumulator.chunks(OVERWORLD), "both riders joined the vehicle's chunk");
        assertEquals(4, accumulator.dropChunk(OVERWORLD, CHUNK).size(), "so all four drain in one batch");
    }

    private static int[] passengersOf(List<PacketEntity<String, String, String>> drained, int id) {
        return drained.stream().filter(entity -> entity.id() == id).findFirst().orElseThrow().passengers();
    }

    @Test
    void aPassengerCycleTerminates() throws Exception {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(1, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "vehicle");
        accumulator.spawn(2, UUID_B, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "rider");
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
        assertEquals(Set.of(FAR), accumulator.chunks(OVERWORLD), "and the cycle re-homes to the vehicle's chunk");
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
        assertEquals(Set.of(CHUNK), accumulator.chunks(OVERWORLD), "the entity of the other dimension is held");
        assertEquals(UUID_A, accumulator.dropChunk(OVERWORLD, CHUNK).get(0).uuid(),
                "and drains under the dimension it was announced in, which is the folder it belongs in");
    }

    @Test
    void aRespawnIntoTheSameDimensionOrphansNothing() {
        // A death sends the same dimension marker a portal does.
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(1, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "mob");

        accumulator.enterDimension(OVERWORLD);

        assertEquals(Set.of(CHUNK), accumulator.chunks(OVERWORLD), "the held entity is still this world's");
        assertEquals(1, accumulator.dropChunk(OVERWORLD, CHUNK).size());
    }

    @Test
    void everyDimensionHeldForIsReportedSoTheFinishCanSettleThemSeparately() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(1, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "this-world");
        accumulator.enterDimension(NETHER);
        accumulator.spawn(2, UUID_B, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "other-world");
        accumulator.spawn(3, new UUID(0, 3), FAR, new EntityPos(0, 0, 0, 0f, 0f), "other-world-elsewhere");

        assertEquals(Set.of(OVERWORLD, NETHER), accumulator.heldDimensions(),
                "both worlds are named, so neither can be settled by the other's captured positions");
        assertEquals(Set.of(CHUNK, FAR), accumulator.chunks(NETHER), "and each names only its own chunks");
        assertEquals(1, accumulator.dropChunk(NETHER, CHUNK).size(), "draining one leaves the other world alone");
        assertEquals(Set.of(CHUNK), accumulator.chunks(OVERWORLD));
        assertEquals(Set.of(OVERWORLD, NETHER), accumulator.heldDimensions(),
                "the nether still holds its other chunk, so it is still named");
    }

    @Test
    void aRiderHeldForAnotherDimensionIsNotReHomedToTheVehicle() {
        // A Flashback replay of a recording that spans a proxy switch to another backend server with the same
        // registries keeps the recorded entity ids, which that server numbered from its own counter, so a vehicle can
        // name a passenger id still held for an entity of the world the player left. Where the two worlds' dimension
        // ids differ, re-homing on the id alone would move that entity to a chunk position taken from the other world.
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(1, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "vehicle");
        // This world's entity is seated under the recycled id, so descending past that id would re-home an
        // entity of this world from a passenger list belonging to another one.
        accumulator.spawn(3, new UUID(0, 3), ELSEWHERE, new EntityPos(0, 0, 0, 0f, 0f), "this world, seated below");
        accumulator.enterDimension(NETHER);
        accumulator.spawn(2, UUID_B, FAR, new EntityPos(0, 0, 0, 0f, 0f), "recycled id, another world");
        accumulator.recordPassengers(2, new int[] { 3 });

        accumulator.recordPassengers(1, new int[] { 2 });

        assertEquals(Set.of(FAR), accumulator.chunks(NETHER), "the entity of the other world kept its own chunk");
        assertEquals(Set.of(CHUNK, ELSEWHERE), accumulator.chunks(OVERWORLD),
                "and the walk stopped at it rather than reaching through it");
        assertEquals(1, accumulator.dropChunk(OVERWORLD, CHUNK).size(), "so the vehicle drains alone");
    }

    @Test
    void dropUuidDropsEveryFrameOfThatUuidUnderEveryId() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.spawn(7, UUID_A, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "older-id");
        accumulator.spawn(8, UUID_B, CHUNK, new EntityPos(0, 0, 0, 0f, 0f), "neighbor");
        accumulator.enterDimension(NETHER);
        accumulator.spawn(9, UUID_A, FAR, new EntityPos(0, 0, 0, 0f, 0f), "newer-id");

        assertEquals(2, accumulator.dropUuid(UUID_A), "a parrot that hopped off and on has a frame per id");

        assertFalse(accumulator.tracks(7));
        assertFalse(accumulator.tracks(9), "in every dimension");
        assertTrue(accumulator.tracks(8), "and nothing else is dropped");
        assertEquals(0, accumulator.dropUuid(UUID_A));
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
        accumulator.noteRemoved(7, 0.0f);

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
        accumulator.noteRemoved(7, 0.0f);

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

        accumulator.noteRemoved(7, 0.0f);

        assertTrue(accumulator.tracks(7), "only the poll removes a record");
    }

    @Test
    void anEndSignalEndsThrownEntitiesAndBurstEndsFireworks() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "thrown");
        spawnAt(accumulator, 8, UUID_B, "firework");
        accumulator.recordEndSignal(7);
        accumulator.recordBurstSignal(8);
        accumulator.noteRemoved(7, EntityStreamEvent.HEALTH_UNKNOWN);
        accumulator.noteRemoved(8, EntityStreamEvent.HEALTH_UNKNOWN);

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
        accumulator.noteRemoved(7, 0.0f);
        spawnAt(accumulator, 8, UUID_B, "firework");
        accumulator.recordBurstSignal(8);
        spawnAt(accumulator, 8, UUID_B, "firework");
        accumulator.noteRemoved(8, EntityStreamEvent.HEALTH_UNKNOWN);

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
        accumulator.noteRemoved(7, 0.0f);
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
        accumulator.noteRemoved(7, 0.0f);

        accumulator.removalPoll().run();

        assertFalse(accumulator.tracks(7));
        assertTrue(accumulator.tracks(9));
        assertFalse(accumulator.dropped().contains(UUID_A), "a record still holds that UUID");
    }

    @Test
    void aRemovalOfAnIdNotHeldAppendsNothing() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.noteRemoved(99, 0.0f);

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

        spawnAt(accumulator, 8, UUID_B, "living");
        accumulator.dropUuid(UUID_B);
        assertFalse(accumulator.holdsUuid(UUID_B), "a UUID drain counts down");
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

        assertEquals(Set.of(7, 8), idsOf(drained), "the store copy drains with the record in view");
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
    void aStoreCopyIsDiscardedWhenTheRecordOfItsIdIsDroppedByUuid() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "living");
        keep(accumulator, 7);
        spawnAt(accumulator, 7, UUID_A, "living");

        assertEquals(1, accumulator.dropUuid(UUID_A), "the store copy is replaced by the record, not taken as well");

        assertEquals(1, accumulator.replacedCopies());
        assertEquals(0, accumulator.storedCount());
        assertFalse(accumulator.holdsUuid(UUID_A));
        assertFalse(accumulator.tracks(7));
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

        assertEquals(Set.of(CHUNK), accumulator.chunks(OVERWORLD));
        assertEquals(Set.of(FAR), accumulator.chunks(NETHER));
        assertEquals(Set.of(OVERWORLD, NETHER), accumulator.heldDimensions());

        assertEquals(1, accumulator.dropChunk(OVERWORLD, CHUNK).size());
        assertEquals(1, accumulator.dropChunk(NETHER, FAR).size());
        assertEquals(Set.of(), accumulator.chunks(OVERWORLD));
        assertEquals(Set.of(), accumulator.chunks(NETHER));
        assertEquals(Set.of(), accumulator.heldDimensions(), "an emptied store names no dimension");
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
        assertEquals(Set.of(1, 2), idsOf(drained));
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
    void dropUuidTakesTheStoresCopiesOfItsUuid() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "living");
        spawnAt(accumulator, 8, UUID_A, "living");
        keep(accumulator, 7);

        assertEquals(2, accumulator.dropUuid(UUID_A), "the record in view and the stored copy");

        assertFalse(accumulator.tracks(7));
        assertFalse(accumulator.tracks(8));
        assertEquals(0, accumulator.storedCount());
        assertFalse(accumulator.holdsUuid(UUID_A));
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
                accumulator.noteRemoved(id, EntityStreamEvent.HEALTH_UNKNOWN);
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
        accumulator.recordServerCount(7, 10);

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
        accumulator.recordServerCount(7, 10);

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
        accumulator.recordServerCount(7, 10);

        accumulator.noteTake(7, NO_PLAYER, 4);
        accumulator.noteTake(7, DOWNLOADER, 6);
        accumulator.noteOtherPacket();
        removeAndPoll(accumulator, 7);

        assertEquals(1, accumulator.removalPoll().latePickupDrops(), "6 matches 10 less the mob's 4");
        assertFalse(accumulator.tracks(7));

        spawnAt(accumulator, 8, UUID_B, "item");
        accumulator.recordServerCount(8, 10);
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
        accumulator.recordServerCount(7, -56);

        accumulator.noteTake(7, DOWNLOADER, 7);
        accumulator.noteOtherPacket();
        removeAndPoll(accumulator, 7);

        assertEquals(1, accumulator.removalPoll().latePickupDrops());
    }

    @Test
    void aTakeWithNoAmountIsPlayersTakeOfAnyCount() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        spawnAt(accumulator, 7, UUID_A, "item");
        accumulator.recordServerCount(7, 10);

        accumulator.noteTake(7, DOWNLOADER, ItemCounts.NO_AMOUNT);
        accumulator.noteOtherPacket();
        removeAndPoll(accumulator, 7);

        assertEquals(1, accumulator.removalPoll().latePickupDrops());
    }

    @Test
    void aRemovedPlayerNoLongerCollects() {
        EntityPacketAccumulator<String, String, String> accumulator = accumulator();
        accumulator.notePlayerSpawn(OTHER_PLAYER);
        accumulator.noteRemoved(OTHER_PLAYER, EntityStreamEvent.HEALTH_UNKNOWN);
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
            int operation = random.nextInt(10);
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
            } else if (operation == 8) {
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
            } else {
                UUID uuid = uuids[random.nextInt(uuids.length)];
                accumulator.dropUuid(uuid);
                held.entrySet().removeIf(entry -> {
                    boolean taken = entry.getValue().uuid.equals(uuid);
                    if (taken) {
                        stored.remove(entry.getKey());
                    }
                    return taken;
                });
                stored.values().removeIf(record -> record.uuid.equals(uuid));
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
                        accumulator.noteRemoved(id, 0.0f);
                    } else {
                        accumulator.noteRemoved(id, 5.0f);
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
        for (String dimension : List.copyOf(accumulator.heldDimensions())) {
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
