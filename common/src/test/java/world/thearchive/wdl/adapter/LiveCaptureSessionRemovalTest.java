// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.ints.IntSets;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.monster.EntityZombie;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.Packet;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.datasync.DataParameter;
import net.minecraft.network.datasync.DataSerializers;
import net.minecraft.network.datasync.EntityDataManager;
import net.minecraft.network.play.server.SPacketCollectItem;
import net.minecraft.network.play.server.SPacketDestroyEntities;
import net.minecraft.network.play.server.SPacketEntityMetadata;
import net.minecraft.network.play.server.SPacketSpawnExperienceOrb;
import net.minecraft.network.play.server.SPacketSpawnMob;
import net.minecraft.network.play.server.SPacketSpawnObject;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.DimensionType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import world.thearchive.wdl.adapter.impl.VersionAdapterImpl;
import world.thearchive.wdl.compat.bobby.BobbyChunkFilter;
import world.thearchive.wdl.core.CoveredChunkIndex;
import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.EntityBudget;
import world.thearchive.wdl.core.PlayerEntityIds;
import world.thearchive.wdl.core.SavedChunkIndex;
import world.thearchive.wdl.core.SendRangeEstimator;
import world.thearchive.wdl.core.SendRangeSampler;
import world.thearchive.wdl.core.WdlConfig;
import world.thearchive.wdl.core.report.DownloadCountsBuilder;
import world.thearchive.wdl.platform.PlatformBridge;
import world.thearchive.wdl.testsupport.HeadlessPlatformBridge;
import world.thearchive.wdl.testsupport.LogCapture;
import world.thearchive.wdl.testsupport.TestRegistries;

class LiveCaptureSessionRemovalTest {
    private static final UUID FIRST = UUID.fromString("5d2a7c41-9e03-4b6f-8a15-c7e0b93d2f68");
    private static final UUID SECOND = UUID.fromString("a81f3e60-24c9-4d7b-b0e2-6f5c18d94a37");
    private static final UUID THIRD = UUID.fromString("3e9b0d72-c614-4a58-9f2d-07a6e5b1c843");
    private static final String SESSION_LOGGER = LiveCaptureSession.class.getName();
    private static final int DOWNLOADER = 100;
    private static final int OTHER_PLAYER = 101;

    // Not the game's own health data id, so production code that hard-coded that id would find no health here.
    private static final int HEALTH = 40;
    private static final byte END_EVENT = 3;
    private static final byte BURST_EVENT = 17;

    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.bootstrap();
    }

    @Test
    void aKilledMobIsGoneAfterThePoll(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        EntityPacketCapture capture = installPacketCapture(session, new PlayerEntityIds());
        kill(capture, 1, FIRST);

        session.pollRemovals();

        assertFalse(capture.tracks(1), "the poll judged the death and took the record out");
        assertTrue(session.isDropped(FIRST), "and the session remembers the mob as dropped");
    }

    @Test
    void settlingSwitchesTheHandlerOffAndPolls(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        EntityPacketCapture capture = installPacketCapture(session, new PlayerEntityIds());
        try {
            EntityPacketCapture.activate(capture);
            kill(capture, 1, FIRST);

            session.settleEndedEntities();

            assertNull(EntityPacketCapture.active(), "no packet reaches the capture once the finish has begun");
            assertFalse(capture.tracks(1), "and the removals queued before that were judged");
        } finally {
            deactivateWhateverIsActive();
        }
    }

    @Test
    void aSessionWithoutEntityCapturePollsNothing(@TempDir Path temporary) {
        LiveCaptureSession session = session(temporary);

        assertDoesNotThrow(session::pollRemovals);
        assertFalse(session.isDropped(FIRST), "a session with no capture has dropped nothing");
    }

    @Test
    void aDroppedEntityIsNotRetriedFromTheLevel(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        EntityPacketCapture capture = installPacketCapture(session, new PlayerEntityIds());
        // The level-free fixture throws out of level(), the retry's first read, and counts that as an encode failure.
        Set<UUID> refused = state(session, "primeRefusedEntities");
        refused.add(FIRST);
        refused.add(SECOND);
        capture.dropped().add(FIRST);

        session.retryRefusedPrimes();

        assertEquals(1, losses(session, "primeEncodeFailures"),
                "only the entity still standing was looked up in the level; the dropped one was skipped before it");
    }

    @Test
    void aDroppedVillagersTradesAreDiscardedAndNotCountedLost(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        EntityPacketCapture capture = installPacketCapture(session, new PlayerEntityIds());
        Map<UUID, NBTTagCompound> stash = state(session, "merchantStash");
        DownloadCountsBuilder counts = state(session, "reportCounts");
        stash.put(FIRST, new NBTTagCompound());
        counts.addContainer("m:" + FIRST);
        stash.put(SECOND, new NBTTagCompound());
        counts.addContainer("m:" + SECOND);
        stash.put(THIRD, new NBTTagCompound());
        Map<UUID, NBTTagCompound> folded = state(session, "foldedMerchants");
        folded.put(THIRD, new NBTTagCompound());
        counts.addContainer("m:" + THIRD);
        capture.dropped().add(FIRST);
        capture.dropped().add(THIRD);

        session.countOrphanedMerchantTrades();

        assertEquals(1, losses(session, "villagerTradesLost"), "the villager that died took its trades with it");
        assertEquals(ImmutableSet.of(SECOND), stash.keySet(),
                "so only the villager still standing keeps its stash entry");
        assertEquals(2, counts.containerCount(),
                "and the report counts the standing villager and the dead one whose trades a flush folded into its "
                        + "saved copy, and no longer the dead one whose trades were discarded");
    }

    @Test
    void aDroppedChestedAnimalsContentsAreDiscardedAndNotCountedLost(@TempDir Path temporary) throws Exception {
        assertDroppedContentsDiscarded(session(temporary), "a:");
        assertDroppedContentsDiscarded(session(temporary), "v:");
    }

    private static void assertDroppedContentsDiscarded(LiveCaptureSession session, String countedAs)
            throws Exception {
        EntityPacketCapture capture = installPacketCapture(session, new PlayerEntityIds());
        Map<UUID, NBTTagCompound> stash = state(session, "entityContainerStash");
        DownloadCountsBuilder counts = state(session, "reportCounts");
        stash.put(FIRST, new NBTTagCompound());
        counts.addContainer(countedAs + FIRST);
        stash.put(SECOND, new NBTTagCompound());
        counts.addContainer(countedAs + SECOND);
        stash.put(THIRD, new NBTTagCompound());
        Map<UUID, NBTTagCompound> folded = state(session, "foldedContainerVehicles");
        folded.put(THIRD, new NBTTagCompound());
        counts.addContainer(countedAs + THIRD);
        capture.dropped().add(FIRST);
        capture.dropped().add(THIRD);

        session.countOrphanedContainerVehicles();

        assertEquals(1, losses(session, "containerVehiclesLost"), "the animal that died took its chest with it");
        assertEquals(ImmutableSet.of(SECOND), stash.keySet(),
                "so only the animal still standing keeps its stash entry");
        assertEquals(2, counts.containerCount(),
                "and the report counts the standing animal and the dead one whose chest a flush folded into its "
                        + "saved copy, and no longer the dead one whose chest was discarded, counted under "
                        + countedAs);
    }

    @Test
    void aTickPollsBeforeItReadsTheClient(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        EntityPacketCapture capture = installPacketCapture(session, new PlayerEntityIds());
        kill(capture, 1, FIRST);

        // Headless there is no client, so the tick throws at its first read of it.
        assertThrows(NullPointerException.class, session::captureTick);

        assertFalse(capture.tracks(1), "the poll ran, and ran ahead of everything that reads the client");
    }

    @Test
    void aConstructorThatThrowsLeavesNoHandlerOn(@TempDir Path temporary) {
        Properties properties = new Properties();
        properties.setProperty("captureEntities", "true");
        properties.setProperty("captureContainers", "true");
        WdlConfig config = WdlConfig.parse(properties);
        assertTrue(config.captureEntities(), "the fixture must build a packet capture");
        assertTrue(config.captureContainers(), "the fixture must reach the container sink");
        try {
            assertThrows(IllegalStateException.class,
                    () -> new LiveCaptureSession(new ThrowingContainerSinkAdapter(),
                            new HeadlessPlatformBridge(temporary), config, null, DimensionType.OVERWORLD,
                            DimensionType.OVERWORLD, new DownloadTarget("headless", null, DownloadMode.NEW),
                            new SavedChunkIndex(), new CoveredChunkIndex(), new SendRangeEstimator(), false, false,
                            BobbyChunkFilter.INACTIVE, () -> {}, null, new PlayerEntityIds()));

            assertNull(EntityPacketCapture.active(),
                    "a session that was never built must leave no handler filling its queue");
        } finally {
            deactivateWhateverIsActive();
        }
    }

    @Test
    void theFinishLineCountsWhatTheRulesLeftOut(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        EntityPacketCapture capture = installPacketCapture(session, new PlayerEntityIds());
        kill(capture, 1, FIRST);
        kill(capture, 2, SECOND);
        spawn(capture, 3, THIRD, 76);
        capture.onEntityEvent(3, BURST_EVENT);
        capture.onRemoval(new SPacketDestroyEntities(3), HEALTH);
        session.pollRemovals();

        try (LogCapture captured = LogCapture.attach(SESSION_LOGGER)) {
            session.reportEntityReconciliation();

            String entityLine = line(captured, "entity capture:");
            assertTrue(entityLine.contains("2 killed"), entityLine);
            assertTrue(entityLine.contains("1 ended projectiles"), entityLine);
            assertTrue(entityLine.contains("; 0 not written as a root"),
                    "the three the rules dropped are accounted for, not churn: " + entityLine);
            String rulesLine = line(captured, "entity removal rules:");
            assertTrue(rulesLine.contains("6 stream events"),
                    "three spawns and three removals were polled: " + rulesLine);
        }
    }

    @Test
    void aPickedUpItemIsLeftOutAndNotWrittenBack(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        EntityPacketCapture capture = installPacketCapture(session, downloaderOnly());
        pickUp(capture, 1, FIRST, DOWNLOADER);

        session.pollRemovals();

        assertTrue(session.isDropped(FIRST), "the item the downloader took is left out of the save");
        try (LogCapture captured = LogCapture.attach(SESSION_LOGGER)) {
            session.reportEntityReconciliation();

            String entityLine = line(captured, "entity capture:");
            assertTrue(entityLine.contains("+ 1 picked up +"), entityLine);
            assertTrue(entityLine.contains("+ 0 picked up late;"), entityLine);
            assertTrue(entityLine.contains("; 0 not written as a root"),
                    "the picked up item is accounted for, not churn: " + entityLine);
        }
    }

    @Test
    void aPickedUpOrbIsDroppedForTheClientsOwnOrb(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        EntityPacketCapture capture = installPacketCapture(session, downloaderOnly());
        capture.accept(experienceOrb(7), IntSets.EMPTY_SET);
        capture.accept(new SPacketCollectItem(7, DOWNLOADER), IntSets.EMPTY_SET);
        capture.onRemoval(new SPacketDestroyEntities(7), HEALTH);

        session.pollRemovals();

        EntityXPOrb orb = clientOrb(7);
        assertTrue(session.isDropped(orb), "the orb the downloader took is left out of the save");
        assertFalse(session.isDropped(orb.getUniqueID()),
                "the client gives its own orb a UUID of its own, not the one the capture made from its id");
        assertFalse(session.isDropped(clientOrb(8)), "an orb with another id is not the one taken");
    }

    @Test
    void anEntityThatIsNoOrbIsDroppedByItsOwnUuid(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        EntityPacketCapture capture = installPacketCapture(session, downloaderOnly());
        pickUp(capture, 1, FIRST, DOWNLOADER);

        session.pollRemovals();

        EntityItem item = new EntityItem(null);
        item.setEntityId(1);
        item.setUniqueId(FIRST);
        assertTrue(session.isDropped(item), "an item is looked up by the UUID the server gave it");
    }

    @Test
    void aPickupDuringReplayPlaybackIsKept(@TempDir Path temporary) throws Exception {
        try {
            LiveCaptureSession playback = entitySession(new ReplayPlaybackBridge(temporary, true), downloaderOnly());
            EntityPacketCapture playbackCapture = state(playback, "packetCapture");
            pickUp(playbackCapture, 1, FIRST, DOWNLOADER);
            playback.pollRemovals();

            assertTrue(playbackCapture.tracks(1), "during playback the taken item stays in the store");
            assertFalse(playback.isDropped(FIRST), "so it is saved");
            String playbackLine = finishLine(playback);
            assertTrue(playbackLine.contains("+ 0 picked up +"), playbackLine);
            deactivateWhateverIsActive();

            LiveCaptureSession live = entitySession(new ReplayPlaybackBridge(temporary, false), downloaderOnly());
            EntityPacketCapture liveCapture = state(live, "packetCapture");
            pickUp(liveCapture, 1, FIRST, DOWNLOADER);
            live.pollRemovals();

            assertFalse(liveCapture.tracks(1), "outside playback the same steps take the item out of the store");
            assertTrue(live.isDropped(FIRST), "and leave it out of the save");
            String liveLine = finishLine(live);
            assertTrue(liveLine.contains("+ 1 picked up +"), liveLine);
        } finally {
            deactivateWhateverIsActive();
        }
    }

    @Test
    void aPlayerInViewAtTheStartCollects(@TempDir Path temporary) throws Exception {
        PlayerEntityIds players = downloaderOnly();
        players.add(OTHER_PLAYER);
        try {
            LiveCaptureSession session = entitySession(new HeadlessPlatformBridge(temporary), players);
            EntityPacketCapture capture = state(session, "packetCapture");
            pickUp(capture, 1, FIRST, OTHER_PLAYER);

            session.pollRemovals();

            assertTrue(session.isDropped(FIRST),
                    "the other player was in view when the download started, so their take leaves the item out");
        } finally {
            deactivateWhateverIsActive();
        }
    }

    private static String finishLine(LiveCaptureSession session) {
        try (LogCapture captured = LogCapture.attach(SESSION_LOGGER)) {
            session.reportEntityReconciliation();
            return line(captured, "entity capture:");
        }
    }

    private static void pickUp(EntityPacketCapture capture, int id, UUID uuid, int collector) {
        spawn(capture, id, uuid, 2);
        capture.accept(new SPacketCollectItem(id, collector), IntSets.EMPTY_SET);
        capture.onRemoval(new SPacketDestroyEntities(id), HEALTH);
    }

    private static SPacketSpawnExperienceOrb experienceOrb(int id) {
        PacketBuffer buffer = new PacketBuffer(Unpooled.buffer());
        buffer.writeVarInt(id);
        buffer.writeDouble(0.0);
        buffer.writeDouble(64.0);
        buffer.writeDouble(0.0);
        buffer.writeShort(7);
        return decoded(new SPacketSpawnExperienceOrb(), buffer);
    }

    private static EntityXPOrb clientOrb(int id) {
        EntityXPOrb orb = new EntityXPOrb(null);
        orb.setEntityId(id);
        return orb;
    }

    private static PlayerEntityIds downloaderOnly() {
        PlayerEntityIds players = new PlayerEntityIds();
        players.login(DOWNLOADER);
        return players;
    }

    private static String line(LogCapture captured, String prefix) {
        for (int i = 0; i < captured.count(); i++) {
            if (captured.rendered(i).startsWith(prefix)) {
                return captured.rendered(i);
            }
        }
        throw new AssertionError("no line starts with " + prefix);
    }

    private static void kill(EntityPacketCapture capture, int id, UUID uuid) {
        PacketBuffer spawn = new PacketBuffer(Unpooled.buffer());
        spawn.writeVarInt(id);
        spawn.writeUniqueId(uuid);
        spawn.writeByte(mobType(EntityZombie.class));
        spawn.writeDouble(0.0);
        spawn.writeDouble(64.0);
        spawn.writeDouble(0.0);
        spawn.writeByte(0);
        spawn.writeByte(0);
        spawn.writeByte(0);
        spawn.writeShort(0);
        spawn.writeShort(0);
        spawn.writeShort(0);
        spawn.writeByte(255);
        capture.spawn(id, uuid, ChunkPos.asLong(0, 0), new EntityPos(0.0, 64.0, 0.0, 0f, 0f),
                decoded(new SPacketSpawnMob(), spawn));
        PacketBuffer data = new PacketBuffer(Unpooled.buffer());
        data.writeVarInt(id);
        try {
            EntityDataManager.writeEntries(ImmutableList.of(new EntityDataManager.DataEntry<>(
                    new DataParameter<>(HEALTH, DataSerializers.FLOAT), 0.0f)), data);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        capture.accept(decoded(new SPacketEntityMetadata(), data), IntSets.EMPTY_SET);
        capture.onEntityEvent(id, END_EVENT);
        capture.onRemoval(new SPacketDestroyEntities(id), HEALTH);
    }

    private static void spawn(EntityPacketCapture capture, int id, UUID uuid, int objectType) {
        PacketBuffer spawn = new PacketBuffer(Unpooled.buffer());
        spawn.writeVarInt(id);
        spawn.writeUniqueId(uuid);
        spawn.writeByte(objectType);
        spawn.writeDouble(0.0);
        spawn.writeDouble(64.0);
        spawn.writeDouble(0.0);
        spawn.writeByte(0);
        spawn.writeByte(0);
        spawn.writeInt(0);
        spawn.writeShort(0);
        spawn.writeShort(0);
        spawn.writeShort(0);
        capture.spawn(id, uuid, ChunkPos.asLong(0, 0), new EntityPos(0.0, 64.0, 0.0, 0f, 0f),
                decoded(new SPacketSpawnObject(), spawn));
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

    private static void deactivateWhateverIsActive() {
        EntityPacketCapture leaked = EntityPacketCapture.active();
        if (leaked != null) {
            EntityPacketCapture.deactivate(leaked);
        }
    }

    /**
     * Entity and container capture are off so the constructor publishes no process-wide capture into the static
     * activation slots; a test that needs a capture installs one.
     */
    private static LiveCaptureSession session(Path configDirectory) {
        Properties properties = new Properties();
        properties.setProperty("captureEntities", "false");
        properties.setProperty("captureContainers", "false");
        WdlConfig config = WdlConfig.parse(properties);
        assertFalse(config.captureEntities(), "the fixture must not publish an entity capture");
        assertFalse(config.captureContainers(), "the fixture must not publish an interaction capture");
        return new LiveCaptureSession(new VersionAdapterImpl(), new HeadlessPlatformBridge(configDirectory), config,
                null, DimensionType.OVERWORLD, DimensionType.OVERWORLD,
                new DownloadTarget("headless", null, DownloadMode.NEW), new SavedChunkIndex(),
                new CoveredChunkIndex(), new SendRangeEstimator(), false, false, BobbyChunkFilter.INACTIVE, () -> {},
                null, new PlayerEntityIds());
    }

    /** Builds a session that publishes its own packet capture as the active one; the caller must switch it off. */
    private static LiveCaptureSession entitySession(PlatformBridge bridge, PlayerEntityIds players) {
        Properties properties = new Properties();
        properties.setProperty("captureEntities", "true");
        properties.setProperty("captureContainers", "false");
        WdlConfig config = WdlConfig.parse(properties);
        assertTrue(config.captureEntities(), "the fixture must build a packet capture");
        assertFalse(config.captureContainers(), "the fixture must not publish an interaction capture");
        return new LiveCaptureSession(new VersionAdapterImpl(), bridge, config, null, DimensionType.OVERWORLD,
                DimensionType.OVERWORLD, new DownloadTarget("headless", null, DownloadMode.NEW),
                new SavedChunkIndex(), new CoveredChunkIndex(), new SendRangeEstimator(), false, false,
                BobbyChunkFilter.INACTIVE, () -> {}, null, players);
    }

    private static EntityPacketCapture installPacketCapture(LiveCaptureSession session, PlayerEntityIds players)
            throws Exception {
        Field field = LiveCaptureSession.class.getDeclaredField("packetCapture");
        field.setAccessible(true);
        EntityPacketCapture capture = new EntityPacketCapture(false, new SendRangeEstimator(),
                new SendRangeSampler(System::nanoTime, false),
                DimensionType.OVERWORLD.getName(),
                EntityBudget.ofBytes(Long.MAX_VALUE), players, true);
        field.set(session, capture);
        return capture;
    }

    private static int losses(LiveCaptureSession session, String field) throws Exception {
        Field counter = LiveCaptureSession.class.getDeclaredField(field);
        counter.setAccessible(true);
        return counter.getInt(session);
    }

    @SuppressWarnings("unchecked")
    private static <T> T state(LiveCaptureSession session, String name) throws Exception {
        Field field = LiveCaptureSession.class.getDeclaredField(name);
        field.setAccessible(true);
        return (T) field.get(session);
    }

    private static final class ReplayPlaybackBridge extends HeadlessPlatformBridge {
        private final boolean replayPlayback;

        ReplayPlaybackBridge(Path configDirectory, boolean replayPlayback) {
            super(configDirectory);
            this.replayPlayback = replayPlayback;
        }

        @Override
        public boolean isReplayPlayback() {
            return replayPlayback;
        }
    }

    private static final class ThrowingContainerSinkAdapter implements VersionAdapter {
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
            throw new IllegalStateException("the container sink failed while the session was being built");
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
}
