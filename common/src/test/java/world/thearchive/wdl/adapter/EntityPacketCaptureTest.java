// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.base.Optional;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.ints.IntSets;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItemFrame;
import net.minecraft.entity.item.EntityMinecartHopper;
import net.minecraft.entity.monster.EntityGuardian;
import net.minecraft.entity.monster.EntityZombie;
import net.minecraft.init.Items;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.Packet;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.datasync.DataParameter;
import net.minecraft.network.datasync.DataSerializer;
import net.minecraft.network.datasync.DataSerializers;
import net.minecraft.network.datasync.EntityDataManager;
import net.minecraft.network.play.server.SPacketChangeGameState;
import net.minecraft.network.play.server.SPacketCollectItem;
import net.minecraft.network.play.server.SPacketDestroyEntities;
import net.minecraft.network.play.server.SPacketEntity;
import net.minecraft.network.play.server.SPacketEntityAttach;
import net.minecraft.network.play.server.SPacketEntityEquipment;
import net.minecraft.network.play.server.SPacketEntityMetadata;
import net.minecraft.network.play.server.SPacketEntityTeleport;
import net.minecraft.network.play.server.SPacketJoinGame;
import net.minecraft.network.play.server.SPacketRespawn;
import net.minecraft.network.play.server.SPacketSetPassengers;
import net.minecraft.network.play.server.SPacketSpawnMob;
import net.minecraft.network.play.server.SPacketSpawnObject;
import net.minecraft.network.play.server.SPacketSpawnPlayer;
import net.minecraft.network.play.server.SPacketTimeUpdate;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.DimensionType;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldType;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.impl.HopperLookupImpl;
import world.thearchive.wdl.adapter.impl.MobDataIds;
import world.thearchive.wdl.compat.bobby.BobbyChunkFilter;
import world.thearchive.wdl.core.EntityBudget;
import world.thearchive.wdl.core.EntityStreamEvent;
import world.thearchive.wdl.core.ItemFacts;
import world.thearchive.wdl.core.PlayerEntityIds;
import world.thearchive.wdl.core.RemovalPoll;
import world.thearchive.wdl.core.SendRangeEstimator;
import world.thearchive.wdl.core.SendRangeSampler;
import world.thearchive.wdl.testsupport.HeadlessLevel;
import world.thearchive.wdl.testsupport.LogCapture;
import world.thearchive.wdl.testsupport.TestRegistries;

class EntityPacketCaptureTest {
    private static final UUID VEHICLE_UUID = new UUID(0, 1);
    private static final UUID RIDER_UUID = new UUID(0, 2);
    private static final String OVERWORLD = "minecraft:overworld";

    // Not the game's own health and item data ids, so production code that hard-coded either would find no value here.
    private static final int HEALTH = 40;
    private static final int ITEM_DATA = 41;
    private static final int CUSTOM_NAME = 50;
    private static final MobDataIds MOB_DATA_IDS = new MobDataIds(CUSTOM_NAME, 51, 52, 53);
    private static final int SETTLE_RUNS = 20;

    private static final int DOWNLOADER = 100;
    private static final int OTHER_PLAYER = 101;

    @BeforeAll
    static void bootstrapVanillaStatics() {
        TestRegistries.bootstrap();
    }

    @Test
    void aRotationOnlyMoveLeavesTheRiderHomedOnItsVehiclesChunk() {
        // The re-home gives a rider its vehicle's chunk and coordinates; a rotation-only packet carries no position, so
        // it changes neither.
        long boardingChunk = ChunkPos.asLong(0, 0);
        long farChunk = ChunkPos.asLong(4, 0);
        EntityPacketCapture capture = capture();
        capture.spawn(1, VEHICLE_UUID, boardingChunk, entityPos(8.0, 64.0, 8.0), addEntity(1, VEHICLE_UUID));
        capture.spawn(2, RIDER_UUID, boardingChunk, entityPos(8.0, 65.0, 9.0), addEntity(2, RIDER_UUID));
        capture.recordPassengers(1, new int[] { 2 });
        capture.reposition(1, farChunk, entityPos(72.0, 64.0, 8.0));

        capture.onMove(2, (short) 0, (short) 0, (short) 0,
                new SPacketEntity.S16PacketEntityLook(2, (byte) 64, (byte) 0, true));

        assertEquals(ImmutableSet.of(farChunk), capture.chunks(OVERWORLD),
                "a head turn must not move the rider back to the chunk it boarded in");
        assertEquals(90f, position(capture, 2).yRot(),
                "the new rotation still has to be recorded, unpacked from the packet's byte turn");
        assertEquals(72.0, position(capture, 2).x(), "a rotation-only packet carries no position to apply");
    }

    @Test
    void aPositionCarryingMoveRehomesTheEntityToTheChunkItEndsIn() {
        EntityPacketCapture capture = capture();
        capture.spawn(1, VEHICLE_UUID, ChunkPos.asLong(0, 0), entityPos(12.0, 64.0, 8.0), addEntity(1, VEHICLE_UUID));

        // A relative move is a delta in 1/4096 of a block off the held position.
        capture.onMove(1, (short) (7 * 4096), (short) 0, (short) 0,
                new SPacketEntity.S17PacketEntityLookMove(1, 7 * 4096, 0, 0,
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
                new SPacketEntity.S17PacketEntityLookMove(1, 1, 0, 0,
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
                new SPacketEntity.S17PacketEntityLookMove(1, 1, 0, 0,
                        (byte) 0, (byte) 0, true));

        assertEquals(upperHalf, position(capture, 1).y(), "an axis the move leaves alone keeps the value it holds");
    }

    @Test
    void aKilledMobIsDroppedOnThePoll() {
        EntityPacketCapture capture = capture();
        spawnZombie(capture, 1);
        syncValue(capture, 1, DataSerializers.FLOAT, 0.0f);
        capture.onEntityEvent(1, (byte) 3);
        remove(capture, new SPacketDestroyEntities(1));

        capture.removalPoll().run();

        assertFalse(capture.tracks(1), "a mob announced dead with no health left leaves the download");
        assertEquals(1, capture.removalPoll().deathDrops(), "the drop is counted as a death");
    }

    @Test
    void aMobKilledWithItsHealthFromTheSpawnIsDropped() {
        EntityPacketCapture capture = capture();
        capture.accept(zombieSpawn(1, new UUID(1, 1), ImmutableList.of(new EntityDataManager.DataEntry<>(
                new DataParameter<>(HEALTH, DataSerializers.FLOAT), 0.0f))), IntSets.EMPTY_SET);
        capture.onEntityEvent(1, (byte) 3);
        remove(capture, new SPacketDestroyEntities(1));

        capture.removalPoll().run();

        assertFalse(capture.tracks(1), "the health the spawn packet carried is the held record's health");
        assertEquals(1, capture.removalPoll().deathDrops(), "the drop is counted as a death");
    }

    @Test
    void aMobWithHealthLeftIsKept() {
        EntityPacketCapture capture = capture();
        spawnZombie(capture, 1);
        syncValue(capture, 1, DataSerializers.FLOAT, 4.0f);
        capture.onEntityEvent(1, (byte) 3);
        remove(capture, new SPacketDestroyEntities(1));

        assertKeptOnThePoll(capture, 1, "a mob with health left did not die, whatever event came with it");
    }

    @Test
    void aMobWhoseHealthNeverCameIsKept() {
        EntityPacketCapture capture = capture();
        spawnZombie(capture, 1);
        capture.onEntityEvent(1, (byte) 3);
        remove(capture, new SPacketDestroyEntities(1));

        assertKeptOnThePoll(capture, 1, "a health value never synced counts as alive");
    }

    @Test
    void aValueOfAnotherTypeUnderTheHealthIdIsNotHealth() {
        EntityPacketCapture capture = capture();
        spawnZombie(capture, 1);
        syncValue(capture, 1, DataSerializers.VARINT, 0);
        capture.onEntityEvent(1, (byte) 3);
        remove(capture, new SPacketDestroyEntities(1));

        assertKeptOnThePoll(capture, 1, "only a float under the health id is read as health");
    }

    @Test
    void aMobThatOnlyLeftViewIsKept() {
        EntityPacketCapture capture = capture();
        spawnZombie(capture, 1);
        syncValue(capture, 1, DataSerializers.FLOAT, 0.0f);
        remove(capture, new SPacketDestroyEntities(1));

        assertKeptOnThePoll(capture, 1, "a removal with no end event is a mob leaving view, not a death");
    }

    @Test
    void aSnowballAndAnEggEndWithTheEndEvent() {
        EntityPacketCapture capture = capture();
        spawn(capture, 2, 61);
        spawn(capture, 3, 62);
        capture.onEntityEvent(2, (byte) 3);
        capture.onEntityEvent(3, (byte) 3);
        remove(capture, new SPacketDestroyEntities(2));
        remove(capture, new SPacketDestroyEntities(3));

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
        remove(capture, new SPacketDestroyEntities(4));
        remove(capture, new SPacketDestroyEntities(5));

        capture.removalPoll().run();

        assertFalse(capture.tracks(4), "a rocket that burst leaves the download");
        assertTrue(capture.tracks(5), "a rocket ends by its burst, not by the end event");
        assertEquals(1, capture.removalPoll().projectileDrops(), "only the burst rocket is counted");
    }

    @Test
    void anotherKindIsKeptEvenWithTheEndEventAndZeroFloat() {
        EntityPacketCapture capture = capture();
        spawn(capture, 6, 1);
        syncValue(capture, 6, DataSerializers.FLOAT, 0.0f);
        capture.onEntityEvent(6, (byte) 3);
        remove(capture, new SPacketDestroyEntities(6));

        assertKeptOnThePoll(capture, 6, "an entity neither living nor thrown is never dropped by these rules");
    }

    @Test
    void otherEventNumbersMarkNothing() {
        EntityPacketCapture capture = capture();
        spawnZombie(capture, 1);
        syncValue(capture, 1, DataSerializers.FLOAT, 0.0f);
        capture.onEntityEvent(1, (byte) 2);
        remove(capture, new SPacketDestroyEntities(1));

        assertKeptOnThePoll(capture, 1, "an event number other than the end is no announcement of death");

        EntityPacketCapture rocketCapture = capture();
        spawn(rocketCapture, 4, 76);
        rocketCapture.onEntityEvent(4, (byte) 2);
        remove(rocketCapture, new SPacketDestroyEntities(4));

        assertKeptOnThePoll(rocketCapture, 4,
                "an event number other than the burst is no announcement that a rocket ended");
    }

    @Test
    void aRemovalNamingSeveralIdsJudgesEachOnItsOwn() {
        assertOnlyTheKilledMobIsDropped(1, 7, 8, new SPacketDestroyEntities(7, 1, 8));
        assertOnlyTheKilledMobIsDropped(11, 17, 18, new SPacketDestroyEntities(11, 18, 17));
    }

    @Test
    void aTakePacketReachesTheAccumulator() {
        EntityPacketCapture capture = capture();
        spawn(capture, 7, 2);

        capture.accept(take(7, DOWNLOADER), IntSets.EMPTY_SET);
        remove(capture, new SPacketDestroyEntities(7));
        capture.removalPoll().run();

        assertFalse(capture.tracks(7), "the downloader's take right before the removal drops the item");
        assertEquals(1, capture.removalPoll().pickupDrops());
    }

    @Test
    void aTimePacketIsCounted() {
        EntityPacketCapture capture = capture();
        spawn(capture, 7, 2);

        capture.accept(take(7, DOWNLOADER), IntSets.EMPTY_SET);
        routeThroughTheTee(capture, time(1000L));
        routeThroughTheTee(capture, time(1020L));
        remove(capture, new SPacketDestroyEntities(7));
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

        capture.accept(take(7, OTHER_PLAYER), IntSets.EMPTY_SET);
        remove(capture, new SPacketDestroyEntities(7));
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

        capture.accept(take(7, OTHER_PLAYER), IntSets.EMPTY_SET);
        remove(capture, new SPacketDestroyEntities(7));
        capture.accept(take(8, DOWNLOADER), IntSets.EMPTY_SET);
        remove(capture, new SPacketDestroyEntities(8));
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

        capture.accept(take(7, OTHER_PLAYER), IntSets.EMPTY_SET);
        remove(capture, new SPacketDestroyEntities(7));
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

        capture.accept(take(7, OTHER_PLAYER), IntSets.EMPTY_SET);
        remove(capture, new SPacketDestroyEntities(7));
        capture.removalPoll().run();

        assertTrue(capture.tracks(7), "a player seen before the respawn collects only once shown again");
        assertEquals(0, capture.removalPoll().pickupDrops());
    }

    @Test
    void aTakeMarksAnItemWhateverItsCount() {
        EntityPacketCapture capture = capture();
        spawn(capture, 7, 2);
        spawn(capture, 8, 2);
        capture.onServerCount(itemData(7, ITEM_DATA, 10), ITEM_DATA, ItemStack::getItemDamage);

        capture.accept(take(7, DOWNLOADER), IntSets.EMPTY_SET);
        capture.noteOtherPacket();
        remove(capture, new SPacketDestroyEntities(7));
        capture.accept(take(8, DOWNLOADER), IntSets.EMPTY_SET);
        capture.noteOtherPacket();
        remove(capture, new SPacketDestroyEntities(8));
        capture.removalPoll().run();

        assertFalse(capture.tracks(7), "a take carries no amount, so a stored count of 10 does not stop the mark");
        assertFalse(capture.tracks(8), "a take of an item with no stored count sets the mark");
        assertEquals(2, capture.removalPoll().latePickupDrops());
    }

    @Test
    void anItemsDataPacketGivesItsCountAndKey() {
        EntityPacketCapture capture = capture();
        spawn(capture, 7, 2);
        spawn(capture, 8, 2);
        routeThroughTheTee(capture, itemData(7, ITEM_DATA, 10));
        routeThroughTheTee(capture, itemData(8, ITEM_DATA, 4));
        remove(capture, new SPacketDestroyEntities(8));
        routeThroughTheTee(capture, itemData(7, ITEM_DATA, 14));

        capture.removalPoll().run();

        assertEquals(1, capture.removalPoll().mergeDrops(),
                "the rise of 4 matches the removed stack of 4 only when a fresh stack's key equals the stored one");
        assertFalse(capture.tracks(8), "the item merged into the other stack leaves the download");
        assertTrue(capture.tracks(7), "the stack it merged into stays");
    }

    @Test
    void aStackUnderAnotherIdIsNoCount() {
        EntityPacketCapture capture = capture();
        spawn(capture, 7, 2);
        spawn(capture, 8, 2);
        routeThroughTheTee(capture, itemData(7, ITEM_DATA, 10));
        routeThroughTheTee(capture, itemData(8, ITEM_DATA, 4));
        remove(capture, new SPacketDestroyEntities(8));
        capture.onServerCount(itemData(7, ITEM_DATA + 1, 14), ITEM_DATA, ItemStack::getItemDamage);

        capture.removalPoll().run();

        assertEquals(0, capture.removalPoll().mergeDrops(), "a stack under another data id is not the item's count");
    }

    @Test
    void anAbsentStackClearsTheStoredCount() {
        EntityPacketCapture capture = capture();
        spawn(capture, 7, 2);
        spawn(capture, 8, 2);
        routeThroughTheTee(capture, itemData(7, ITEM_DATA, 10));
        routeThroughTheTee(capture, itemData(8, ITEM_DATA, 4));
        remove(capture, new SPacketDestroyEntities(8));
        routeThroughTheTee(capture, itemData(7, ITEM_DATA, Optional.absent()));
        routeThroughTheTee(capture, itemData(7, ITEM_DATA, 14));

        capture.removalPoll().run();

        assertEquals(0, capture.removalPoll().mergeDrops(),
                "after the absent stack the count of 14 is the first one known, so it is no rise of 4");
    }

    @Test
    void aStackOfAnUnknownItemMatchesNoRemovedStack() {
        EntityPacketCapture capture = capture();
        spawn(capture, 7, 2);
        spawn(capture, 8, 2);
        // The Forge tee reads the damage field and never the item, which getItemDamage needs; each stack here is
        // sent at damage 0.
        ToIntFunction<ItemStack> fieldRead = stack -> 0;
        routeThroughTheTee(capture, unknownItemData(7, 10), fieldRead);
        routeThroughTheTee(capture, unknownItemData(8, 4), fieldRead);
        remove(capture, new SPacketDestroyEntities(8));
        routeThroughTheTee(capture, unknownItemData(7, 14), fieldRead);

        capture.removalPoll().run();

        assertEquals(0, capture.removalPoll().mergeDrops(),
                "the game merges no stack whose item the client does not know, so a rise of one matches nothing");
    }

    @Test
    void aFrameWithStackIsNoItem() {
        EntityPacketCapture capture = capture();
        spawn(capture, 9, 71);
        spawn(capture, 7, 2);
        routeThroughTheTee(capture, itemData(9, ITEM_DATA, 1));
        routeThroughTheTee(capture, itemData(7, ITEM_DATA, 1));

        EntityStreamEvent frame = Objects.requireNonNull(
                capture.noteRemoved(9, EntityStreamEvent.HEALTH_UNKNOWN, () -> true, 0.0, 0.0, 0, MOB_DATA_IDS));
        EntityStreamEvent item = Objects.requireNonNull(
                capture.noteRemoved(7, EntityStreamEvent.HEALTH_UNKNOWN, () -> true, 0.0, 0.0, 0, MOB_DATA_IDS));

        assertNull(frame.facts(), "a frame's stack at the same data id makes it no item");
        ItemFacts facts = item.facts();
        assertNotNull(facts, "an item with the same stack has item facts");
        assertNotNull(facts.key());
        assertEquals(1, facts.count());
    }

    @Test
    void theDimensionIsSpelledAsTheStreams() {
        EntityPacketCapture capture = capture();
        capture.accept(respawn(DimensionType.NETHER), IntSets.EMPTY_SET);
        spawn(capture, 7, 2);

        EntityStreamEvent removal = Objects.requireNonNull(
                capture.noteRemoved(7, EntityStreamEvent.HEALTH_UNKNOWN, () -> true, 0.0, 0.0, 0, MOB_DATA_IDS));

        assertEquals(HopperLookupImpl.dimensionId(DimensionType.NETHER),
                Objects.requireNonNull(removal.facts()).dimension(),
                "the lookup's dimension and the stream's are one spelling, or no marker would ever find a hopper");
    }

    @Test
    void aRemovalPacketDropsItsHeldCarts() {
        EntityPacketCapture capture = capture();
        UUID cartUuid = new UUID(1, 5);
        UUID itemUuid = new UUID(1, 7);
        capture.accept(addEntity(5, cartUuid, 10, 5, 0.5, 64.0, 0.5, Vec3d.ZERO), IntSets.EMPTY_SET);
        capture.accept(addEntity(7, itemUuid, 2, 0, 0.5, 64.2, 0.5, Vec3d.ZERO), IntSets.EMPTY_SET);
        EntityStreamEvent whileHeld = Objects.requireNonNull(
                capture.noteRemoved(7, EntityStreamEvent.HEALTH_UNKNOWN, () -> true, 0.0, 0.0, 0, MOB_DATA_IDS));

        capture.onRemoval(new SPacketDestroyEntities(5), HEALTH, MOB_DATA_IDS, () -> true);
        EntityStreamEvent afterward = Objects.requireNonNull(
                capture.noteRemoved(7, EntityStreamEvent.HEALTH_UNKNOWN, () -> true, 0.0, 0.0, 0, MOB_DATA_IDS));

        assertEquals(EntityStreamEvent.HOPPER_AT, whileHeld.hopper(), "the held cart reaches the item at its place");
        assertEquals(EntityStreamEvent.HOPPER_PENDING, afterward.hopper(),
                "the cart's removal packet took it out of the index, so the item waits for its marker");
    }

    @Test
    void aSeededCartAnswersAnItem() {
        Map<String, Consumer<EntityPacketCapture>> arms = ImmutableMap.of(
                "a relative move", capture -> capture.onMove(5, (short) (7 * 4096), (short) 0, (short) 0,
                        new SPacketEntity.S17PacketEntityLookMove(5, 7 * 4096, 0, 0, (byte) 0, (byte) 0,
                                true)),
                "a teleport", capture -> capture.accept(teleport(5, 7.5, 64.0, 0.5), IntSets.EMPTY_SET));
        arms.forEach((arm, move) -> {
            EntityPacketCapture capture = capture();
            seed(capture, 5, 0.5, 64.0, 0.5);
            spawnAt(capture, 7, 2, 7.5, 64.0, 0.5);
            spawnAt(capture, 8, 2, 0.5, 64.0, 0.5);

            move.accept(capture);

            assertEquals(EntityStreamEvent.HOPPER_AT, removal(capture, 7).hopper(), arm + " moved the seed");
            assertEquals(EntityStreamEvent.HOPPER_PENDING, removal(capture, 8).hopper(),
                    arm + " moved the seed away from where it was seeded");
        });
    }

    @Test
    void aSeedIsDroppedAtItsRemovalPacketAfterTheItemsOfThePacket() {
        for (int[] packet : new int[][] { { 7, 5 }, { 5, 7 } }) {
            EntityPacketCapture capture = capture();
            seed(capture, 5, 0.5, 64.0, 0.5);
            spawnAt(capture, 7, 2, 0.5, 64.2, 0.5);
            spawnAt(capture, 8, 2, 0.5, 64.2, 0.5);

            List<EntityStreamEvent> events = capture.onRemoval(new SPacketDestroyEntities(packet), HEALTH,
                    MOB_DATA_IDS,
                    () -> true);
            EntityStreamEvent later = removal(capture, 8);

            String order = packet[0] + " then " + packet[1];
            assertEquals(1, events.size(), "the seed is no record of its own: " + order);
            assertEquals(EntityStreamEvent.HOPPER_AT, events.get(0).hopper(), order);
            assertEquals(EntityStreamEvent.HOPPER_PENDING, later.hopper(), "a later packet: " + order);
        }
    }

    @Test
    void aRelativeMoveInTheSeedWindowIsReplayedOntoTheSeed() {
        EntityPacketCapture capture = capture();
        spawnAt(capture, 7, 2, 7.5, 64.0, 0.5);
        spawnAt(capture, 8, 2, 0.5, 64.0, 0.5);
        capture.requestSeeds();
        capture.openSeedWindow();

        capture.onMove(5, (short) (7 * 4096), (short) 0, (short) 0,
                new SPacketEntity.S15PacketEntityRelMove(5, 7 * 4096, 0, 0, true));
        capture.publishSeeds(ImmutableList.of(new EntityPacketAccumulator.Seed(5, OVERWORLD, 0.5, 64.0, 0.5, false)),
                null);
        capture.adoptSeeds();

        assertEquals(EntityStreamEvent.HOPPER_AT, removal(capture, 7).hopper(),
                "the move was resolved against the seed once the seed was put in");
        assertEquals(EntityStreamEvent.HOPPER_PENDING, removal(capture, 8).hopper());
    }

    @Test
    void aTeleportEntersWaitingCartAtItsPosition() {
        EntityPacketCapture capture = capture();
        spawnMoving(capture, 10, 10, 5, new Vec3d(0.4, 0.0, 0.0));
        spawnAt(capture, 7, 2, 40.0, 64.0, 0.0);

        capture.accept(teleport(10, 40.0, 64.0, 0.0), IntSets.EMPTY_SET);

        assertEquals(EntityStreamEvent.HOPPER_AT, removal(capture, 7).hopper(),
                "the cart that spawned rolling is entered at its full position");
    }

    @Test
    void aRelativeMoveLeavesWaitingCartWaiting() {
        EntityPacketCapture capture = capture();
        spawnMoving(capture, 10, 10, 5, new Vec3d(0.4, 0.0, 0.0));
        spawnAt(capture, 7, 2, 0.0, 64.0, 0.0);

        capture.onMove(10, (short) 1638, (short) 0, (short) 0,
                new SPacketEntity.S15PacketEntityRelMove(10, 1638, 0, 0, true));

        assertEquals(EntityStreamEvent.HOPPER_PENDING, removal(capture, 7).hopper(),
                "a relative move counts from the spawn's place, so it does not end the waiting");
    }

    @Test
    void aStillCartFromItsSpawnPacketAnswersAtOnce() {
        EntityPacketCapture capture = capture();
        spawnMoving(capture, 10, 10, 5, Vec3d.ZERO);
        spawnAt(capture, 7, 2, 0.0, 64.0, 0.0);

        assertEquals(EntityStreamEvent.HOPPER_AT, removal(capture, 7).hopper(),
                "a cart that spawned still is entered at its spawn place");
    }

    @Test
    void aRollingItemIsNoCart() {
        EntityPacketCapture capture = capture();
        spawnMoving(capture, 7, 2, 0, new Vec3d(0.4, 0.0, 0.0));
        spawnAt(capture, 8, 2, 40.0, 64.0, 0.0);

        capture.accept(teleport(7, 40.0, 64.0, 0.0), IntSets.EMPTY_SET);

        assertEquals(EntityStreamEvent.HOPPER_PENDING, removal(capture, 8).hopper(),
                "an item is never a hopper cart, however fast it spawned");
    }

    @Test
    void aTeleportOfAnIdNotHeldSeedsWaitingSeed() {
        EntityPacketCapture capture = capture();
        seed(capture, new EntityPacketAccumulator.Seed(10, OVERWORLD, 0.0, 64.0, 0.0, true));
        spawnAt(capture, 7, 2, 40.0, 64.0, 0.0);

        capture.accept(teleport(10, 40.0, 64.0, 0.0), IntSets.EMPTY_SET);

        assertEquals(EntityStreamEvent.HOPPER_AT, removal(capture, 7).hopper(),
                "the rolling seed is seeded at its full position");
    }

    @Test
    void aSeedCarriesWhetherItsCartIsRolling() {
        EntityMinecartHopper cart = new EntityMinecartHopper(HeadlessLevel.get());
        cart.serverPosX = 3L * 4096;
        cart.serverPosY = 64L * 4096;
        cart.serverPosZ = 5L * 4096;
        cart.setPosition(4.0, 64.0, 5.0);

        cart.motionX = 0.4;
        assertTrue(EntityPacketCapture.seedOf(cart, OVERWORLD).rolling(), "a cart with the server's speed rolls");
        cart.motionX = 0.0;
        EntityPacketAccumulator.Seed still = EntityPacketCapture.seedOf(cart, OVERWORLD);
        assertFalse(still.rolling(), "a cart with no speed does not");
        assertEquals(3.0, still.x(), "the seed is at the position moves count from, not where the cart is drawn");
    }

    @Test
    void aRemovalWellInsideThePublishedViewOpensWait() {
        EntityStreamEvent event = removalNearRunningCart(capture -> capture.publishView(OVERWORLD, 2.6, 0.5, 128));

        assertEquals(EntityStreamEvent.HOPPER_AT, event.hopper(), "the wait the published view let open closed at it");
    }

    @Test
    void aRemovalOutsideThePublishedViewOpensNoWait() {
        EntityStreamEvent event = removalNearRunningCart(capture -> {
            capture.publishView(OVERWORLD, 2.6, 0.5, 128);
            capture.publishView(OVERWORLD, 2.6, 100.5, 128);
        });

        assertEquals(EntityStreamEvent.HOPPER_NONE, event.hopper(),
                "the latest published view lies 100 blocks away along z, past its limit of 32");
    }

    @Test
    void aViewPublishedInTheWorldTheStreamLeftOpensNoWait() {
        EntityStreamEvent event = removalNearRunningCart(capture -> {
            capture.publishView(OVERWORLD, 2.6, 0.5, 128);
            capture.enterDimension(HopperLookupImpl.dimensionId(DimensionType.NETHER));
        });

        assertEquals(EntityStreamEvent.HOPPER_NONE, event.hopper(),
                "the cart and the item are the nether's, measured from no place of the nether");
    }

    @Test
    void aRemovalBeforeAnyViewIsPublishedOpensNoWait() {
        EntityStreamEvent event = removalNearRunningCart(capture -> {});

        assertEquals(EntityStreamEvent.HOPPER_NONE, event.hopper());
    }

    @Test
    void aCaptureWithoutCartWaitsOpensNoWaitInsideThePublishedView() {
        EntityStreamEvent event = removalNearRunningCart(capture(false),
                capture -> capture.publishView(OVERWORLD, 2.6, 0.5, 128));

        assertEquals(EntityStreamEvent.HOPPER_NONE, event.hopper(),
                "no wait opened, so the marker's no hopper answered the removal before the cart swept the item");
    }

    @Test
    void aNamedZombieThatLeavesAfterStayIsKept() {
        for (boolean named : new boolean[] { false, true }) {
            EntityPacketCapture capture = capture();
            spawnMobAt(capture, 7, EntityZombie.class, 0.5, 64.0, 0.5);
            if (named) {
                PacketBuffer data = new PacketBuffer(Unpooled.buffer());
                data.writeVarInt(7);
                try {
                    EntityDataManager.writeEntries(ImmutableList.of(new EntityDataManager.DataEntry<>(
                            new DataParameter<>(CUSTOM_NAME, DataSerializers.STRING), "Steve")), data);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                capture.accept(decoded(new SPacketEntityMetadata(), data), IntSets.EMPTY_SET);
            }
            long last = stay(capture);

            remove(capture, new SPacketDestroyEntities(7));
            times(capture, last);

            assertEquals(named ? 0 : 1, capture.removalPoll().stayPutDrops(), "named " + named);
            assertEquals(named, capture.tracks(7), "named " + named + ": the zombie in the store");
        }
    }

    @Test
    void anUnnamedOneIsDropped() {
        EntityPacketCapture capture = capture();
        spawnMobAt(capture, 7, EntityZombie.class, 0.5, 64.0, 0.5);
        long last = stay(capture);

        remove(capture, new SPacketDestroyEntities(7));
        times(capture, last);

        assertEquals(1, capture.removalPoll().stayPutDrops());
        assertFalse(capture.tracks(7), "the zombie is no longer held");
        assertTrue(capture.dropped().contains(new UUID(1, 7)), "its UUID is remembered as dropped");
    }

    @Test
    void aZombieHandedDiamondThatLeavesAfterStayIsKept() {
        for (boolean handed : new boolean[] { false, true }) {
            EntityPacketCapture capture = capture();
            spawnMobAt(capture, 7, EntityZombie.class, 0.5, 64.0, 0.5);
            if (handed) {
                capture.accept(new SPacketEntityEquipment(7, EntityEquipmentSlot.MAINHAND,
                        new ItemStack(Items.DIAMOND)), IntSets.EMPTY_SET);
            }
            long last = stay(capture);

            remove(capture, new SPacketDestroyEntities(7));
            times(capture, last);

            assertEquals(handed ? 0 : 1, capture.removalPoll().stayPutDrops(), "handed a diamond " + handed);
            assertEquals(handed, capture.tracks(7), "handed a diamond " + handed + ": the zombie in the store");
        }
    }

    @Test
    void aGuardianHiddenBeforeItsStatusArrivedIsKeptWhenShownAgain() {
        for (boolean hiddenFirst : new boolean[] { false, true }) {
            EntityPacketCapture capture = capture();
            long last = stay(capture);
            if (hiddenFirst) {
                spawnMobAt(capture, 7, EntityGuardian.class, 0.5, 64.0, 0.5);
                remove(capture, new SPacketDestroyEntities(7));
                times(capture, last);
                assertTrue(capture.tracks(7), "a guardian without its status is never marked");
                last += 120L;
            }
            spawnMobAt(capture, 7, EntityGuardian.class, 0.5, 64.0, 0.5);
            capture.accept(guardianStatus(7, (byte) 0), IntSets.EMPTY_SET);

            remove(capture, new SPacketDestroyEntities(7));
            times(capture, last);

            assertEquals(hiddenFirst ? 0 : 1, capture.removalPoll().stayPutDrops(), "hidden first " + hiddenFirst);
            assertEquals(hiddenFirst, capture.tracks(7), "hidden first " + hiddenFirst + ": the guardian in the store");
        }
    }

    @Test
    void aStartReadThatThrowsAnErrorPublishesTheCartsAndNoStart() {
        for (boolean throwing : new boolean[] { false, true }) {
            EntityPacketCapture capture = capture();
            spawnAt(capture, 7, 2, 0.5, 64.2, 0.5);
            spawnMobAt(capture, 8, EntityZombie.class, 0.5, 64.0, 0.5);
            Supplier<List<SeededMob>> mobsRead = throwing
                    ? () -> {
                        throw new LinkageError("the mobs in view could not be read");
                    }
                    : ImmutableList::of;

            try (LogCapture log = LogCapture.attach(EntityPacketCapture.class.getName())) {
                capture.readSeeds(
                        seeds -> seeds.add(new EntityPacketAccumulator.Seed(5, OVERWORLD, 0.5, 64.0, 0.5, false)),
                        mobsRead);

                assertEquals(throwing ? 1 : 0, log.count(), "throwing " + throwing + ": the failed read is logged");
            }
            capture.adoptSeeds();
            assertEquals(EntityStreamEvent.HOPPER_AT, removal(capture, 7).hopper(),
                    "throwing " + throwing + ": the cart is seeded");
            long last = waitFrom(capture, 1000L);

            remove(capture, new SPacketDestroyEntities(8));
            times(capture, last);

            assertEquals(throwing ? 0 : 1, capture.removalPoll().stayPutDrops(),
                    "throwing " + throwing + ": no start, so the rule stayed off");
            assertEquals(throwing, capture.tracks(8), "throwing " + throwing + ": the zombie in the store");
        }
    }

    @Test
    void aCartReadThatThrowsStillReadsTheMobs() {
        EntityPacketCapture capture = capture();
        spawnMobAt(capture, 8, EntityZombie.class, 0.5, 64.0, 0.5);

        capture.readSeeds(seeds -> {
            throw new LinkageError("the carts in view could not be read");
        }, ImmutableList::of);
        capture.adoptSeeds();
        long last = waitFrom(capture, 1000L);
        remove(capture, new SPacketDestroyEntities(8));
        times(capture, last);

        assertEquals(1, capture.removalPoll().stayPutDrops(), "the start was told, so the rule ran");
        assertFalse(capture.tracks(8));
    }

    @Test
    void theStartReadIsAdoptedWithTheCarts() {
        UUID seededUuid = new UUID(3, 40);
        for (boolean seeded : new boolean[] { false, true }) {
            EntityPacketCapture capture = capture();
            spawnMobAt(capture, 42, EntityZombie.class, 0.5, 64.0, 0.5);
            capture.readSeeds(seeds -> {},
                    () -> seeded ? ImmutableList.of(new SeededMob(40, seededUuid)) : ImmutableList.of());
            capture.adoptSeeds();
            long last = waitFrom(capture, 1000L);

            remove(capture, new SPacketDestroyEntities(40));
            capture.accept(addMob(41, seededUuid, EntityZombie.class, 0.5, 64.0, 0.5), IntSets.EMPTY_SET);
            for (int i = 0; i < 5; i++) {
                last += 20L;
                capture.accept(time(last), IntSets.EMPTY_SET);
                run(capture);
            }
            remove(capture, new SPacketDestroyEntities(41, 42));
            times(capture, last);

            assertEquals(seeded, capture.tracks(41), "seeded " + seeded + ": the mob shown again in the store");
            assertFalse(capture.tracks(42), "seeded " + seeded + ": a mob never seeded is dropped, so the rule ran");
            assertEquals(seeded ? 1 : 2, capture.removalPoll().stayPutDrops(), "seeded " + seeded);
        }
    }

    @Test
    void aLoginPacketRestarts() {
        assertRestartsAndTheRuleRunsAgainAfterFullWait(login(DOWNLOADER));
    }

    @Test
    void aRespawnPacketRestarts() {
        assertRestartsAndTheRuleRunsAgainAfterFullWait(respawn());
    }

    @Test
    void theEndCreditsEventRestarts() {
        assertTrue(keptAfter(new SPacketChangeGameState(4, 0.0f)),
                "the end credits with 0.0 restart the wait");
        assertTrue(keptAfter(new SPacketChangeGameState(4, 1.0f)),
                "the end credits with 1.0 restart the wait");
        assertFalse(keptAfter(null), "with no packet the same steps drop the zombie");
    }

    @Test
    void aGameModeEventIsNoRestart() {
        assertFalse(keptAfter(new SPacketChangeGameState(3, 3.0f)),
                "the game mode is the read's to tell, so its packet restarts nothing");
    }

    @Test
    void aPassengersPacketForVehicleNoRecordHoldsReachesTheGraph() {
        assertTrue(keptAfter(passengers(60, 7)), "the zombie rides a vehicle no record holds, so it is kept");
        assertFalse(keptAfter(null), "with no packet the same steps drop the zombie");
    }

    @Test
    void aPassengersPacketForHeldVehicleReachesTheGraph() {
        assertTrue(keptAfter(1, passengers(60, 7)), "the zombie rides a boat the capture holds, so it is kept");
        assertFalse(keptAfter(1, null), "with no packet the same steps drop the zombie");
    }

    @Test
    void aLeadPacketWithNoHolderIsNoKeepSign() {
        assertFalse(keptAfterLeads(42, -1), "a lead taken off before the zombie leaves is no sign, so it is dropped");
        assertTrue(keptAfterLeads(42), "the lead packet reaches the record, so a lead still held keeps the zombie");
    }

    private static boolean keptAfter(@Nullable Packet<?> packet) {
        return keptAfter(null, packet);
    }

    private static boolean keptAfter(@Nullable Integer vehicleObjectType, @Nullable Packet<?> packet) {
        EntityPacketCapture capture = capture();
        if (vehicleObjectType != null) {
            spawnAt(capture, 60, vehicleObjectType, 0.5, 64.0, 0.5);
            assertTrue(capture.tracks(60), "precondition: the capture holds the vehicle");
        }
        spawnMobAt(capture, 7, EntityZombie.class, 0.5, 64.0, 0.5);
        long last = stay(capture);
        if (packet != null) {
            capture.accept(packet, IntSets.EMPTY_SET);
        }

        remove(capture, new SPacketDestroyEntities(7));
        times(capture, last);

        boolean kept = capture.tracks(7);
        assertEquals(kept ? 0 : 1, capture.removalPoll().stayPutDrops(), "a zombie no longer held was the rule's");
        return kept;
    }

    private static boolean keptAfterLeads(int... holders) {
        EntityPacketCapture capture = capture();
        spawnMobAt(capture, 7, EntityZombie.class, 0.5, 64.0, 0.5);
        long last = stay(capture);
        for (int holder : holders) {
            capture.accept(lead(7, holder), IntSets.EMPTY_SET);
        }

        remove(capture, new SPacketDestroyEntities(7));
        times(capture, last);

        boolean kept = capture.tracks(7);
        assertEquals(kept ? 0 : 1, capture.removalPoll().stayPutDrops(), "a zombie no longer held was the rule's");
        return kept;
    }

    private static void assertRestartsAndTheRuleRunsAgainAfterFullWait(Packet<?> packet) {
        String name = packet.getClass().getSimpleName();
        for (boolean sent : new boolean[] { false, true }) {
            EntityPacketCapture capture = capture();
            spawnMobAt(capture, 7, EntityZombie.class, 0.5, 64.0, 0.5);
            spawnMobAt(capture, 8, EntityZombie.class, 0.5, 64.0, 0.5);
            long last = stay(capture);
            if (sent) {
                capture.accept(packet, IntSets.EMPTY_SET);
            }

            remove(capture, new SPacketDestroyEntities(7));
            times(capture, last);

            assertEquals(sent, capture.tracks(7),
                    name + " sent " + sent + ": the zombie that left at once in the store");
            if (sent) {
                long later = waitFrom(capture, last + 140L);
                remove(capture, new SPacketDestroyEntities(8));
                times(capture, later);

                assertFalse(capture.tracks(8), name + ": a full wait after it the rule drops again");
                assertEquals(1, capture.removalPoll().stayPutDrops(), name);
            }
        }
    }

    private static SPacketSetPassengers passengers(int vehicle, int... riders) {
        PacketBuffer buffer = new PacketBuffer(Unpooled.buffer());
        buffer.writeVarInt(vehicle);
        buffer.writeVarIntArray(riders);
        return decoded(new SPacketSetPassengers(), buffer);
    }

    private static SPacketEntityAttach lead(int mob, int holder) {
        PacketBuffer buffer = new PacketBuffer(Unpooled.buffer());
        buffer.writeInt(mob);
        buffer.writeInt(holder);
        return decoded(new SPacketEntityAttach(), buffer);
    }

    /** One poll run with a player to follow at the zombies' place and the rule's setting on. */
    private static void run(EntityPacketCapture capture) {
        RemovalPoll poll = capture.removalPoll();
        poll.setting(true);
        poll.player(0.5, 64.0, 0.5);
        poll.run();
    }

    /** Adopts an empty start read and stays past the wait; answers the last game time sent. */
    private static long stay(EntityPacketCapture capture) {
        capture.readSeeds(seeds -> {}, ImmutableList::of);
        capture.adoptSeeds();
        return waitFrom(capture, 1000L);
    }

    /** Stays past the wait from {@code start}; answers the last game time sent. */
    private static long waitFrom(EntityPacketCapture capture, long start) {
        long time = start;
        for (; time <= start + 1820L; time += 20L) {
            capture.accept(time(time), IntSets.EMPTY_SET);
            run(capture);
        }
        return time - 20L;
    }

    /** Lets the hold and settle runs pass for a removal after {@code last}. */
    private static void times(EntityPacketCapture capture, long last) {
        for (long time = last + 20L; time <= last + 120L; time += 20L) {
            capture.accept(time(time), IntSets.EMPTY_SET);
            run(capture);
        }
        for (int i = 0; i < SETTLE_RUNS; i++) {
            run(capture);
        }
    }

    private static EntityStreamEvent removalNearRunningCart(Consumer<EntityPacketCapture> view) {
        return removalNearRunningCart(capture(), view);
    }

    /** An item removal next to a running hopper cart whose next position sweeps the item. */
    private static EntityStreamEvent removalNearRunningCart(EntityPacketCapture capture,
            Consumer<EntityPacketCapture> view) {
        view.accept(capture);
        capture.accept(addEntity(5, new UUID(1, 5), 10, 5, 0.5, 64.0, 0.5, Vec3d.ZERO), IntSets.EMPTY_SET);
        capture.onMove(5, (short) 1536, (short) 0, (short) 0,
                new SPacketEntity.S15PacketEntityRelMove(5, 1536, 0, 0, true));
        spawnAt(capture, 7, 2, 2.6, 64.0, 0.5);
        EntityStreamEvent event = capture
                .onRemoval(new SPacketDestroyEntities(7), HEALTH, MOB_DATA_IDS, () -> true).get(0);
        event.answerHopper(false);
        capture.onMove(5, (short) 4096, (short) 0, (short) 0,
                new SPacketEntity.S15PacketEntityRelMove(5, 4096, 0, 0, true));
        return event;
    }

    private static void seed(EntityPacketCapture capture, int id, double x, double y, double z) {
        seed(capture, new EntityPacketAccumulator.Seed(id, OVERWORLD, x, y, z, false));
    }

    private static void seed(EntityPacketCapture capture, EntityPacketAccumulator.Seed seed) {
        capture.requestSeeds();
        assertTrue(capture.openSeedWindow(), "precondition: a seed window opens");
        capture.publishSeeds(ImmutableList.of(seed), null);
        capture.adoptSeeds();
    }

    private static void spawnAt(EntityPacketCapture capture, int id, int objectType, double x, double y, double z) {
        capture.accept(addEntity(id, new UUID(1, id), objectType, 0, x, y, z, Vec3d.ZERO), IntSets.EMPTY_SET);
    }

    private static void spawnMobAt(EntityPacketCapture capture, int id, Class<? extends Entity> type, double x,
            double y, double z) {
        capture.accept(addMob(id, new UUID(1, id), type, x, y, z), IntSets.EMPTY_SET);
    }

    private static void spawnMoving(EntityPacketCapture capture, int id, int objectType, int data, Vec3d velocity) {
        capture.accept(addEntity(id, new UUID(1, id), objectType, data, 0.0, 64.0, 0.0, velocity), IntSets.EMPTY_SET);
    }

    private static EntityStreamEvent removal(EntityPacketCapture capture, int id) {
        return Objects.requireNonNull(capture.noteRemoved(id, EntityStreamEvent.HEALTH_UNKNOWN, () -> true, 0.0, 0.0,
                0, MOB_DATA_IDS));
    }

    private static SPacketEntityTeleport teleport(int id, double x, double y, double z) {
        PacketBuffer buffer = new PacketBuffer(Unpooled.buffer());
        buffer.writeVarInt(id);
        buffer.writeDouble(x);
        buffer.writeDouble(y);
        buffer.writeDouble(z);
        buffer.writeByte(0);
        buffer.writeByte(0);
        buffer.writeBoolean(true);
        return decoded(new SPacketEntityTeleport(), buffer);
    }

    private static SPacketSpawnMob addMob(int id, UUID uuid, Class<? extends Entity> type, double x, double y,
            double z) {
        PacketBuffer buffer = new PacketBuffer(Unpooled.buffer());
        buffer.writeVarInt(id);
        buffer.writeUniqueId(uuid);
        buffer.writeByte(mobType(type));
        buffer.writeDouble(x);
        buffer.writeDouble(y);
        buffer.writeDouble(z);
        buffer.writeByte(0);
        buffer.writeByte(0);
        buffer.writeByte(0);
        buffer.writeShort(0);
        buffer.writeShort(0);
        buffer.writeShort(0);
        // A decoded spawn without synced values throws when they are read; the game's spawn always carries them.
        try {
            EntityDataManager.writeEntries(ImmutableList.of(new EntityDataManager.DataEntry<>(
                    new DataParameter<>(CUSTOM_NAME, DataSerializers.STRING), "")), buffer);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return decoded(new SPacketSpawnMob(), buffer);
    }

    private static void assertOnlyTheKilledMobIsDropped(int killed, int leftView, int hurt,
            SPacketDestroyEntities removal) {
        EntityPacketCapture capture = capture();
        spawnZombie(capture, killed);
        syncValue(capture, killed, DataSerializers.FLOAT, 0.0f);
        capture.onEntityEvent(killed, (byte) 3);
        spawnZombie(capture, leftView);
        syncValue(capture, leftView, DataSerializers.FLOAT, 0.0f);
        spawnZombie(capture, hurt);
        syncValue(capture, hurt, DataSerializers.FLOAT, 4.0f);
        capture.onEntityEvent(hurt, (byte) 3);
        remove(capture, removal);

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

    private static SPacketSpawnMob zombieSpawn(int id, UUID uuid,
            List<EntityDataManager.DataEntry<?>> spawnData) {
        PacketBuffer buffer = new PacketBuffer(Unpooled.buffer());
        buffer.writeVarInt(id);
        buffer.writeUniqueId(uuid);
        buffer.writeByte(mobType(EntityZombie.class));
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
            EntityDataManager.writeEntries(spawnData, buffer);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return decoded(new SPacketSpawnMob(), buffer);
    }

    private static <T> void syncValue(EntityPacketCapture capture, int id, DataSerializer<T> serializer, T value) {
        PacketBuffer buffer = new PacketBuffer(Unpooled.buffer());
        buffer.writeVarInt(id);
        try {
            EntityDataManager.writeEntries(ImmutableList.of(
                    new EntityDataManager.DataEntry<>(new DataParameter<>(HEALTH, serializer), value)), buffer);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        capture.accept(decoded(new SPacketEntityMetadata(), buffer), IntSets.EMPTY_SET);
    }

    private static int mobType(Class<? extends Entity> type) {
        for (Map.Entry<Integer, Class<? extends Entity>> entry : EntityList.ID_TO_CLASS.entrySet()) {
            if (entry.getValue() == type) {
                return entry.getKey();
            }
        }
        throw new AssertionError(type + " has no entity id");
    }

    private static <T extends Packet<?>> T decoded(T packet, PacketBuffer buffer) {
        try {
            packet.readPacketData(buffer);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return packet;
    }

    private static void routeThroughTheTee(EntityPacketCapture capture, Packet<?> packet) {
        routeThroughTheTee(capture, packet, ItemStack::getItemDamage);
    }

    private static void routeThroughTheTee(EntityPacketCapture capture, Packet<?> packet,
            ToIntFunction<ItemStack> rawDamage) {
        capture.noteAdjacency(packet);
        capture.accept(packet, IntSets.EMPTY_SET);
        if (packet instanceof SPacketEntityMetadata) {
            capture.onServerCount((SPacketEntityMetadata) packet, ITEM_DATA, rawDamage);
        }
    }

    private static void remove(EntityPacketCapture capture, SPacketDestroyEntities packet) {
        capture.append(capture.onRemoval(packet, HEALTH, MOB_DATA_IDS, null));
    }

    private static SPacketEntityMetadata guardianStatus(int id, byte status) {
        PacketBuffer buffer = new PacketBuffer(Unpooled.buffer());
        buffer.writeVarInt(id);
        try {
            EntityDataManager.writeEntries(ImmutableList.of(new EntityDataManager.DataEntry<>(
                    new DataParameter<>(MOB_DATA_IDS.guardianStatus, DataSerializers.BYTE), status)), buffer);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return decoded(new SPacketEntityMetadata(), buffer);
    }

    private static SPacketEntityMetadata itemData(int id, int key, int count) {
        return itemData(id, key, Optional.of(new ItemStack(Items.DIAMOND, count)));
    }

    private static SPacketEntityMetadata itemData(int id, int key, Optional<ItemStack> sent) {
        PacketBuffer buffer = new PacketBuffer(Unpooled.buffer());
        buffer.writeVarInt(id);
        try {
            EntityDataManager.writeEntries(ImmutableList.of(new EntityDataManager.DataEntry<>(
                    new DataParameter<>(key, DataSerializers.OPTIONAL_ITEM_STACK), sent)), buffer);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return decoded(new SPacketEntityMetadata(), buffer);
    }

    /** The item's stack written as the game writes one, at an item id above the highest the item registry gives. */
    private static SPacketEntityMetadata unknownItemData(int id, int count) {
        PacketBuffer buffer = new PacketBuffer(Unpooled.buffer());
        buffer.writeVarInt(id);
        buffer.writeByte(ITEM_DATA);
        buffer.writeVarInt(DataSerializers.getSerializerId(DataSerializers.OPTIONAL_ITEM_STACK));
        buffer.writeShort(Short.MAX_VALUE);
        buffer.writeByte(count);
        buffer.writeShort(0);
        buffer.writeByte(0);
        buffer.writeByte(255);
        return decoded(new SPacketEntityMetadata(), buffer);
    }

    private static SPacketCollectItem take(int item, int collector) {
        return new SPacketCollectItem(item, collector);
    }

    private static SPacketTimeUpdate time(long gameTime) {
        return new SPacketTimeUpdate(gameTime, 0L, true);
    }

    private static SPacketJoinGame login(int playerId) {
        return new SPacketJoinGame(playerId, GameType.SURVIVAL, false, DimensionType.OVERWORLD.getId(),
                EnumDifficulty.NORMAL, 20, WorldType.DEFAULT, false);
    }

    private static SPacketRespawn respawn() {
        return respawn(DimensionType.OVERWORLD);
    }

    private static SPacketRespawn respawn(DimensionType dimension) {
        return new SPacketRespawn(dimension.getId(), EnumDifficulty.NORMAL, WorldType.DEFAULT, GameType.SURVIVAL);
    }

    private static SPacketSpawnPlayer addPlayer(int id) {
        PacketBuffer buffer = new PacketBuffer(Unpooled.buffer());
        buffer.writeVarInt(id);
        buffer.writeUniqueId(new UUID(2, id));
        buffer.writeDouble(0.0);
        buffer.writeDouble(64.0);
        buffer.writeDouble(0.0);
        buffer.writeByte(0);
        buffer.writeByte(0);
        buffer.writeByte(255);
        return decoded(new SPacketSpawnPlayer(), buffer);
    }

    private static EntityPacketCapture capture() {
        return capture(true);
    }

    private static EntityPacketCapture capture(boolean cartWaits) {
        PlayerEntityIds players = new PlayerEntityIds();
        players.login(DOWNLOADER);
        return new EntityPacketCapture(false, new SendRangeEstimator(),
                new SendRangeSampler(System::nanoTime, false), OVERWORLD,
                EntityBudget.ofBytes(Long.MAX_VALUE), players, true, cartWaits,
                new HopperLookupImpl(BobbyChunkFilter.INACTIVE));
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

    private static SPacketSpawnObject addEntity(int id, UUID uuid) {
        return addEntity(id, uuid, 10);
    }

    private static SPacketSpawnObject addEntity(int id, UUID uuid, int objectType) {
        return addEntity(id, uuid, objectType, 0, 0.0, 0.0, 0.0, Vec3d.ZERO);
    }

    private static SPacketSpawnObject addEntity(int id, UUID uuid, int objectType, int data, double x, double y,
            double z, Vec3d velocity) {
        // This band's spawn packet is built from the spawned entity and an object-type id, not from an EntityType, so a
        // bare entity stands in for the object the id names.
        Entity source = new PlaceholderEntity();
        source.setEntityId(id);
        source.setUniqueId(uuid);
        source.posX = x;
        source.posY = y;
        source.posZ = z;
        source.motionX = velocity.xCoord;
        source.motionY = velocity.yCoord;
        source.motionZ = velocity.zCoord;
        return new SPacketSpawnObject(source, objectType, data);
    }

    private static final class PlaceholderEntity extends Entity {
        private PlaceholderEntity() {
            super(null);
        }

        @Override
        protected void entityInit() {}

        @Override
        protected void readEntityFromNBT(NBTTagCompound tag) {}

        @Override
        protected void writeEntityToNBT(NBTTagCompound tag) {}
    }

    /**
     * An item frame's spawn-object payload carries a HORIZONTAL facing index, not the all-six one. Reading it with the
     * all-six lookup maps 0 and 1 onto down and up, which a hanging entity rejects outright, so the frame is dropped
     * from the download entirely; and it maps 3 onto south where the server meant east, so the frame is saved facing
     * the wrong way with nothing logged.
     */
    @Test
    void anItemFrameKeepsTheFacingTheServerSent() {
        for (EnumFacing sent : EnumFacing.HORIZONTALS) {
            BlockPos pos = new BlockPos(4, 64, 8);
            EntityItemFrame source = new EntityItemFrame(HeadlessLevel.get(), pos, sent);
            // Exactly what the server writes: object type 71 with the facing as a horizontal index.
            SPacketSpawnObject add = new SPacketSpawnObject(source, 71, sent.getHorizontalIndex(), pos);

            Entity rebuilt = EntityPacketCapture.createSpawnObject(add, HeadlessLevel.get());

            assertEquals(sent, ((EntityItemFrame) rebuilt).facingDirection,
                    "an item frame reconstructed from its spawn packet keeps the facing the server sent");
        }
    }
}
