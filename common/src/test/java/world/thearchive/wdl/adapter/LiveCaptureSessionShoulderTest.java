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
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import world.thearchive.wdl.adapter.impl.EntitySinkImpl;
import world.thearchive.wdl.adapter.impl.VersionAdapterImpl;
import world.thearchive.wdl.compat.bobby.BobbyChunkFilter;
import world.thearchive.wdl.core.CoveredChunkIndex;
import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.SaveProgress;
import world.thearchive.wdl.core.SavedChunkIndex;
import world.thearchive.wdl.core.SendRangeEstimator;
import world.thearchive.wdl.core.SendRangeSampler;
import world.thearchive.wdl.core.WdlConfig;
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
     * activation slots; a test that needs the packet capture installs one by hand.
     */
    private static LiveCaptureSession session(VersionAdapter adapter, Path configDirectory,
            @Nullable PlayerIds playerIds) {
        Properties properties = new Properties();
        properties.setProperty("captureEntities", "false");
        properties.setProperty("captureContainers", "false");
        WdlConfig config = WdlConfig.parse(properties);
        assertFalse(config.captureEntities(), "the fixture must not publish an entity capture");
        assertFalse(config.captureContainers(), "the fixture must not publish an interaction capture");
        return new LiveCaptureSession(adapter, new HeadlessPlatformBridge(configDirectory), config, null,
                Level.OVERWORLD, Level.OVERWORLD, registries, new DownloadTarget("headless", null, DownloadMode.NEW),
                new SavedChunkIndex(), new CoveredChunkIndex(), new SendRangeEstimator(), false, false,
                BobbyChunkFilter.INACTIVE, () -> {}, playerIds);
    }

    private static LiveCaptureSession session(Path configDirectory) {
        return session(new VersionAdapterImpl(), configDirectory, null);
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

    private static WorldPaths writeFallbacks(LiveCaptureSession session, Path temporary) throws Exception {
        WorldPaths paths = paths(temporary.resolve("save"));
        AsyncSaveWriter writer = saveWriter(paths);
        session.writeShoulderFallbacks(writer);
        assertFalse(writer.finish().get(30, TimeUnit.SECONDS).failed(), "the fallback must not fail the save");
        return paths;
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
                new SendRangeSampler(System::nanoTime, false), Level.OVERWORLD.identifier().toString());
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
