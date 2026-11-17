// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.ints.IntSets;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.VecDelta;
import net.minecraft.network.syncher.EntityDataSerializer;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.core.EntityBudget;
import world.thearchive.wdl.core.SendRangeEstimator;
import world.thearchive.wdl.core.SendRangeSampler;
import world.thearchive.wdl.testsupport.TestRegistries;

class EntityPacketCaptureTest {
    private static final UUID VEHICLE_UUID = new UUID(0, 1);
    private static final UUID RIDER_UUID = new UUID(0, 2);
    private static final String OVERWORLD = "minecraft:overworld";

    // Not the game's own health data id, so production code that hard-coded that id would find no health here.
    private static final int HEALTH = 40;

    @BeforeAll
    static void bootstrapVanillaStatics() {
        TestRegistries.frozen();
    }

    @Test
    void aRotationOnlyMoveLeavesTheRiderHomedOnItsVehiclesChunk() {
        // A rider's held coordinates are not moved with its vehicle, so a chunk key recomputed from them reverts the
        // re-home onto its vehicle.
        long boardingChunk = new ChunkPos(0, 0).pack();
        long farChunk = new ChunkPos(4, 0).pack();
        EntityPacketCapture capture = capture();
        capture.spawn(1, VEHICLE_UUID, boardingChunk, entityPos(8.0, 64.0, 8.0), addEntity(1, VEHICLE_UUID));
        capture.spawn(2, RIDER_UUID, boardingChunk, entityPos(8.0, 65.0, 9.0), addEntity(2, RIDER_UUID));
        capture.recordPassengers(1, new int[] { 2 });
        capture.reposition(1, farChunk, entityPos(72.0, 64.0, 8.0));

        capture.onMove(2, new ClientboundMoveEntityPacket.Rot(2, (byte) 64, (byte) 0, true));

        assertEquals(Set.of(farChunk), capture.chunks(OVERWORLD),
                "a head turn must not move the rider back to the chunk it boarded in");
        assertEquals(90f, position(capture, 2).yRot(),
                "the new rotation still has to be recorded, unpacked from the packet's byte turn");
        assertEquals(8.0, position(capture, 2).x(), "a rotation-only packet carries no position to apply");
    }

    @Test
    void aPositionCarryingMoveRehomesTheEntityToTheChunkItEndsIn() {
        EntityPacketCapture capture = capture();
        capture.spawn(1, VEHICLE_UUID, new ChunkPos(0, 0).pack(), entityPos(12.0, 64.0, 8.0),
                addEntity(1, VEHICLE_UUID));

        // A relative move is a delta in 1/4096 of a block off the held position.
        capture.onMove(1, new ClientboundMoveEntityPacket.PosRot(1,
                new VecDelta.Linear((short) (7 * 4096), (short) 0, (short) 0), (byte) 0, (byte) 0, true));

        assertEquals(19.0, position(capture, 1).x(), "the delta resolves against the held position");
        assertEquals(Set.of(new ChunkPos(1, 0).pack()), capture.chunks(OVERWORLD),
                "a move that carries a position re-homes the entity to the chunk it ends in");
    }

    @Test
    void aSteppedMoveLandsTheEntityAtTheEndOfItsPath() {
        EntityPacketCapture capture = capture();
        capture.spawn(1, VEHICLE_UUID, new ChunkPos(0, 0).pack(), entityPos(12.0, 64.0, 8.0),
                addEntity(1, VEHICLE_UUID));

        // A living entity's walk arrives as steps, each a delta off the step before it.
        capture.onMove(1, new ClientboundMoveEntityPacket.PosRot(1, new VecDelta.Stepped(List.of(
                new VecDelta.Stepped.DeltaStep((short) (3 * 4096), (short) 0, (short) 0, 1),
                new VecDelta.Stepped.DeltaStep((short) (4 * 4096), (short) 0, (short) 0, 2))),
                (byte) 0, (byte) 0, true));

        assertEquals(19.0, position(capture, 1).x(), "the steps resolve in turn against the held position");
        assertEquals(Set.of(new ChunkPos(1, 0).pack()), capture.chunks(OVERWORLD),
                "the entity is re-homed to the chunk the path ends in");
    }

    @Test
    void aKilledMobIsDroppedOnThePoll() {
        EntityPacketCapture capture = capture();
        spawn(capture, 1, EntityTypes.ZOMBIE);
        syncValue(capture, 1, EntityDataSerializers.FLOAT, 0.0f);
        capture.onEntityEvent(1, (byte) 3);
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(1), HEALTH);

        capture.removalPoll().run();

        assertFalse(capture.tracks(1), "a mob announced dead with no health left leaves the download");
        assertEquals(1, capture.removalPoll().deathDrops(), "the drop is counted as a death");
    }

    @Test
    void aMobWithHealthLeftIsKept() {
        EntityPacketCapture capture = capture();
        spawn(capture, 1, EntityTypes.ZOMBIE);
        syncValue(capture, 1, EntityDataSerializers.FLOAT, 4.0f);
        capture.onEntityEvent(1, (byte) 3);
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(1), HEALTH);

        assertKeptOnThePoll(capture, 1, "a mob with health left did not die, whatever event came with it");
    }

    @Test
    void aMobWhoseHealthNeverCameIsKept() {
        EntityPacketCapture capture = capture();
        spawn(capture, 1, EntityTypes.ZOMBIE);
        capture.onEntityEvent(1, (byte) 3);
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(1), HEALTH);

        assertKeptOnThePoll(capture, 1, "a health value never synced counts as alive");
    }

    @Test
    void aValueOfAnotherTypeUnderTheHealthIdIsNotHealth() {
        EntityPacketCapture capture = capture();
        spawn(capture, 1, EntityTypes.ZOMBIE);
        syncValue(capture, 1, EntityDataSerializers.INT, 0);
        capture.onEntityEvent(1, (byte) 3);
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(1), HEALTH);

        assertKeptOnThePoll(capture, 1, "only a float under the health id is read as health");
    }

    @Test
    void aMobThatOnlyLeftViewIsKept() {
        EntityPacketCapture capture = capture();
        spawn(capture, 1, EntityTypes.ZOMBIE);
        syncValue(capture, 1, EntityDataSerializers.FLOAT, 0.0f);
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(1), HEALTH);

        assertKeptOnThePoll(capture, 1, "a removal with no end event is a mob leaving view, not a death");
    }

    @Test
    void aSnowballAndAnEggEndWithTheEndEvent() {
        EntityPacketCapture capture = capture();
        spawn(capture, 2, EntityTypes.SNOWBALL);
        spawn(capture, 3, EntityTypes.EGG);
        capture.onEntityEvent(2, (byte) 3);
        capture.onEntityEvent(3, (byte) 3);
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(2), HEALTH);
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(3), HEALTH);

        capture.removalPoll().run();

        assertFalse(capture.tracks(2), "a snowball that broke leaves the download");
        assertFalse(capture.tracks(3), "an egg that broke leaves the download");
        assertEquals(2, capture.removalPoll().projectileDrops(), "both drops are counted as ended projectiles");
    }

    @Test
    void aFireworkEndsWithItsBurst() {
        EntityPacketCapture capture = capture();
        spawn(capture, 4, EntityTypes.FIREWORK_ROCKET);
        spawn(capture, 5, EntityTypes.FIREWORK_ROCKET);
        capture.onEntityEvent(4, (byte) 17);
        capture.onEntityEvent(5, (byte) 3);
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(4), HEALTH);
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(5), HEALTH);

        capture.removalPoll().run();

        assertFalse(capture.tracks(4), "a rocket that burst leaves the download");
        assertTrue(capture.tracks(5), "a rocket ends by its burst, not by the end event");
        assertEquals(1, capture.removalPoll().projectileDrops(), "only the burst rocket is counted");
    }

    @Test
    void anotherKindIsKeptEvenWithTheEndEventAndZeroFloat() {
        EntityPacketCapture capture = capture();
        spawn(capture, 6, EntityTypes.ARROW);
        syncValue(capture, 6, EntityDataSerializers.FLOAT, 0.0f);
        capture.onEntityEvent(6, (byte) 3);
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(6), HEALTH);

        assertKeptOnThePoll(capture, 6, "an entity neither living nor thrown is never dropped by these rules");
    }

    @Test
    void otherEventNumbersMarkNothing() {
        EntityPacketCapture capture = capture();
        spawn(capture, 1, EntityTypes.ZOMBIE);
        syncValue(capture, 1, EntityDataSerializers.FLOAT, 0.0f);
        capture.onEntityEvent(1, (byte) 2);
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(1), HEALTH);

        assertKeptOnThePoll(capture, 1, "an event number other than the end is no announcement of death");

        EntityPacketCapture rocketCapture = capture();
        spawn(rocketCapture, 4, EntityTypes.FIREWORK_ROCKET);
        rocketCapture.onEntityEvent(4, (byte) 2);
        rocketCapture.onRemoval(new ClientboundRemoveEntitiesPacket(4), HEALTH);

        assertKeptOnThePoll(rocketCapture, 4,
                "an event number other than the burst is no announcement that a rocket ended");
    }

    @Test
    void aRemovalNamingSeveralIdsJudgesEachOnItsOwn() {
        assertOnlyTheKilledMobIsDropped(1, 7, 8, new ClientboundRemoveEntitiesPacket(7, 1, 8));
        assertOnlyTheKilledMobIsDropped(11, 17, 18, new ClientboundRemoveEntitiesPacket(11, 18, 17));
    }

    private static void assertOnlyTheKilledMobIsDropped(int killed, int leftView, int hurt,
            ClientboundRemoveEntitiesPacket removal) {
        EntityPacketCapture capture = capture();
        spawn(capture, killed, EntityTypes.ZOMBIE);
        syncValue(capture, killed, EntityDataSerializers.FLOAT, 0.0f);
        capture.onEntityEvent(killed, (byte) 3);
        spawn(capture, leftView, EntityTypes.ZOMBIE);
        syncValue(capture, leftView, EntityDataSerializers.FLOAT, 0.0f);
        spawn(capture, hurt, EntityTypes.ZOMBIE);
        syncValue(capture, hurt, EntityDataSerializers.FLOAT, 4.0f);
        capture.onEntityEvent(hurt, (byte) 3);
        capture.onRemoval(removal, HEALTH);

        capture.removalPoll().run();

        assertFalse(capture.tracks(killed), "the killed mob leaves the download");
        assertTrue(capture.tracks(leftView), "a mob with no end event in the same packet stays");
        assertTrue(capture.tracks(hurt), "a mob with health left in the same packet stays");
        assertEquals(1, capture.removalPoll().deathDrops(), "one removal packet drops only the one dead mob");
    }

    private static void assertKeptOnThePoll(EntityPacketCapture capture, int id, String why) {
        capture.removalPoll().run();

        assertTrue(capture.tracks(id), why);
        assertEquals(2, capture.removalPoll().polled(), "the spawn and the removal were both queued and judged");
    }

    private static void spawn(EntityPacketCapture capture, int id, EntityType<?> type) {
        UUID uuid = new UUID(1, id);
        capture.spawn(id, uuid, new ChunkPos(0, 0).pack(), entityPos(0.0, 64.0, 0.0),
                new ClientboundAddEntityPacket(id, uuid, 0.0, 64.0, 0.0, 0f, 0f, type, 0, Vec3.ZERO, 0.0));
    }

    private static <T> void syncValue(EntityPacketCapture capture, int id, EntityDataSerializer<T> serializer,
            T value) {
        capture.accept(new ClientboundSetEntityDataPacket(id,
                List.of(new SynchedEntityData.DataValue<>(HEALTH, serializer, value))), IntSets.EMPTY_SET);
    }

    private static EntityPacketCapture capture() {
        return new EntityPacketCapture(false, new SendRangeEstimator(),
                new SendRangeSampler(System::nanoTime, false), OVERWORLD,
                EntityBudget.ofBytes(Long.MAX_VALUE));
    }

    private static EntityPos position(EntityPacketCapture capture, int id) {
        EntityPos pos = capture.positionOf(id);
        if (pos == null) {
            throw new AssertionError("entity " + id + " is not accumulated");
        }
        return pos;
    }

    private static EntityPos entityPos(double x, double y, double z) {
        return new EntityPos(x, y, z, 0f, 0f);
    }

    private static ClientboundAddEntityPacket addEntity(int id, UUID uuid) {
        return new ClientboundAddEntityPacket(id, uuid, 0.0, 64.0, 0.0, 0f, 0f, EntityTypes.PIG, 0, Vec3.ZERO, 0.0);
    }
}
