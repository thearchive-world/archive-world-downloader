// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.parrot.Parrot;
import net.minecraft.world.entity.vehicle.boat.Boat;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.storage.SimpleRegionStorage;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import world.thearchive.wdl.adapter.impl.EntitySinkImpl;
import world.thearchive.wdl.adapter.impl.HopperLookupImpl;
import world.thearchive.wdl.adapter.impl.LevelDataWriterImpl;
import world.thearchive.wdl.adapter.impl.VersionAdapterImpl;
import world.thearchive.wdl.compat.bobby.BobbyChunkFilter;
import world.thearchive.wdl.core.CoveredChunkIndex;
import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.EntityBudget;
import world.thearchive.wdl.core.PlayerEntityIds;
import world.thearchive.wdl.core.SaveProgress;
import world.thearchive.wdl.core.SavedChunkIndex;
import world.thearchive.wdl.core.SendRangeEstimator;
import world.thearchive.wdl.core.SendRangeSampler;
import world.thearchive.wdl.core.WdlConfig;
import world.thearchive.wdl.core.WorldOutputConfig;
import world.thearchive.wdl.testsupport.EntityFixtures;
import world.thearchive.wdl.testsupport.HeadlessLevel;
import world.thearchive.wdl.testsupport.HeadlessPlatformBridge;
import world.thearchive.wdl.testsupport.TestRegistries;

class LiveCaptureSessionShoulderTest {
    private static final UUID KIWI = UUID.fromString("3c5e8a14-27b9-4f60-9d13-a8e4f2b07c51");
    private static final UUID POLLY = UUID.fromString("91d0b6f2-4a3e-4c78-b5e9-0f62c1d7a384");
    private static final UUID VEHICLE = UUID.fromString("6b1d5f2c-9a30-4e11-b8c7-5d0e3a71f402");
    private static final UUID NEIGHBOR = UUID.fromString("2f9c4b18-7d60-4a35-9e21-0c7b6d5a3e14");
    private static final UUID PLAYER_UUID = UUID.fromString("7e2b4c90-1d5a-4f83-a6c2-5b9e0d3f7a18");
    private static final UUID SERVER = UUID.fromString("5a0c3e7d-91b2-3f46-8d15-c2e7a9b04f61");
    private static final UUID SINGLEPLAYER = UUID.fromString("c41f9a62-07d3-4e58-b9a1-6e2d8f305c17");
    private static final int GREEN = 2;
    private static final int BLUE = 1;
    private static final Object PLAYER = new Object();
    private static final Object LEVEL = new Object();
    private static final Predicate<UUID> NOTHING_IN_LEVEL = uuid -> false;
    // Kiwi stands in chunk (0, 0) and Polly in chunk (1, 0), so each fallback lands in a chunk of its own.
    private static final double KIWI_X = 8.5;
    private static final double POLLY_X = 24.5;
    private static final double PARROT_Y = 64.0;
    private static final double PARROT_Z = 8.5;

    private static RegistryAccess.Frozen registries;

    @BeforeAll
    static void bootstrapVanilla() {
        registries = TestRegistries.frozen();
    }

    private static ChunkPos kiwiChunk() {
        return new ChunkPos(0, 0);
    }

    private static ChunkPos pollyChunk() {
        return new ChunkPos(1, 0);
    }

    private static CompoundTag kiwiTag() {
        return EntityFixtures.entityAt("minecraft:parrot", KIWI, KIWI_X, PARROT_Y, PARROT_Z);
    }

    private static CompoundTag pollyTag() {
        return EntityFixtures.entityAt("minecraft:parrot", POLLY, POLLY_X, PARROT_Y, PARROT_Z);
    }

    private static ShoulderWatch.Sighting vanished(CompoundTag tag, int variant, ResourceKey<Level> dimension) {
        UUID uuid = EntityMerge.readUuid(tag);
        assertNotNull(uuid);
        return new ShoulderWatch.Sighting(uuid, variant, false, true, tag, dimension);
    }

    /**
     * Entity and container capture are off so the constructor publishes no process-wide capture into the static
     * activation slots.
     */
    private static LiveCaptureSession session(VersionAdapter adapter, Path configDirectory,
            @Nullable PlayerIds playerIds, DownloadMode mode) {
        return session(adapter, configDirectory, playerIds, mode, false);
    }

    /** A session built with entity capture on publishes its packet capture, which the test must deactivate. */
    private static LiveCaptureSession session(VersionAdapter adapter, Path configDirectory,
            @Nullable PlayerIds playerIds, DownloadMode mode, boolean captureEntities) {
        Properties properties = new Properties();
        properties.setProperty("captureEntities", Boolean.toString(captureEntities));
        properties.setProperty("captureContainers", "false");
        WdlConfig config = WdlConfig.parse(properties);
        assertEquals(captureEntities, config.captureEntities());
        assertFalse(config.captureContainers(), "the fixture must not publish an interaction capture");
        return new LiveCaptureSession(adapter, new HeadlessPlatformBridge(configDirectory), config, null,
                Level.OVERWORLD, Level.OVERWORLD, registries, new DownloadTarget("headless", null, mode),
                new SavedChunkIndex(), new CoveredChunkIndex(), new SendRangeEstimator(), false, false,
                BobbyChunkFilter.INACTIVE, true, () -> true, poll -> poll.player(0, 64, 0), () -> {}, playerIds,
                new PlayerEntityIds());
    }

    private static LiveCaptureSession session(VersionAdapter adapter, Path configDirectory,
            @Nullable PlayerIds playerIds) {
        return session(adapter, configDirectory, playerIds, DownloadMode.NEW);
    }

    private static LiveCaptureSession session(Path configDirectory) {
        return session(new VersionAdapterImpl(), configDirectory, null);
    }

    private static LiveCaptureSession resumingSession(VersionAdapter adapter, Path configDirectory) {
        return session(adapter, configDirectory, null, DownloadMode.RESUME);
    }

    private static LiveCaptureSession resumingSession(Path configDirectory) {
        return resumingSession(new VersionAdapterImpl(), configDirectory);
    }

    /** Past the start's window, so an unmatched fill is not taken for one set since before the download began. */
    private static void startWatching(LiveCaptureSession session) {
        for (int i = 0; i <= ShoulderWatch.WINDOW_TICKS; i++) {
            session.applyShoulderTick(PLAYER, LEVEL, null, null, List.of(), NOTHING_IN_LEVEL);
        }
    }

    private static void bindKiwi(LiveCaptureSession session, ResourceKey<Level> vanishedFrom) {
        startWatching(session);
        session.applyShoulderTick(PLAYER, LEVEL, GREEN, null, List.of(vanished(kiwiTag(), GREEN, vanishedFrom)),
                NOTHING_IN_LEVEL);
        assertTrue(session.shoulderWatch().holds(KIWI), "precondition: Kiwi climbed on and is bound");
    }

    private static void kiwiHopsOff(LiveCaptureSession session) {
        session.applyShoulderTick(PLAYER, LEVEL, null, null, List.of(), KIWI::equals);
        assertFalse(session.shoulderWatch().holds(KIWI), "precondition: Kiwi is back in view and unbound");
    }

    private static CompoundTag playerRecord() {
        CompoundTag raw = new CompoundTag();
        raw.store("UUID", UUIDUtil.CODEC, PLAYER_UUID);
        return raw;
    }

    @Test
    void aBoundUuidIsSkippedByFlushPromoteAndAbandonedCount(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        EntityPacketCapture capture = installPacketCapture(session);
        captureTerrain(session, kiwiChunk());
        bufferEntity(session, KIWI, kiwiChunk(), kiwiTag());
        bufferEntity(session, VEHICLE, pollyChunk(),
                EntityFixtures.entityCarrying(EntityFixtures.entity("minecraft:oak_boat", VEHICLE), kiwiTag()));
        spawn(capture, 1, KIWI, kiwiChunk());
        spawn(capture, 2, KIWI, kiwiChunk());

        bindKiwi(session, Level.OVERWORLD);

        EntityBuffer buffer = state(session, "entityBuffer");
        assertNull(buffer.chunkOf(KIWI), "the copy buffered before the climb is gone");
        List<CompoundTag> vehicle = buffer.drainChunk(pollyChunk());
        assertEquals(1, vehicle.size(), "the vehicle Kiwi rode stays buffered");
        assertEquals(Set.of(VEHICLE), EntityTreeWalk.byUuid(vehicle.get(0)).keySet(), "without Kiwi in its tree");
        assertFalse(capture.holdsUuid(KIWI), "and every held frame of Kiwi, under either id, is dropped");

        spawn(capture, 3, KIWI, kiwiChunk());
        spawn(capture, 6, NEIGHBOR, kiwiChunk());
        session.countAbandonedFrames();
        assertEquals(1, losses(session, "drainAbortDrops"),
                "a held parrot's frame is not an abandoned entity, and the frame beside it still is");

        spawn(capture, 4, KIWI, kiwiChunk());
        spawn(capture, 7, NEIGHBOR, kiwiChunk());
        session.promotePacketEntities(LiveCaptureSession.PromotePass.FINISH, 0, 0, 0);
        assertEquals(1, losses(session, "createDrops"),
                "the promote skipped only the held frame; each reconstruct in this level-free fixture counts one");

        bufferEntity(session, KIWI, kiwiChunk(), kiwiTag());
        bufferEntity(session, NEIGHBOR, kiwiChunk(), EntityFixtures.entity("minecraft:pig", NEIGHBOR));
        WorldPaths paths = paths(temporary.resolve("save"));
        AsyncSaveWriter writer = saveWriter(paths);
        session.flushEntityChunk(writer, kiwiChunk());
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the flush must not fail the save");
        assertEquals(Set.of(NEIGHBOR), uuidsIn(entityChunk(paths, Level.OVERWORLD, kiwiChunk())),
                "the flush writes the chunk without the held parrot");

        kiwiHopsOff(session);
        spawn(capture, 5, KIWI, kiwiChunk());
        session.promotePacketEntities(LiveCaptureSession.PromotePass.FINISH, 0, 0, 0);
        assertEquals(2, losses(session, "createDrops"), "once Kiwi hopped off, its new frame is promoted again");
    }

    @Test
    void aParrotThatLandsOnTheShoulderAfterMovingToTheStoreIsOnTheShoulderOnly(@TempDir Path temporary)
            throws Exception {
        LiveCaptureSession session = session(temporary);
        EntityPacketCapture capture = installPacketCapture(session);
        captureTerrain(session, kiwiChunk());
        spawn(capture, 1, KIWI, kiwiChunk());
        capture.kept(1, capture.spawnCount());
        assertEquals(1, capture.storedCount(), "precondition: Kiwi's finished record moved to the store");

        bindKiwi(session, Level.OVERWORLD);

        assertFalse(capture.tracks(1), "the bind took Kiwi's stored copy out");
        assertFalse(capture.holdsUuid(KIWI), "so nothing of Kiwi is held to be written into the world");
        assertEquals(0, capture.storedCount(), "and the store is empty again");
    }

    @Test
    void aBindWithEntityCaptureOffDropsNothingAndDoesNotThrow(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        assertNull(state(session, "packetCapture"), "precondition: entity capture is off");
        bufferEntity(session, NEIGHBOR, kiwiChunk(), EntityFixtures.entity("minecraft:pig", NEIGHBOR));

        bindKiwi(session, Level.OVERWORLD);

        EntityBuffer buffer = state(session, "entityBuffer");
        assertEquals(kiwiChunk(), buffer.chunkOf(NEIGHBOR), "nothing else is dropped");
    }

    @Test
    void aBoundShoulderWritesTheBoundTag(@TempDir Path temporary) {
        LiveCaptureSession session = session(temporary);
        bindKiwi(session, Level.OVERWORLD);
        CompoundTag raw = playerRecord();

        LiveCaptureSession.ShoulderOutcome outcome = session.putShoulderEntries(raw, GREEN, null);

        assertEquals(kiwiTag(), raw.get("ShoulderEntityLeft"), "Kiwi's own tag, name and all, is on the shoulder");
        assertFalse(raw.contains("ShoulderEntityRight"));
        assertEquals(Set.of(KIWI), outcome.boundWritten());
        assertEquals(Set.of(), outcome.priorSidesCarried());

        CompoundTag otherColor = playerRecord();
        LiveCaptureSession.ShoulderOutcome repainted = session.putShoulderEntries(otherColor, BLUE, null);
        assertFalse(otherColor.contains("ShoulderEntityLeft"), "a blue shoulder at the finish is not Kiwi");
        assertEquals(Set.of(), repainted.boundWritten());
    }

    @Test
    void aSinceTheStartShoulderWritesTheStandIn(@TempDir Path temporary) {
        LiveCaptureSession offline = session(new VersionAdapterImpl(), temporary,
                new PlayerIds(SERVER, SINGLEPLAYER));
        offline.applyShoulderTick(PLAYER, LEVEL, BLUE, null, List.of(), NOTHING_IN_LEVEL);
        CompoundTag raw = playerRecord();

        LiveCaptureSession.ShoulderOutcome outcome = offline.putShoulderEntries(raw, BLUE, null);

        assertEquals(PlayerTag.shoulderStandIn("minecraft:parrot", BLUE, SINGLEPLAYER), raw.get("ShoulderEntityLeft"),
                "the singleplayer id owns it, so it hops off tame and the player's");
        assertEquals(Set.of(), outcome.boundWritten());

        LiveCaptureSession online = session(temporary);
        online.applyShoulderTick(PLAYER, LEVEL, null, BLUE, List.of(), NOTHING_IN_LEVEL);
        CompoundTag onlineRaw = playerRecord();
        online.putShoulderEntries(onlineRaw, null, BLUE);
        assertEquals(PlayerTag.shoulderStandIn("minecraft:parrot", BLUE, PLAYER_UUID),
                onlineRaw.get("ShoulderEntityRight"), "with no ids resolved, the record's own player owns it");
    }

    @Test
    void aSinceTheStartShoulderOfAnotherColorAtTheFinishWritesNoStandIn(@TempDir Path temporary) {
        LiveCaptureSession session = session(temporary);
        session.applyShoulderTick(PLAYER, LEVEL, BLUE, null, List.of(), NOTHING_IN_LEVEL);
        CompoundTag raw = playerRecord();

        session.putShoulderEntries(raw, GREEN, null);

        assertFalse(raw.contains("ShoulderEntityLeft"),
                "the shoulder changed after the watch last saw it, so the blue parrot is not what sits there");
    }

    @Test
    void anUnmatchedFillWritesNoStandIn(@TempDir Path temporary) {
        LiveCaptureSession session = session(temporary);
        startWatching(session);
        session.applyShoulderTick(PLAYER, LEVEL, BLUE, null, List.of(), NOTHING_IN_LEVEL);
        CompoundTag raw = playerRecord();

        session.putShoulderEntries(raw, BLUE, null);

        assertFalse(raw.contains("ShoulderEntityLeft"),
                "nothing was held, so the parrot's ground copy is its copy and a stand-in would be a second one");
    }

    @Test
    void aBoundParrotWithNoRecordGoesIntoTheWorld(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        bindKiwi(session, Level.NETHER);

        WorldPaths paths = writeFallbacks(session, temporary);

        assertEquals(Set.of(KIWI), uuidsIn(entityChunk(paths, Level.NETHER, kiwiChunk())),
                "where Kiwi vanished from, since no record carries it");
        assertNull(entityChunk(paths, Level.OVERWORLD, kiwiChunk()), "not where the download finished");
        assertFalse(session.isPartialSave(0, 0));
    }

    @Test
    void aShoulderEntryWithoutCommittedRecordGoesIntoTheWorld(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        bindKiwi(session, Level.OVERWORLD);
        session.putShoulderEntries(playerRecord(), GREEN, null);

        WorldPaths paths = writeFallbacks(session, temporary);

        assertEquals(Set.of(KIWI), uuidsIn(entityChunk(paths, Level.OVERWORLD, kiwiChunk())),
                "a record whose build threw after the entry was put never reaches the save");
    }

    @Test
    void aBoundShoulderEmptyAtTheFinishGoesIntoTheWorld(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        bindKiwi(session, Level.OVERWORLD);
        session.commitRecordShoulders(session.putShoulderEntries(playerRecord(), null, null));

        WorldPaths paths = writeFallbacks(session, temporary);

        assertEquals(Set.of(KIWI), uuidsIn(entityChunk(paths, Level.OVERWORLD, kiwiChunk())),
                "the shoulder emptied with no reappearance seen, so the bound tag is Kiwi's only copy");
    }

    @Test
    void aBoundParrotThatHoppedOffUnbufferedGoesIntoTheWorld(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        bindKiwi(session, Level.OVERWORLD);
        kiwiHopsOff(session);
        session.commitRecordShoulders(session.putShoulderEntries(playerRecord(), null, null));

        WorldPaths paths = writeFallbacks(session, temporary);

        assertEquals(Set.of(KIWI), uuidsIn(entityChunk(paths, Level.OVERWORLD, kiwiChunk())),
                "no copy of Kiwi entered the buffer after the hop, and the bind dropped the one before it");
    }

    @Test
    void aDroppedParrotThatHoppedOffIsNotWrittenFromItsFallback(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        bindKiwi(session, Level.OVERWORLD);
        kiwiHopsOff(session);
        installPacketCapture(session).dropped().add(KIWI);
        session.commitRecordShoulders(session.putShoulderEntries(playerRecord(), null, null));

        WorldPaths paths = writeFallbacks(session, temporary);

        assertNull(entityChunk(paths, Level.OVERWORLD, kiwiChunk()),
                "Kiwi died after the hop, so its old shoulder tag is no copy to save");
    }

    @Test
    void aDroppedParrotStillBoundIsNotWrittenFromItsFallback(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        bindKiwi(session, Level.OVERWORLD);
        installPacketCapture(session).dropped().add(KIWI);
        session.commitRecordShoulders(session.putShoulderEntries(playerRecord(), null, null));

        WorldPaths paths = writeFallbacks(session, temporary);

        assertNull(entityChunk(paths, Level.OVERWORLD, kiwiChunk()),
                "Kiwi hopped off and died between two ticks, so the tag still bound is no copy to save");
    }

    @Test
    void aBoundParrotThatHoppedOffAndWasBufferedIsNotAlsoWritten(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        bindKiwi(session, Level.OVERWORLD);
        kiwiHopsOff(session);
        Parrot kiwi = new Parrot(EntityTypes.PARROT, HeadlessLevel.get());
        kiwi.setUUID(KIWI);
        session.recordSaved(KIWI, kiwi);
        session.commitRecordShoulders(session.putShoulderEntries(playerRecord(), null, null));

        WorldPaths paths = writeFallbacks(session, temporary);

        assertNull(entityChunk(paths, Level.OVERWORLD, kiwiChunk()), "its fresh buffered copy is the one saved");
    }

    @Test
    void aBoundParrotThatHoppedOffAndWasBufferedAsPassengerIsNotAlsoWritten(@TempDir Path temporary)
            throws Exception {
        LiveCaptureSession session = session(temporary);
        bindKiwi(session, Level.OVERWORLD);
        kiwiHopsOff(session);
        Boat boat = new Boat(EntityTypes.OAK_BOAT, HeadlessLevel.get(), () -> Items.OAK_BOAT);
        boat.setUUID(VEHICLE);
        Parrot kiwi = new Parrot(EntityTypes.PARROT, HeadlessLevel.get());
        kiwi.setUUID(KIWI);
        assertTrue(kiwi.startRiding(boat, true, false), "precondition: Kiwi rides the boat");
        session.recordSaved(VEHICLE, boat);
        session.commitRecordShoulders(session.putShoulderEntries(playerRecord(), null, null));

        WorldPaths paths = writeFallbacks(session, temporary);

        assertNull(entityChunk(paths, Level.OVERWORLD, kiwiChunk()),
                "the boat's buffered tree carries Kiwi, so the bound tag would be a second Kiwi");
    }

    @Test
    void aHoppedOffParrotRidingWithThePlayerIsNotAlsoWritten(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        bindKiwi(session, Level.OVERWORLD);
        kiwiHopsOff(session);
        Set<UUID> excluded = state(session, "excludedRootVehicleUuids");
        excluded.addAll(List.of(VEHICLE, KIWI));
        CompoundTag raw = playerRecord();
        session.commitRecordShoulders(session.putShoulderEntries(raw, null, null));
        set(session, "capturedPlayer", new CapturedPlayer(raw, BlockPos.ZERO, 0.0F, 0.0F, Level.OVERWORLD,
                GameType.SURVIVAL, Difficulty.NORMAL));

        WorldPaths paths = writeFallbacks(session, temporary);

        assertNull(entityChunk(paths, Level.OVERWORLD, kiwiChunk()),
                "the record's RootVehicle carries Kiwi in the player's boat");
    }

    @Test
    void aHoppedOffParrotInTheRiddenTreeIsWrittenWhenNoRecordIsSaved(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        bindKiwi(session, Level.OVERWORLD);
        kiwiHopsOff(session);
        Set<UUID> excluded = state(session, "excludedRootVehicleUuids");
        excluded.addAll(List.of(VEHICLE, KIWI));

        WorldPaths paths = writeFallbacks(session, temporary);

        assertEquals(Set.of(KIWI), uuidsIn(entityChunk(paths, Level.OVERWORLD, kiwiChunk())),
                "with no record, the ridden tree reaches no save, so the bound tag is Kiwi's only copy");
    }

    @Test
    void aBoundParrotOnTheRecordIsNotAlsoWrittenToTheWorld(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        bindKiwi(session, Level.OVERWORLD);
        CompoundTag raw = playerRecord();
        session.commitRecordShoulders(session.putShoulderEntries(raw, GREEN, null));

        WorldPaths paths = writeFallbacks(session, temporary);

        assertTrue(raw.contains("ShoulderEntityLeft"), "precondition: the record carries Kiwi");
        assertNull(entityChunk(paths, Level.OVERWORLD, kiwiChunk()), "so the world does not get a second Kiwi");
    }

    @Test
    void aFallbackTheSinkRefusesCountsAsLost(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(new RefusingEntitySinkAdapter(), temporary, null);
        bindKiwi(session, Level.OVERWORLD);
        assertFalse(session.isPartialSave(0, 0), "precondition: nothing is lost yet");

        WorldPaths paths = writeFallbacks(session, temporary);

        assertEquals(1, losses(session, "shoulderParrotsLost"), "the parrot is in neither place");
        assertTrue(session.isPartialSave(0, 0), "so the finish verdict reads partial");
        assertNull(entityChunk(paths, Level.OVERWORLD, kiwiChunk()));
    }

    @Test
    void aFallbackTheSinkThrowsOnCountsAsLostAndGoesOn(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(new ThrowingOnceEntitySinkAdapter(), temporary, null);
        startWatching(session);
        session.applyShoulderTick(PLAYER, LEVEL, GREEN, BLUE,
                List.of(vanished(kiwiTag(), GREEN, Level.OVERWORLD), vanished(pollyTag(), BLUE, Level.OVERWORLD)),
                NOTHING_IN_LEVEL);
        assertEquals(KIWI, session.shoulderWatch().unwrittenFallbacks().get(0).uuid(),
                "precondition: Kiwi's write is the one that throws");

        WorldPaths paths = writeFallbacks(session, temporary);

        assertEquals(1, losses(session, "shoulderParrotsLost"), "the throw loses Kiwi");
        assertTrue(session.isPartialSave(0, 0), "so the finish verdict reads partial");
        assertNull(entityChunk(paths, Level.OVERWORLD, kiwiChunk()));
        assertEquals(Set.of(POLLY), uuidsIn(entityChunk(paths, Level.OVERWORLD, pollyChunk())),
                "and Polly's write behind it still runs");
    }

    @Test
    void aSinceTheStartShoulderCarriesTheEarlierEntryOfItsColor(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = resumingSession(temporary);
        CompoundTag polly = parrot(POLLY, POLLY_X, BLUE);
        CompoundTag kiwi = parrot(KIWI, KIWI_X, GREEN);
        writePriorPlayerTag(session, temporary.resolve("save"), priorRecord(Level.OVERWORLD, polly, kiwi));
        markSinceTheStart(session, GREEN, null);
        CompoundTag raw = playerRecord();

        LiveCaptureSession.ShoulderOutcome outcome = session.putShoulderEntries(raw, GREEN, null);

        assertEquals(kiwi, raw.get("ShoulderEntityLeft"),
                "the green parrot the earlier download saved whole, not a nameless stand-in or the blue one");
        assertEquals(Set.of(ShoulderWatch.Side.RIGHT), outcome.priorSidesCarried());
    }

    @Test
    void twoParrotsThatChangedSidesAreBothCarried(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = resumingSession(temporary);
        CompoundTag kiwi = parrot(KIWI, KIWI_X, GREEN);
        CompoundTag blue = PlayerTag.shoulderStandIn("minecraft:parrot", BLUE, SERVER);
        writePriorPlayerTag(session, temporary.resolve("save"), priorRecord(Level.OVERWORLD, kiwi, blue));
        markSinceTheStart(session, BLUE, GREEN);
        CompoundTag raw = playerRecord();

        LiveCaptureSession.ShoulderOutcome outcome = session.putShoulderEntries(raw, BLUE, GREEN);

        assertEquals(blue, raw.get("ShoulderEntityLeft"), "the earlier blue entry, its own owner and all");
        assertEquals(kiwi, raw.get("ShoulderEntityRight"), "and Kiwi, now on the other shoulder");
        assertEquals(Set.of(ShoulderWatch.Side.LEFT, ShoulderWatch.Side.RIGHT), outcome.priorSidesCarried());
    }

    @Test
    void oneEarlierEntryIsCarriedOnce(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = resumingSession(temporary);
        CompoundTag polly = parrot(POLLY, POLLY_X, BLUE);
        writePriorPlayerTag(session, temporary.resolve("save"), priorRecord(Level.OVERWORLD, polly, null));
        markSinceTheStart(session, BLUE, BLUE);
        CompoundTag raw = playerRecord();

        LiveCaptureSession.ShoulderOutcome outcome = session.putShoulderEntries(raw, BLUE, BLUE);

        assertEquals(polly, raw.get("ShoulderEntityLeft"));
        assertEquals(PlayerTag.shoulderStandIn("minecraft:parrot", BLUE, PLAYER_UUID), raw.get("ShoulderEntityRight"),
                "Polly is one parrot, so the second blue shoulder gets a stand-in");
        assertEquals(Set.of(ShoulderWatch.Side.LEFT), outcome.priorSidesCarried());
    }

    @ParameterizedTest
    @EnumSource(SeenAs.class)
    void anEarlierEntrySeenAsMobIsNotCarried(SeenAs term, @TempDir Path temporary) throws Exception {
        LiveCaptureSession session = resumingSession(temporary);
        writePriorPlayerTag(session, temporary.resolve("save"),
                priorRecord(Level.OVERWORLD, parrot(KIWI, KIWI_X, BLUE), null));
        markSinceTheStart(session, BLUE, null);
        see(session, term);
        CompoundTag raw = playerRecord();

        LiveCaptureSession.ShoulderOutcome outcome = session.putShoulderEntries(raw, BLUE, null);

        assertEquals(PlayerTag.shoulderStandIn("minecraft:parrot", BLUE, PLAYER_UUID), raw.get("ShoulderEntityLeft"),
                "Kiwi was a mob this session, so the blue shoulder is some other parrot");
        assertEquals(Set.of(), outcome.priorSidesCarried());
    }

    @Test
    void aSeenEntryIsPassedOverForTheOtherOfItsColor(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = resumingSession(temporary);
        CompoundTag polly = parrot(POLLY, POLLY_X, BLUE);
        writePriorPlayerTag(session, temporary.resolve("save"),
                priorRecord(Level.OVERWORLD, parrot(KIWI, KIWI_X, BLUE), polly));
        markSinceTheStart(session, BLUE, null);
        see(session, SeenAs.SAVED);
        CompoundTag raw = playerRecord();

        LiveCaptureSession.ShoulderOutcome outcome = session.putShoulderEntries(raw, BLUE, null);

        assertEquals(polly, raw.get("ShoulderEntityLeft"), "Kiwi was a mob this session, so the blue one is Polly");
        assertEquals(Set.of(ShoulderWatch.Side.RIGHT), outcome.priorSidesCarried());
    }

    @Test
    void aTwinStandInNotCarriedIsReleased(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = resumingSession(temporary);
        CompoundTag twin = PlayerTag.shoulderStandIn("minecraft:parrot", BLUE, SERVER);
        writePriorPlayerTag(session, temporary.resolve("save"), priorRecord(Level.OVERWORLD, twin, twin.copy()));
        markSinceTheStart(session, BLUE, null);
        CompoundTag raw = playerRecord();
        LiveCaptureSession.ShoulderOutcome outcome = session.putShoulderEntries(raw, BLUE, null);
        session.commitRecordShoulders(outcome);

        WorldPaths paths = releaseInto(session, temporary);

        assertEquals(twin, raw.get("ShoulderEntityLeft"));
        assertEquals(Set.of(ShoulderWatch.Side.LEFT), outcome.priorSidesCarried());
        assertEquals(List.of(atRecordPosition(twin)), entitiesIn(entityChunk(paths, Level.OVERWORLD, recordChunk())),
                "the twin left on the other shoulder is a second parrot, equal tags or not");
    }

    @Test
    void anUncarriedEntrySavedAsMobIsDropped(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = resumingSession(temporary);
        writePriorPlayerTag(session, temporary.resolve("save"),
                priorRecord(Level.OVERWORLD, parrot(KIWI, KIWI_X, GREEN), parrot(POLLY, POLLY_X, BLUE)));
        see(session, SeenAs.SAVED);
        commitFreshRecord(session);

        WorldPaths paths = releaseInto(session, temporary);

        assertEquals(Set.of(POLLY), uuidsIn(entityChunk(paths, Level.OVERWORLD, recordChunk())),
                "this download saved Kiwi as a mob, so only Polly is released");
    }

    @Test
    void anUncarriedEntryDroppedAsMobIsDropped(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = resumingSession(temporary);
        writePriorPlayerTag(session, temporary.resolve("save"),
                priorRecord(Level.OVERWORLD, parrot(KIWI, KIWI_X, GREEN), parrot(POLLY, POLLY_X, BLUE)));
        see(session, SeenAs.DROPPED);
        commitFreshRecord(session);

        WorldPaths paths = releaseInto(session, temporary);

        assertEquals(Set.of(POLLY), uuidsIn(entityChunk(paths, Level.OVERWORLD, recordChunk())),
                "Kiwi died as a mob in this download, so only Polly is released");
    }

    @Test
    void anUncarriedEntryBoundThisSessionIsDropped(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = resumingSession(temporary);
        writePriorPlayerTag(session, temporary.resolve("save"),
                priorRecord(Level.OVERWORLD, parrot(KIWI, KIWI_X, GREEN), null));
        bindKiwi(session, Level.OVERWORLD);
        Set<UUID> saved = state(session, "savedEntities");
        assertEquals(Set.of(), saved, "precondition: Kiwi was never saved as a mob");
        session.commitRecordShoulders(session.putShoulderEntries(playerRecord(), GREEN, null));

        WorldPaths paths = releaseInto(session, temporary);

        assertNull(entityChunk(paths, Level.OVERWORLD, recordChunk()), "the bound tag on the record is Kiwi's copy");
        assertNull(entityChunk(paths, Level.OVERWORLD, kiwiChunk()));
    }

    @Test
    void anUncarriedEntryUnseenIsReleasedAtTheRecordPosition(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = resumingSession(temporary);
        writePriorPlayerTag(session, temporary.resolve("save"),
                priorRecord(Level.NETHER, parrot(KIWI, KIWI_X, GREEN), null));
        commitFreshRecord(session);

        WorldPaths paths = releaseInto(session, temporary);

        List<CompoundTag> released = entitiesIn(entityChunk(paths, Level.NETHER, recordChunk()));
        assertEquals(1, released.size(), "Kiwi hopped off before the resume and was not seen again");
        assertEquals(KIWI, EntityMerge.readUuid(released.get(0)));
        assertEquals(recordPosition(), released.get(0).get("Pos"), "where the earlier record left the player");
        assertNull(entityChunk(paths, Level.NETHER, kiwiChunk()), "not at the position its own tag carries");
        assertNull(entityChunk(paths, Level.OVERWORLD, recordChunk()), "and not where this download finished");
        assertNull(entityChunk(paths, Level.OVERWORLD, kiwiChunk()));
        assertFalse(session.isPartialSave(0, 0));
    }

    @Test
    void anUncarriedStandInIsReleasedWithPosition(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = resumingSession(temporary);
        CompoundTag standIn = PlayerTag.shoulderStandIn("minecraft:parrot", BLUE, SERVER);
        writePriorPlayerTag(session, temporary.resolve("save"), priorRecord(Level.OVERWORLD, null, standIn));
        commitFreshRecord(session);

        WorldPaths paths = releaseInto(session, temporary);

        assertEquals(List.of(atRecordPosition(standIn)),
                entitiesIn(entityChunk(paths, Level.OVERWORLD, recordChunk())),
                "a stand-in has no position of its own, so it takes the earlier record's");
        assertFalse(session.isPartialSave(0, 0));
    }

    @Test
    void aStandInWhoseShoulderWasSeenToEmptyIsDropped(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(new VersionAdapterImpl(), temporary, null, DownloadMode.RESUME, true);
        EntityPacketCapture capture = state(session, "packetCapture");
        try {
            CompoundTag green = PlayerTag.shoulderStandIn("minecraft:parrot", GREEN, SERVER);
            writePriorPlayerTag(session, temporary.resolve("save"),
                    priorRecord(Level.OVERWORLD, PlayerTag.shoulderStandIn("minecraft:parrot", BLUE, SERVER), green));
            blueHopsOffSinceTheStart(session);
            commitFreshRecord(session);

            WorldPaths paths = releaseInto(session, temporary);

            assertEquals(List.of(atRecordPosition(green)),
                    entitiesIn(entityChunk(paths, Level.OVERWORLD, recordChunk())),
                    "the blue parrot became a mob in view and is captured as one, so only the green one is released");
        } finally {
            EntityPacketCapture.deactivate(capture);
        }
    }

    @Test
    void aStandInWhoseShoulderWasSeenToEmptyIsReleasedWithEntityCaptureOff(@TempDir Path temporary)
            throws Exception {
        LiveCaptureSession session = resumingSession(temporary);
        CompoundTag blue = PlayerTag.shoulderStandIn("minecraft:parrot", BLUE, SERVER);
        CompoundTag green = PlayerTag.shoulderStandIn("minecraft:parrot", GREEN, SERVER);
        writePriorPlayerTag(session, temporary.resolve("save"), priorRecord(Level.OVERWORLD, blue, green));
        blueHopsOffSinceTheStart(session);
        commitFreshRecord(session);

        WorldPaths paths = releaseInto(session, temporary);

        List<CompoundTag> released = entitiesIn(entityChunk(paths, Level.OVERWORLD, recordChunk()));
        assertEquals(2, released.size(),
                "nothing captures the blue parrot that hopped off, so its stand-in is its copy");
        assertTrue(released.containsAll(List.of(atRecordPosition(blue), atRecordPosition(green))));
    }

    @Test
    void eachShoulderTriesItsOwnEarlierEntryFirst(@TempDir Path temporary) throws Exception {
        CompoundTag standIn = PlayerTag.shoulderStandIn("minecraft:parrot", BLUE, SERVER);
        CompoundTag polly = parrot(POLLY, POLLY_X, BLUE);

        LiveCaptureSession right = resumingSession(temporary);
        writePriorPlayerTag(right, temporary.resolve("right"), priorRecord(Level.OVERWORLD, standIn, polly));
        markSinceTheStart(right, null, BLUE);
        CompoundTag rightRaw = playerRecord();
        LiveCaptureSession.ShoulderOutcome rightOutcome = right.putShoulderEntries(rightRaw, null, BLUE);
        assertEquals(polly, rightRaw.get("ShoulderEntityRight"),
                "the parrot that stayed on the right shoulder is Polly, so the left stand-in is not taken for her");
        assertEquals(Set.of(ShoulderWatch.Side.RIGHT), rightOutcome.priorSidesCarried());

        LiveCaptureSession left = resumingSession(temporary);
        writePriorPlayerTag(left, temporary.resolve("left"), priorRecord(Level.OVERWORLD, polly, standIn));
        markSinceTheStart(left, BLUE, null);
        CompoundTag leftRaw = playerRecord();
        LiveCaptureSession.ShoulderOutcome leftOutcome = left.putShoulderEntries(leftRaw, BLUE, null);
        assertEquals(polly, leftRaw.get("ShoulderEntityLeft"), "and the same holds on the left");
        assertEquals(Set.of(ShoulderWatch.Side.LEFT), leftOutcome.priorSidesCarried());
    }

    @Test
    void aReleaseToAnUnroutableDimensionCountsAsLost(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = resumingSession(temporary);
        CompoundTag prior = priorRecord(Level.OVERWORLD, parrot(KIWI, KIWI_X, GREEN), null);
        prior.putString("Dimension", "examplepack:skylands");
        writePriorPlayerTag(session, temporary.resolve("save"), prior);
        commitFreshRecord(session);

        WorldPaths paths = releaseInto(session, temporary);

        assertEquals(1, losses(session, "shoulderParrotsLost"), "Kiwi has nowhere to go and is gone");
        assertTrue(session.isPartialSave(0, 0), "so the finish verdict reads partial");
        assertNull(entityChunk(paths, Level.OVERWORLD, recordChunk()),
                "and nothing is written into the dimension this download happened to end in");
        assertNull(entityChunk(paths, Level.OVERWORLD, kiwiChunk()));
    }

    @Test
    void aReleaseWithNoReadablePositionCountsAsLost(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = resumingSession(temporary);
        CompoundTag prior = priorRecord(Level.OVERWORLD, parrot(KIWI, KIWI_X, GREEN), null);
        prior.remove("Pos");
        writePriorPlayerTag(session, temporary.resolve("save"), prior);
        commitFreshRecord(session);

        WorldPaths paths = releaseInto(session, temporary);

        assertEquals(1, losses(session, "shoulderParrotsLost"), "Kiwi has no place to go and is gone");
        assertTrue(session.isPartialSave(0, 0), "so the finish verdict reads partial");
        assertNull(entityChunk(paths, Level.OVERWORLD, kiwiChunk()), "its own position is not the earlier record's");
        assertNull(entityChunk(paths, Level.OVERWORLD, recordChunk()));
    }

    @Test
    void aStandInWhoseParrotClimbedBackOnWithEntityCaptureOffIsDropped(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = resumingSession(temporary);
        CompoundTag green = PlayerTag.shoulderStandIn("minecraft:parrot", GREEN, SERVER);
        writePriorPlayerTag(session, temporary.resolve("save"),
                priorRecord(Level.OVERWORLD, PlayerTag.shoulderStandIn("minecraft:parrot", BLUE, SERVER), green));
        blueHopsOffSinceTheStart(session);
        session.applyShoulderTick(PLAYER, LEVEL, BLUE, null, List.of(vanished(kiwiTag(), BLUE, Level.OVERWORLD)),
                NOTHING_IN_LEVEL);
        CompoundTag raw = playerRecord();
        session.commitRecordShoulders(session.putShoulderEntries(raw, BLUE, null));

        WorldPaths paths = releaseInto(session, temporary);

        assertEquals(kiwiTag(), raw.get("ShoulderEntityLeft"), "the parrot climbed back on and is saved bound");
        assertEquals(List.of(atRecordPosition(green)), entitiesIn(entityChunk(paths, Level.OVERWORLD, recordChunk())),
                "so its stand-in would be a second blue parrot, and only the green one is released");
    }

    @Test
    void aStandInWhoseShoulderTookAnotherColorWithEntityCaptureOffIsReleased(@TempDir Path temporary)
            throws Exception {
        LiveCaptureSession session = resumingSession(temporary);
        CompoundTag blue = PlayerTag.shoulderStandIn("minecraft:parrot", BLUE, SERVER);
        writePriorPlayerTag(session, temporary.resolve("save"), priorRecord(Level.OVERWORLD, blue, null));
        blueHopsOffSinceTheStart(session);
        session.applyShoulderTick(PLAYER, LEVEL, GREEN, null, List.of(vanished(kiwiTag(), GREEN, Level.OVERWORLD)),
                NOTHING_IN_LEVEL);
        assertTrue(session.shoulderWatch().everBound(KIWI), "precondition: a green parrot climbed on");
        session.commitRecordShoulders(session.putShoulderEntries(playerRecord(), GREEN, null));

        WorldPaths paths = releaseInto(session, temporary);

        assertEquals(List.of(atRecordPosition(blue)), entitiesIn(entityChunk(paths, Level.OVERWORLD, recordChunk())),
                "the green parrot is not the blue one that hopped off, which nothing saved");
    }

    @Test
    void anUncarriedEntryRidingWithThePlayerIsNotReleased(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = resumingSession(temporary);
        writePriorPlayerTag(session, temporary.resolve("save"),
                priorRecord(Level.OVERWORLD, parrot(KIWI, KIWI_X, GREEN), parrot(POLLY, POLLY_X, BLUE)));
        Set<UUID> excluded = state(session, "excludedRootVehicleUuids");
        excluded.addAll(List.of(VEHICLE, KIWI));
        CompoundTag raw = playerRecord();
        session.commitRecordShoulders(session.putShoulderEntries(raw, null, null));
        set(session, "capturedPlayer", new CapturedPlayer(raw, BlockPos.ZERO, 0.0F, 0.0F, Level.OVERWORLD,
                GameType.SURVIVAL, Difficulty.NORMAL));

        WorldPaths paths = releaseInto(session, temporary);

        assertEquals(Set.of(POLLY), uuidsIn(entityChunk(paths, Level.OVERWORLD, recordChunk())),
                "the record's RootVehicle carries Kiwi in the player's boat, so only Polly is released");
    }

    @Test
    void noFreshRecordReleasesNothing(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = resumingSession(temporary);
        writePriorPlayerTag(session, temporary.resolve("save"),
                priorRecord(Level.OVERWORLD, parrot(KIWI, KIWI_X, GREEN), null));

        WorldPaths paths = releaseInto(session, temporary);

        assertNull(entityChunk(paths, Level.OVERWORLD, recordChunk()),
                "the earlier player file stays the save's player, so its shoulder keeps Kiwi");
    }

    @Test
    void aSalvagedRecordReleasesNothing(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = resumingSession(temporary);
        CompoundTag prior = priorRecord(Level.OVERWORLD, parrot(KIWI, KIWI_X, GREEN), null);
        writePriorPlayerTag(session, temporary.resolve("save"), prior);
        set(session, "capturedPlayer", new CapturedPlayer(prior.copy(), BlockPos.ZERO, 0.0F, 0.0F, Level.OVERWORLD,
                GameType.SURVIVAL, Difficulty.NORMAL));

        WorldPaths paths = releaseInto(session, temporary);

        assertNull(entityChunk(paths, Level.OVERWORLD, recordChunk()),
                "the salvaged record starts from a copy of the earlier one, so its shoulder keeps Kiwi");
    }

    @Test
    void aBoundTagTheEarlierRecordHoldsIsNotAlsoWrittenWithoutRecord(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = resumingSession(temporary);
        writePriorPlayerTag(session, temporary.resolve("save"),
                priorRecord(Level.OVERWORLD, parrot(KIWI, KIWI_X, GREEN), null));
        startWatching(session);
        session.applyShoulderTick(PLAYER, LEVEL, GREEN, BLUE,
                List.of(vanished(kiwiTag(), GREEN, Level.OVERWORLD), vanished(pollyTag(), BLUE, Level.OVERWORLD)),
                NOTHING_IN_LEVEL);

        WorldPaths paths = writeFallbacks(session, temporary);

        assertNull(entityChunk(paths, Level.OVERWORLD, kiwiChunk()),
                "the earlier player file stays the save's player and still holds Kiwi on its shoulder");
        assertEquals(Set.of(POLLY), uuidsIn(entityChunk(paths, Level.OVERWORLD, pollyChunk())),
                "while Polly, whom it does not hold, has no other copy");
    }

    @Test
    void aFreshDownloadTakesNothingFromTheRecordItReplaces(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        writePriorPlayerTag(session, temporary.resolve("save"),
                priorRecord(Level.OVERWORLD, parrot(KIWI, KIWI_X, GREEN), parrot(POLLY, POLLY_X, BLUE)));
        markSinceTheStart(session, null, BLUE);
        session.applyShoulderTick(PLAYER, LEVEL, GREEN, BLUE, List.of(vanished(kiwiTag(), GREEN, Level.OVERWORLD)),
                NOTHING_IN_LEVEL);

        WorldPaths fallbacks = writeFallbacks(session, temporary);
        assertEquals(Set.of(KIWI), uuidsIn(entityChunk(fallbacks, Level.OVERWORLD, kiwiChunk())),
                "the folder's old player file is not this download's, so it does not stand in for Kiwi");

        CompoundTag raw = playerRecord();
        session.commitRecordShoulders(session.putShoulderEntries(raw, GREEN, BLUE));
        assertEquals(PlayerTag.shoulderStandIn("minecraft:parrot", BLUE, PLAYER_UUID), raw.get("ShoulderEntityRight"),
                "nor is its blue parrot carried");
        WorldPaths paths = releaseInto(session, temporary);
        assertNull(entityChunk(paths, Level.OVERWORLD, recordChunk()), "nor released");
    }

    @Test
    void aReleaseTheSinkRefusesCountsAsLost(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = resumingSession(new RefusingEntitySinkAdapter(), temporary);
        writePriorPlayerTag(session, temporary.resolve("save"),
                priorRecord(Level.OVERWORLD, parrot(KIWI, KIWI_X, GREEN), null));
        commitFreshRecord(session);
        assertFalse(session.isPartialSave(0, 0), "precondition: nothing is lost yet");

        WorldPaths paths = releaseInto(session, temporary);

        assertEquals(1, losses(session, "shoulderParrotsLost"), "Kiwi is in neither place");
        assertTrue(session.isPartialSave(0, 0), "so the finish verdict reads partial");
        assertNull(entityChunk(paths, Level.OVERWORLD, recordChunk()));
    }

    @Test
    void aReleaseTheSinkThrowsOnCountsAsLostAndGoesOn(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = resumingSession(new ThrowingOnceEntitySinkAdapter(), temporary);
        writePriorPlayerTag(session, temporary.resolve("save"),
                priorRecord(Level.OVERWORLD, parrot(KIWI, KIWI_X, GREEN), parrot(POLLY, POLLY_X, BLUE)));
        commitFreshRecord(session);

        WorldPaths paths = releaseInto(session, temporary);

        assertEquals(1, losses(session, "shoulderParrotsLost"), "the throw on the left shoulder loses Kiwi");
        assertTrue(session.isPartialSave(0, 0), "so the finish verdict reads partial");
        assertEquals(Set.of(POLLY), uuidsIn(entityChunk(paths, Level.OVERWORLD, recordChunk())),
                "and the right shoulder's release behind it still runs");
    }

    private static WorldPaths writeFallbacks(LiveCaptureSession session, Path temporary) throws Exception {
        WorldPaths paths = paths(temporary.resolve("save"));
        AsyncSaveWriter writer = saveWriter(paths);
        session.writeShoulderFallbacks(writer);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the fallback must not fail the save");
        return paths;
    }

    private static WorldPaths releaseInto(LiveCaptureSession session, Path temporary) throws Exception {
        WorldPaths paths = paths(temporary.resolve("save"));
        AsyncSaveWriter writer = saveWriter(paths);
        session.releaseResumedShoulderEntries(writer);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the release must not fail the save");
        return paths;
    }

    /** The first tick of the watch, so each shoulder set on it was set before the download began. */
    private static void markSinceTheStart(LiveCaptureSession session, @Nullable Integer left,
            @Nullable Integer right) {
        session.applyShoulderTick(PLAYER, LEVEL, left, right, List.of(), NOTHING_IN_LEVEL);
    }

    private static void blueHopsOffSinceTheStart(LiveCaptureSession session) {
        markSinceTheStart(session, BLUE, null);
        session.applyShoulderTick(PLAYER, LEVEL, null, null, List.of(), NOTHING_IN_LEVEL);
        assertTrue(session.shoulderWatch().sinceStartEmptied(BLUE), "precondition: the blue parrot hopped off");
    }

    private static void commitFreshRecord(LiveCaptureSession session) {
        session.commitRecordShoulders(session.putShoulderEntries(playerRecord(), null, null));
    }

    private enum SeenAs {
        SAVED,
        PRIME_REFUSED,
        HELD_FRAME,
        BOUND,
        LISTED,
        DROPPED
    }

    private static void see(LiveCaptureSession session, SeenAs term) throws Exception {
        switch (term) {
            case SAVED -> uuids(session, "savedEntities").add(KIWI);
            case PRIME_REFUSED -> uuids(session, "primeRefusedEntities").add(KIWI);
            case HELD_FRAME -> spawn(installPacketCapture(session), 1, KIWI, kiwiChunk());
            case BOUND -> {
                session.applyShoulderTick(PLAYER, LEVEL, BLUE, BLUE,
                        List.of(vanished(kiwiTag(), BLUE, Level.OVERWORLD)), NOTHING_IN_LEVEL);
                assertTrue(session.shoulderWatch().everBound(KIWI), "precondition: Kiwi climbed on this session");
            }
            case LISTED -> uuids(session, "listedParrots").add(KIWI);
            case DROPPED -> installPacketCapture(session).dropped().add(KIWI);
        }
    }

    private static Set<UUID> uuids(LiveCaptureSession session, String name) throws Exception {
        return state(session, name);
    }

    private static CompoundTag parrot(UUID uuid, double x, int variant) {
        CompoundTag tag = EntityFixtures.entityAt("minecraft:parrot", uuid, x, PARROT_Y, PARROT_Z);
        tag.putInt("Variant", variant);
        return tag;
    }

    /** The earlier record stands in chunk (-3, 6), away from both parrots' own positions. */
    private static BlockPos recordBlock() {
        return new BlockPos(-40, 70, 100);
    }

    private static ChunkPos recordChunk() {
        return new ChunkPos(-3, 6);
    }

    private static ListTag recordPosition() {
        CompoundTag scratch = new CompoundTag();
        PlayerTag.setPosition(scratch, recordBlock(), 0.0F, 0.0F);
        return scratch.getListOrEmpty("Pos");
    }

    private static CompoundTag atRecordPosition(CompoundTag entry) {
        CompoundTag released = entry.copy();
        released.put("Pos", recordPosition());
        return released;
    }

    private static CompoundTag priorRecord(ResourceKey<Level> dimension, @Nullable CompoundTag left,
            @Nullable CompoundTag right) {
        CompoundTag player = playerRecord();
        PlayerTag.setDimension(player, dimension);
        PlayerTag.setPosition(player, recordBlock(), 0.0F, 0.0F);
        if (left != null) {
            PlayerTag.setShoulder(player, ShoulderWatch.Side.LEFT, left);
        }
        if (right != null) {
            PlayerTag.setShoulder(player, ShoulderWatch.Side.RIGHT, right);
        }
        return player;
    }

    /** Hand-writing the level.dat here would encode one band's layout and diverge from the read under test. */
    private static void writePriorPlayerTag(LiveCaptureSession session, Path save, CompoundTag player)
            throws Exception {
        LevelDataWriter writer = new LevelDataWriterImpl();
        LevelDataWriter.LevelData built = writer.buildLevelData(registries, WorldOutputConfig.DEFAULTS, null);
        CapturedPlayer captured = new CapturedPlayer(player, BlockPos.ZERO, 0.0F, 0.0F, Level.OVERWORLD,
                GameType.SURVIVAL, Difficulty.NORMAL);
        LevelStorageSource source = LevelStorageSource.createDefault(save.getParent());
        try (LevelStorageSource.LevelStorageAccess access = source.createAccess(save.getFileName().toString())) {
            writer.save(access, built, captured);
        }
        set(session, "levelDatFile", save.resolve("level.dat"));
    }

    private static List<CompoundTag> entitiesIn(@Nullable CompoundTag entityChunk) {
        assertNotNull(entityChunk, "the chunk reached disk");
        List<CompoundTag> entities = new ArrayList<>();
        ListTag list = entityChunk.getListOrEmpty("Entities");
        for (int i = 0; i < list.size(); i++) {
            entities.add(list.getCompoundOrEmpty(i));
        }
        return entities;
    }

    private static Set<UUID> uuidsIn(@Nullable CompoundTag entityChunk) {
        assertNotNull(entityChunk, "the chunk reached disk");
        Set<UUID> uuids = new HashSet<>();
        ListTag entities = entityChunk.getListOrEmpty("Entities");
        for (int i = 0; i < entities.size(); i++) {
            uuids.add(EntityMerge.readUuid(entities.getCompoundOrEmpty(i)));
        }
        return uuids;
    }

    private static EntityPacketCapture installPacketCapture(LiveCaptureSession session) throws Exception {
        Field field = LiveCaptureSession.class.getDeclaredField("packetCapture");
        field.setAccessible(true);
        EntityPacketCapture capture = new EntityPacketCapture(false, new SendRangeEstimator(),
                new SendRangeSampler(System::nanoTime, false), Level.OVERWORLD.identifier().toString(),
                EntityBudget.ofBytes(Long.MAX_VALUE), new PlayerEntityIds(), true, true,
                new HopperLookupImpl(BobbyChunkFilter.INACTIVE));
        field.set(session, capture);
        return capture;
    }

    private static void spawn(EntityPacketCapture capture, int id, UUID uuid, ChunkPos pos) {
        capture.spawn(id, uuid, pos.pack(), new EntityPos(pos.getMinBlockX(), 64.0, pos.getMinBlockZ(), 0f, 0f),
                new ClientboundAddEntityPacket(id, uuid, pos.getMinBlockX(), 64.0, pos.getMinBlockZ(), 0f, 0f,
                        EntityTypes.PARROT, 0, Vec3.ZERO, 0.0));
    }

    private static void captureTerrain(LiveCaptureSession session, ChunkPos pos) throws Exception {
        LongOpenHashSet allCaptured = state(session, "allCaptured");
        allCaptured.add(pos.pack());
    }

    private static void bufferEntity(LiveCaptureSession session, UUID uuid, ChunkPos pos, CompoundTag tag)
            throws Exception {
        EntityBuffer buffer = state(session, "entityBuffer");
        buffer.accumulate(uuid, pos, tag);
    }

    private static WorldPaths paths(Path save) {
        return new VersionAdapterImpl().worldPaths(save);
    }

    private static AsyncSaveWriter saveWriter(WorldPaths paths) {
        return new AsyncSaveWriter(
                dimension -> new SimpleRegionStorage(paths.regionStorageInfo(dimension),
                        paths.regionDirectory(dimension), DataFixers.getDataFixer(), false, DataFixTypes.CHUNK),
                dimension -> new SimpleRegionStorage(paths.entitiesStorageInfo(dimension),
                        paths.entitiesDirectory(dimension), DataFixers.getDataFixer(), false,
                        DataFixTypes.ENTITY_CHUNK),
                () -> {},
                () -> {},
                (chunksFailed, entityChunksFailed) -> {},
                () -> null,
                () -> {},
                new SaveProgress());
    }

    private static @Nullable CompoundTag entityChunk(WorldPaths paths, ResourceKey<Level> dimension, ChunkPos pos)
            throws Exception {
        try (SimpleRegionStorage storage = new SimpleRegionStorage(paths.entitiesStorageInfo(dimension),
                paths.entitiesDirectory(dimension), DataFixers.getDataFixer(), false,
                DataFixTypes.ENTITY_CHUNK)) {
            Optional<CompoundTag> read = storage.read(pos).join();
            return read.orElse(null);
        }
    }

    private static int losses(LiveCaptureSession session, String field) throws Exception {
        Field counter = LiveCaptureSession.class.getDeclaredField(field);
        counter.setAccessible(true);
        return counter.getInt(session);
    }

    private static void set(LiveCaptureSession session, String name, Object value) throws Exception {
        Field field = LiveCaptureSession.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(session, value);
    }

    @SuppressWarnings("unchecked")
    private static <T> T state(LiveCaptureSession session, String name) throws Exception {
        Field field = LiveCaptureSession.class.getDeclaredField(name);
        field.setAccessible(true);
        return (T) field.get(session);
    }

    private static class DelegatingAdapter implements VersionAdapter {
        private final VersionAdapterImpl real = new VersionAdapterImpl();

        @Override
        public ChunkCodec chunkCodec() {
            return real.chunkCodec();
        }

        @Override
        public EntitySink entitySink() {
            return real.entitySink();
        }

        @Override
        public ContainerSink containerSink() {
            return real.containerSink();
        }

        @Override
        public LecternSink lecternSink() {
            return real.lecternSink();
        }

        @Override
        public PlayerSink playerSink() {
            return real.playerSink();
        }

        @Override
        public MapSink mapSink() {
            return real.mapSink();
        }

        @Override
        public LevelDataWriter levelDataWriter() {
            return real.levelDataWriter();
        }

        @Override
        public WorldPaths worldPaths(Path saveRoot) {
            return real.worldPaths(saveRoot);
        }
    }

    private static final class RefusingEntitySinkAdapter extends DelegatingAdapter {
        private final EntitySink refusing = new StubEntitySink() {
            @Override
            public @Nullable CompoundTag encodeChunk(List<CompoundTag> entityTags, ChunkPos pos) {
                return null;
            }
        };

        @Override
        public EntitySink entitySink() {
            return refusing;
        }
    }

    private static final class ThrowingOnceEntitySinkAdapter extends DelegatingAdapter {
        private final EntitySink throwingOnce = new StubEntitySink() {
            private final EntitySink real = new EntitySinkImpl();
            private boolean thrown;

            @Override
            public @Nullable CompoundTag encodeChunk(List<CompoundTag> entityTags, ChunkPos pos) {
                if (!thrown) {
                    thrown = true;
                    throw new IllegalStateException("a band entity envelope blew up");
                }
                return real.encodeChunk(entityTags, pos);
            }
        };

        @Override
        public EntitySink entitySink() {
            return throwingOnce;
        }
    }

    private abstract static class StubEntitySink implements EntitySink {
        @Override
        public @Nullable CompoundTag encodeChunk(List<Entity> entities, ChunkPos pos,
                RegistryAccess entityRegistries, boolean forceMobPersistence, @Nullable PlayerIds playerIds) {
            throw new AssertionError("the fallback encodes an already-serialized tag, never a live entity");
        }

        @Override
        public @Nullable CompoundTag captureRootVehicle(Entity vehicle,
                RegistryAccess vehicleRegistries, boolean forceMobPersistence, @Nullable PlayerIds playerIds) {
            throw new AssertionError("the fallback captures no live mount");
        }

        @Override
        public @Nullable CompoundTag encodeShoulderParrot(Entity parrot, RegistryAccess parrotRegistries,
                @Nullable PlayerIds playerIds) {
            throw new AssertionError("the fallback writes the tag encoded at the vanish");
        }
    }
}
