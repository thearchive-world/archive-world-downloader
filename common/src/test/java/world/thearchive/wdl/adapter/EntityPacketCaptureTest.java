// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.ints.IntSets;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.Registry;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundAddMobPacket;
import net.minecraft.network.protocol.game.ClientboundAddPlayerPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.network.protocol.game.ClientboundTakeItemEntityPacket;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializer;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelType;
import net.minecraft.world.level.dimension.DimensionType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.core.EntityBudget;
import world.thearchive.wdl.core.PlayerEntityIds;
import world.thearchive.wdl.core.SendRangeEstimator;
import world.thearchive.wdl.core.SendRangeSampler;
import world.thearchive.wdl.testsupport.TestRegistries;

class EntityPacketCaptureTest {
    private static final UUID VEHICLE_UUID = new UUID(0, 1);
    private static final UUID RIDER_UUID = new UUID(0, 2);
    private static final String OVERWORLD = "minecraft:overworld";

    // Not the game's own health and item data ids, so production code that hard-coded either would find no value here.
    private static final int HEALTH = 40;
    private static final int ITEM_DATA = 41;

    private static final int DOWNLOADER = 100;
    private static final int OTHER_PLAYER = 101;

    @BeforeAll
    static void bootstrapVanillaStatics() {
        TestRegistries.bootstrap();
    }

    @Test
    void aRotationOnlyMoveLeavesTheRiderHomedOnItsVehiclesChunk() {
        // A rider's held coordinates are not moved with its vehicle, so a chunk key recomputed from them reverts the
        // re-home onto its vehicle.
        long boardingChunk = ChunkPos.asLong(0, 0);
        long farChunk = ChunkPos.asLong(4, 0);
        EntityPacketCapture capture = capture();
        capture.spawn(1, VEHICLE_UUID, boardingChunk, entityPos(8.0, 64.0, 8.0), addEntity(1, VEHICLE_UUID));
        capture.spawn(2, RIDER_UUID, boardingChunk, entityPos(8.0, 65.0, 9.0), addEntity(2, RIDER_UUID));
        capture.recordPassengers(1, new int[] { 2 });
        capture.reposition(1, farChunk, entityPos(72.0, 64.0, 8.0));

        capture.onMove(2, (short) 0, (short) 0, (short) 0,
                new ClientboundMoveEntityPacket.class_2030(2, (byte) 64, (byte) 0, true));

        assertEquals(ImmutableSet.of(farChunk), capture.chunks(OVERWORLD),
                "a head turn must not move the rider back to the chunk it boarded in");
        assertEquals(90f, position(capture, 2).yRot(),
                "the new rotation still has to be recorded, unpacked from the packet's byte turn");
        assertEquals(8.0, position(capture, 2).x(), "a rotation-only packet carries no position to apply");
    }

    @Test
    void aPositionCarryingMoveRehomesTheEntityToTheChunkItEndsIn() {
        EntityPacketCapture capture = capture();
        capture.spawn(1, VEHICLE_UUID, ChunkPos.asLong(0, 0), entityPos(12.0, 64.0, 8.0), addEntity(1, VEHICLE_UUID));

        // A relative move is a delta in 1/4096 of a block off the held position.
        capture.onMove(1, (short) (7 * 4096), (short) 0, (short) 0,
                new ClientboundMoveEntityPacket.class_2029(1, 7 * 4096, 0, 0,
                        (byte) 0, (byte) 0, true));

        assertEquals(19.0, position(capture, 1).x(), "the delta resolves against the held position");
        assertEquals(ImmutableSet.of(ChunkPos.asLong(1, 0)), capture.chunks(OVERWORLD),
                "a move that carries a position re-homes the entity to the chunk it ends in");
    }

    @Test
    void aMovedAxisIsRoundedDownAsTheServerRoundsIt() {
        EntityPacketCapture capture = capture();
        double upperHalf = 12.0 + 0.75 / 4096.0;
        capture.spawn(1, VEHICLE_UUID, ChunkPos.asLong(0, 0), entityPos(upperHalf, 64.0, 8.0),
                addEntity(1, VEHICLE_UUID));

        capture.onMove(1, (short) 1, (short) 0, (short) 0,
                new ClientboundMoveEntityPacket.class_2029(1, 1, 0, 0,
                        (byte) 0, (byte) 0, true));

        assertEquals(12.0 + 1.0 / 4096.0, position(capture, 1).x(),
                "the server counts a move from its own number, which it rounds down, not from the nearest one");
    }

    @Test
    void anAxisWithZeroDeltaKeepsItsValue() {
        EntityPacketCapture capture = capture();
        double upperHalf = 64.0 + 0.75 / 4096.0;
        capture.spawn(1, VEHICLE_UUID, ChunkPos.asLong(0, 0), entityPos(12.0, upperHalf, 8.0),
                addEntity(1, VEHICLE_UUID));

        capture.onMove(1, (short) 1, (short) 0, (short) 0,
                new ClientboundMoveEntityPacket.class_2029(1, 1, 0, 0,
                        (byte) 0, (byte) 0, true));

        assertEquals(upperHalf, position(capture, 1).y(), "an axis the move leaves alone keeps the value it holds");
    }

    @Test
    void aKilledMobIsDroppedOnThePoll() {
        EntityPacketCapture capture = capture();
        spawnZombie(capture, 1);
        syncValue(capture, 1, EntityDataSerializers.FLOAT, 0.0f);
        capture.onEntityEvent(1, (byte) 3);
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(1), HEALTH);

        capture.removalPoll().run();

        assertFalse(capture.tracks(1), "a mob announced dead with no health left leaves the download");
        assertEquals(1, capture.removalPoll().deathDrops(), "the drop is counted as a death");
    }

    @Test
    void aMobKilledWithItsHealthFromTheSpawnIsDropped() {
        EntityPacketCapture capture = capture();
        capture.accept(zombieSpawn(1, new UUID(1, 1), ImmutableList.of(new SynchedEntityData.DataItem<>(
                new EntityDataAccessor<>(HEALTH, EntityDataSerializers.FLOAT), 0.0f))), IntSets.EMPTY_SET);
        capture.onEntityEvent(1, (byte) 3);
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(1), HEALTH);

        capture.removalPoll().run();

        assertFalse(capture.tracks(1), "the health the spawn packet carried is the held record's health");
        assertEquals(1, capture.removalPoll().deathDrops(), "the drop is counted as a death");
    }

    @Test
    void aMobWithHealthLeftIsKept() {
        EntityPacketCapture capture = capture();
        spawnZombie(capture, 1);
        syncValue(capture, 1, EntityDataSerializers.FLOAT, 4.0f);
        capture.onEntityEvent(1, (byte) 3);
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(1), HEALTH);

        assertKeptOnThePoll(capture, 1, "a mob with health left did not die, whatever event came with it");
    }

    @Test
    void aMobWhoseHealthNeverCameIsKept() {
        EntityPacketCapture capture = capture();
        spawnZombie(capture, 1);
        capture.onEntityEvent(1, (byte) 3);
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(1), HEALTH);

        assertKeptOnThePoll(capture, 1, "a health value never synced counts as alive");
    }

    @Test
    void aValueOfAnotherTypeUnderTheHealthIdIsNotHealth() {
        EntityPacketCapture capture = capture();
        spawnZombie(capture, 1);
        syncValue(capture, 1, EntityDataSerializers.INT, 0);
        capture.onEntityEvent(1, (byte) 3);
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(1), HEALTH);

        assertKeptOnThePoll(capture, 1, "only a float under the health id is read as health");
    }

    @Test
    void aMobThatOnlyLeftViewIsKept() {
        EntityPacketCapture capture = capture();
        spawnZombie(capture, 1);
        syncValue(capture, 1, EntityDataSerializers.FLOAT, 0.0f);
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(1), HEALTH);

        assertKeptOnThePoll(capture, 1, "a removal with no end event is a mob leaving view, not a death");
    }

    @Test
    void aSnowballAndAnEggEndWithTheEndEvent() {
        EntityPacketCapture capture = capture();
        spawn(capture, 2, 61);
        spawn(capture, 3, 62);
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
        spawn(capture, 4, 76);
        spawn(capture, 5, 76);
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
        spawn(capture, 6, 1);
        syncValue(capture, 6, EntityDataSerializers.FLOAT, 0.0f);
        capture.onEntityEvent(6, (byte) 3);
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(6), HEALTH);

        assertKeptOnThePoll(capture, 6, "an entity neither living nor thrown is never dropped by these rules");
    }

    @Test
    void otherEventNumbersMarkNothing() {
        EntityPacketCapture capture = capture();
        spawnZombie(capture, 1);
        syncValue(capture, 1, EntityDataSerializers.FLOAT, 0.0f);
        capture.onEntityEvent(1, (byte) 2);
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(1), HEALTH);

        assertKeptOnThePoll(capture, 1, "an event number other than the end is no announcement of death");

        EntityPacketCapture rocketCapture = capture();
        spawn(rocketCapture, 4, 76);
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

    @Test
    void aTakePacketReachesTheAccumulator() {
        EntityPacketCapture capture = capture();
        spawn(capture, 7, 2);

        capture.accept(take(7, DOWNLOADER, 1), IntSets.EMPTY_SET);
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(7), HEALTH);
        capture.removalPoll().run();

        assertFalse(capture.tracks(7), "the downloader's take right before the removal drops the item");
        assertEquals(1, capture.removalPoll().pickupDrops());
    }

    @Test
    void aTimePacketIsCounted() {
        EntityPacketCapture capture = capture();
        spawn(capture, 7, 2);

        capture.accept(take(7, DOWNLOADER, 1), IntSets.EMPTY_SET);
        routeThroughTheTee(capture, time(1000L));
        routeThroughTheTee(capture, time(1020L));
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(7), HEALTH);
        capture.removalPoll().run();

        assertTrue(capture.tracks(7), "two counted time packets after the take end its mark");
        assertEquals(0, capture.removalPoll().latePickupDrops());
        assertEquals(0, capture.removalPoll().pickupDrops());
    }

    @Test
    void aPlayerFromItsOwnSpawnPacketCollects() {
        EntityPacketCapture capture = capture();
        capture.accept(addPlayer(OTHER_PLAYER), IntSets.EMPTY_SET);
        spawn(capture, 7, 2);

        capture.accept(take(7, OTHER_PLAYER, 1), IntSets.EMPTY_SET);
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(7), HEALTH);
        capture.removalPoll().run();

        assertEquals(1, capture.removalPoll().pickupDrops(), "a player shown by its spawn packet is a collector");
        assertFalse(capture.tracks(7));
        assertFalse(capture.tracks(OTHER_PLAYER), "the player itself is not held");
    }

    @Test
    void aLoginPacketMakesItsPlayerTheDownloader() {
        EntityPacketCapture capture = capture();
        capture.accept(login(OTHER_PLAYER), IntSets.EMPTY_SET);
        spawn(capture, 7, 2);
        spawn(capture, 8, 2);

        capture.accept(take(7, OTHER_PLAYER, 1), IntSets.EMPTY_SET);
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(7), HEALTH);
        capture.accept(take(8, DOWNLOADER, 1), IntSets.EMPTY_SET);
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(8), HEALTH);
        capture.removalPoll().run();

        assertFalse(capture.tracks(7), "the login packet's player collects");
        assertTrue(capture.tracks(8), "the login forgets the downloader's id from before it");
        assertEquals(1, capture.removalPoll().pickupDrops());
    }

    @Test
    void aTakeByTheDownloaderAfterRespawnPacketIsPlayersTake() {
        EntityPacketCapture capture = capture();
        capture.accept(login(OTHER_PLAYER), IntSets.EMPTY_SET);
        capture.accept(respawn(), IntSets.EMPTY_SET);
        spawn(capture, 7, 2);

        capture.accept(take(7, OTHER_PLAYER, 1), IntSets.EMPTY_SET);
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(7), HEALTH);
        capture.removalPoll().run();

        assertFalse(capture.tracks(7), "a respawn keeps the downloader's own id");
        assertEquals(1, capture.removalPoll().pickupDrops());
    }

    @Test
    void aPlayerSeenBeforeRespawnNoLongerCollects() {
        EntityPacketCapture capture = capture();
        capture.accept(addPlayer(OTHER_PLAYER), IntSets.EMPTY_SET);
        capture.accept(respawn(), IntSets.EMPTY_SET);
        spawn(capture, 7, 2);

        capture.accept(take(7, OTHER_PLAYER, 1), IntSets.EMPTY_SET);
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(7), HEALTH);
        capture.removalPoll().run();

        assertTrue(capture.tracks(7), "a player seen before the respawn collects only once shown again");
        assertEquals(0, capture.removalPoll().pickupDrops());
    }

    @Test
    void anItemsCountComesFromItsDataPacket() {
        EntityPacketCapture capture = capture();
        spawn(capture, 7, 2);
        spawn(capture, 8, 2);
        capture.onServerCount(itemData(7, ITEM_DATA, 10), ITEM_DATA);
        capture.onServerCount(itemData(8, ITEM_DATA, 10), ITEM_DATA);

        capture.accept(take(7, DOWNLOADER, 7), IntSets.EMPTY_SET);
        capture.noteOtherPacket();
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(7), HEALTH);
        capture.accept(take(8, DOWNLOADER, 10), IntSets.EMPTY_SET);
        capture.noteOtherPacket();
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(8), HEALTH);
        capture.removalPoll().run();

        assertTrue(capture.tracks(7), "a take of 7 from a stack of 10 is a partial pickup and sets no mark");
        assertFalse(capture.tracks(8), "a take of the whole stack sets the mark");
        assertEquals(1, capture.removalPoll().latePickupDrops());
    }

    @Test
    void aStackUnderAnotherIdIsNoCount() {
        EntityPacketCapture capture = capture();
        spawn(capture, 7, 2);
        capture.onServerCount(itemData(7, ITEM_DATA + 1, 10), ITEM_DATA);

        capture.accept(take(7, DOWNLOADER, 7), IntSets.EMPTY_SET);
        capture.noteOtherPacket();
        capture.onRemoval(new ClientboundRemoveEntitiesPacket(7), HEALTH);
        capture.removalPoll().run();

        assertFalse(capture.tracks(7), "with no count stored the take's amount is not tested");
        assertEquals(1, capture.removalPoll().latePickupDrops());
    }

    private static void assertOnlyTheKilledMobIsDropped(int killed, int leftView, int hurt,
            ClientboundRemoveEntitiesPacket removal) {
        EntityPacketCapture capture = capture();
        spawnZombie(capture, killed);
        syncValue(capture, killed, EntityDataSerializers.FLOAT, 0.0f);
        capture.onEntityEvent(killed, (byte) 3);
        spawnZombie(capture, leftView);
        syncValue(capture, leftView, EntityDataSerializers.FLOAT, 0.0f);
        spawnZombie(capture, hurt);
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

    private static void spawn(EntityPacketCapture capture, int id, int objectType) {
        UUID uuid = new UUID(1, id);
        capture.spawn(id, uuid, ChunkPos.asLong(0, 0), entityPos(0.0, 64.0, 0.0), addEntity(id, uuid, objectType));
    }

    private static void spawnZombie(EntityPacketCapture capture, int id) {
        UUID uuid = new UUID(1, id);
        capture.spawn(id, uuid, ChunkPos.asLong(0, 0), entityPos(0.0, 64.0, 0.0),
                zombieSpawn(id, uuid, ImmutableList.of()));
    }

    private static ClientboundAddMobPacket zombieSpawn(int id, UUID uuid,
            List<SynchedEntityData.DataItem<?>> spawnData) {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        buffer.writeVarInt(id);
        buffer.writeUUID(uuid);
        buffer.writeVarInt(Registry.ENTITY_TYPE.getId(EntityType.ZOMBIE));
        buffer.writeDouble(0.0);
        buffer.writeDouble(64.0);
        buffer.writeDouble(0.0);
        buffer.writeByte(0);
        buffer.writeByte(0);
        buffer.writeByte(0);
        buffer.writeShort(0);
        buffer.writeShort(0);
        buffer.writeShort(0);
        try {
            SynchedEntityData.pack(spawnData, buffer);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return decoded(new ClientboundAddMobPacket(), buffer);
    }

    private static <T> void syncValue(EntityPacketCapture capture, int id, EntityDataSerializer<T> serializer,
            T value) {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        buffer.writeVarInt(id);
        try {
            SynchedEntityData.pack(ImmutableList.of(
                    new SynchedEntityData.DataItem<>(new EntityDataAccessor<>(HEALTH, serializer), value)), buffer);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        capture.accept(decoded(new ClientboundSetEntityDataPacket(), buffer), IntSets.EMPTY_SET);
    }

    private static <T extends Packet<?>> T decoded(T packet, FriendlyByteBuf buffer) {
        try {
            packet.read(buffer);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return packet;
    }

    private static void routeThroughTheTee(EntityPacketCapture capture, Packet<?> packet) {
        capture.noteAdjacency(packet);
        capture.accept(packet, IntSets.EMPTY_SET);
    }

    private static ClientboundSetEntityDataPacket itemData(int id, int key, int count) {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        buffer.writeVarInt(id);
        ItemStack stack = new ItemStack(Items.DIAMOND, count);
        try {
            SynchedEntityData.pack(ImmutableList.of(new SynchedEntityData.DataItem<>(
                    new EntityDataAccessor<>(key, EntityDataSerializers.ITEM_STACK), stack)), buffer);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return decoded(new ClientboundSetEntityDataPacket(), buffer);
    }

    private static ClientboundTakeItemEntityPacket take(int item, int collector, int amount) {
        return new ClientboundTakeItemEntityPacket(item, collector, amount);
    }

    private static ClientboundSetTimePacket time(long gameTime) {
        return new ClientboundSetTimePacket(gameTime, 0L, true);
    }

    private static ClientboundLoginPacket login(int playerId) {
        return new ClientboundLoginPacket(playerId, GameType.SURVIVAL, false, DimensionType.field_18954,
                Difficulty.NORMAL, 20, LevelType.NORMAL, false);
    }

    private static ClientboundRespawnPacket respawn() {
        return new ClientboundRespawnPacket(DimensionType.field_18954, Difficulty.NORMAL, LevelType.NORMAL,
                GameType.SURVIVAL);
    }

    private static ClientboundAddPlayerPacket addPlayer(int id) {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        buffer.writeVarInt(id);
        buffer.writeUUID(new UUID(2, id));
        buffer.writeDouble(0.0);
        buffer.writeDouble(64.0);
        buffer.writeDouble(0.0);
        buffer.writeByte(0);
        buffer.writeByte(0);
        buffer.writeByte(255);
        return decoded(new ClientboundAddPlayerPacket(), buffer);
    }

    private static EntityPacketCapture capture() {
        PlayerEntityIds players = new PlayerEntityIds();
        players.login(DOWNLOADER);
        return new EntityPacketCapture(false, new SendRangeEstimator(),
                new SendRangeSampler(System::nanoTime, false), OVERWORLD,
                EntityBudget.ofBytes(Long.MAX_VALUE), players, true);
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
        return addEntity(id, uuid, 10);
    }

    private static ClientboundAddEntityPacket addEntity(int id, UUID uuid, int objectType) {
        // This band's spawn packet is built from the spawned entity and an object-type id, not from an EntityType, so a
        // bare entity stands in for the object the id names.
        Entity source = new PlaceholderEntity();
        source.setId(id);
        source.setUUID(uuid);
        return new ClientboundAddEntityPacket(source, objectType);
    }

    private static final class PlaceholderEntity extends Entity {
        private PlaceholderEntity() {
            super(EntityType.PIG, null);
        }

        @Override
        protected void defineSynchedData() {}

        @Override
        protected void readAdditionalSaveData(CompoundTag tag) {}

        @Override
        protected void addAdditionalSaveData(CompoundTag tag) {}
    }
}
