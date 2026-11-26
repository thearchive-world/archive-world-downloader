// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.ints.IntSets;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.monster.EntityZombie;
import net.minecraft.network.Packet;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.datasync.DataParameter;
import net.minecraft.network.datasync.DataSerializers;
import net.minecraft.network.datasync.EntityDataManager;
import net.minecraft.network.play.server.SPacketDestroyEntities;
import net.minecraft.network.play.server.SPacketEntityMetadata;
import net.minecraft.network.play.server.SPacketSpawnMob;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.DimensionType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import world.thearchive.wdl.adapter.impl.HopperLookupImpl;
import world.thearchive.wdl.adapter.impl.MobDataIds;
import world.thearchive.wdl.adapter.impl.VersionAdapterImpl;
import world.thearchive.wdl.compat.bobby.BobbyChunkFilter;
import world.thearchive.wdl.core.ChatCopy;
import world.thearchive.wdl.core.CoveredChunkIndex;
import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.EntityBudget;
import world.thearchive.wdl.core.PlayerEntityIds;
import world.thearchive.wdl.core.SavedChunkIndex;
import world.thearchive.wdl.core.SendRangeEstimator;
import world.thearchive.wdl.core.SendRangeSampler;
import world.thearchive.wdl.core.WdlConfig;
import world.thearchive.wdl.testsupport.HeadlessPlatformBridge;
import world.thearchive.wdl.testsupport.LogCapture;
import world.thearchive.wdl.testsupport.RecordingPlatformBridge;
import world.thearchive.wdl.testsupport.TestRegistries;

class LiveCaptureSessionStoreTest {
    private static final UUID FIRST = UUID.fromString("5d2a7c41-9e03-4b6f-8a15-c7e0b93d2f68");
    private static final UUID SECOND = UUID.fromString("a81f3e60-24c9-4d7b-b0e2-6f5c18d94a37");
    private static final UUID THIRD = UUID.fromString("3e9b0d72-c614-4a58-9f2d-07a6e5b1c843");
    private static final String SESSION_LOGGER = LiveCaptureSession.class.getName();

    // Not the game's own health data id, so production code that hard-coded that id would find no health here.
    private static final int HEALTH = 40;
    private static final MobDataIds MOB_DATA_IDS = new MobDataIds(50, 51, 52, 53);
    private static final byte END_EVENT = 3;

    // One held record weighs this much, so the first new id is recorded and the second is skipped.
    private static final long ONE_RECORD_BUDGET = 1_024L;

    private static final long ONE_SECOND = 1_000_000_000L;
    private static final long FIVE_MINUTES = 300L * ONE_SECOND;
    private static final long TEN_MINUTES = 600L * ONE_SECOND;

    // The fixture's entities stand in chunk (0, 0); a keep-hot window centered this far away leaves it outside.
    private static final int FAR_AWAY = 100;
    private static final int KEEP_HOT_RADIUS = 2;

    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.bootstrap();
    }

    @Test
    void aSkipSendsTheNoticeOnce(@TempDir Path temporary) throws Exception {
        RecordingPlatformBridge bridge = new RecordingPlatformBridge(temporary);
        LiveCaptureSession session = session(bridge, true);
        EntityPacketCapture capture = installPacketCapture(session, EntityBudget.ofBytes(ONE_RECORD_BUDGET));
        skip(capture);

        session.noteSkippedEntities(0L);
        session.noteSkippedEntities(ONE_SECOND);

        assertEquals(1, bridge.sent().size(), "one skip is told once, not on every tick after it");
        ChatCopy line = bridge.sent().get(0);
        assertEquals("wdl.chat.entities_skipped", line.translationKey());
        assertEquals("1", line.arguments().get(0).text(), "the notice carries the skip count");
    }

    @Test
    void theNoticeRepeatsOnlyAfterFiveMinutesAndTheHigherCount(@TempDir Path temporary) throws Exception {
        RecordingPlatformBridge bridge = new RecordingPlatformBridge(temporary);
        LiveCaptureSession session = session(bridge, true);
        EntityPacketCapture capture = installPacketCapture(session, EntityBudget.ofBytes(ONE_RECORD_BUDGET));
        skip(capture);

        session.noteSkippedEntities(0L);
        assertEquals(1, bridge.sent().size(), "the first skip is told at once");
        spawn(capture, 3, THIRD);
        session.noteSkippedEntities(FIVE_MINUTES - 1L);
        assertEquals(1, bridge.sent().size(), "a new skip waits until five minutes have passed");
        session.noteSkippedEntities(FIVE_MINUTES);
        assertEquals(2, bridge.sent().size(), "the notice comes again once five minutes have passed");
        session.noteSkippedEntities(TEN_MINUTES);
        assertEquals(2, bridge.sent().size(), "no third notice comes without a new skip");

        assertEquals("1", bridge.sent().get(0).arguments().get(0).text());
        assertEquals("2", bridge.sent().get(1).arguments().get(0).text(),
                "the second notice carries the count it was sent at, and no third comes without a new skip");
    }

    @Test
    void theNoticeIsSentWithChatMessagesOff(@TempDir Path temporary) throws Exception {
        RecordingPlatformBridge bridge = new RecordingPlatformBridge(temporary);
        LiveCaptureSession session = session(bridge, false);
        EntityPacketCapture capture = installPacketCapture(session, EntityBudget.ofBytes(ONE_RECORD_BUDGET));
        skip(capture);

        session.noteSkippedEntities(0L);

        assertEquals(1, bridge.sent().size(), "a loss as it happens is told whatever the chat setting");
    }

    @Test
    void noSkipSendsNothing(@TempDir Path temporary) throws Exception {
        RecordingPlatformBridge bridge = new RecordingPlatformBridge(temporary);
        LiveCaptureSession session = session(bridge, true);
        EntityPacketCapture capture = installPacketCapture(session, EntityBudget.ofBytes(ONE_RECORD_BUDGET));
        spawn(capture, 1, FIRST);

        session.noteSkippedEntities(0L);
        session.noteSkippedEntities(TEN_MINUTES);

        assertTrue(bridge.sent().isEmpty(), "nothing was skipped, so there is nothing to tell");
    }

    @Test
    void aSkipMakesTheDownloadIncompleteWithItsOwnAxis(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(new RecordingPlatformBridge(temporary), true);
        EntityPacketCapture capture = installPacketCapture(session, EntityBudget.ofBytes(ONE_RECORD_BUDGET));
        skip(capture);

        session.reportEntityReconciliation();

        assertEquals(ImmutableMap.of("skipped_entities", 1), countedLosses(session),
                "the report file names the skip on its own axis, and only there");
        assertTrue(session.isPartialSave(0, 0), "so the download is reported incomplete");
    }

    @Test
    void aSkipCountPastIntRangeIsCappedInTheLossAxis(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(new RecordingPlatformBridge(temporary), true);
        EntityPacketCapture capture = installPacketCapture(session, EntityBudget.ofBytes(ONE_RECORD_BUDGET));
        Field skipped = EntityPacketAccumulator.class.getDeclaredField("entitiesSkipped");
        skipped.setAccessible(true);
        skipped.setLong(capture, 3_000_000_000L);
        field("structuralEntitiesLost").setInt(session, 1);

        session.reportEntityReconciliation();

        assertEquals(Integer.MAX_VALUE, countedLosses(session).get("skipped_entities"),
                "the axis holds an int, so a count past its range is capped rather than wrapped");
        assertTrue(session.isPartialSave(0, 0),
                "and the capped axis summed with another does not wrap negative into a clean verdict");
    }

    @Test
    void theCaptureLineCountsSkipsAsLostNotAsChurn(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(new RecordingPlatformBridge(temporary), true);
        EntityPacketCapture capture = installPacketCapture(session, EntityBudget.ofBytes(ONE_RECORD_BUDGET));
        skip(capture);

        try (LogCapture captured = LogCapture.attach(SESSION_LOGGER)) {
            session.reportEntityReconciliation();

            String entityLine = line(captured, "entity capture:");
            assertTrue(entityLine.endsWith("; 1 skipped at the entity memory budget (lost)"), entityLine);
            assertTrue(entityLine.contains("; 1 not written as a root"),
                    "two spawns arrived and the skipped one is accounted, so the churn is the one held record, as "
                            + "it would be had the second never come: " + entityLine);
        }
    }

    @Test
    void theStoreLineReportsThePeakAndTheReplacedCopies(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(new RecordingPlatformBridge(temporary), true);
        EntityPacketCapture capture = installPacketCapture(session, EntityBudget.ofBytes(Long.MAX_VALUE));
        spawn(capture, 7, FIRST);
        capture.kept(7, capture.spawnCount());
        spawn(capture, 7, FIRST);
        capture.kept(7, capture.spawnCount());

        try (LogCapture captured = LogCapture.attach(SESSION_LOGGER)) {
            session.reportEntityReconciliation();

            String storeLine = line(captured, "entity store:");
            assertTrue(storeLine.startsWith("entity store: peak 1 copies, 1 replaced by a newer record; "),
                    "the second keep of the id replaced the first copy, so the store never held two: " + storeLine);
        }
    }

    @Test
    void thePileLineComesEveryTenMinutes(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(new RecordingPlatformBridge(temporary), true);
        installPacketCapture(session, EntityBudget.ofBytes(Long.MAX_VALUE));

        try (LogCapture captured = LogCapture.attach(SESSION_LOGGER)) {
            session.logEntityPiles(0L);
            session.logEntityPiles(TEN_MINUTES - 1L);
            session.logEntityPiles(TEN_MINUTES);

            List<String> pileLines = lines(captured, "entity piles:");
            assertEquals(1, pileLines.size(), "the first call starts the clock, and one line comes ten minutes on");
            assertTrue(pileLines.get(0).startsWith("entity piles: 0 held in view, 0 stored, 0 MB estimated of a "),
                    pileLines.get(0));
        }
    }

    @Test
    void aFinishedEntityIsDrainedWhenItsChunkLeavesKeepHot(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(new RecordingPlatformBridge(temporary), true);
        EntityPacketCapture capture = installPacketCapture(session, EntityBudget.ofBytes(Long.MAX_VALUE));
        captureTerrain(session, new ChunkPos(0, 0));
        spawn(capture, 1, FIRST);
        capture.kept(1, capture.spawnCount());
        assertEquals(1, capture.storedCount(), "precondition: the finished zombie moved to the store");

        session.promotePacketEntities(LiveCaptureSession.PromotePass.KEEP_HOT, 0, 0, KEEP_HOT_RADIUS);
        assertTrue(capture.tracks(1), "a chunk inside the window keeps its stored copy");

        session.promotePacketEntities(LiveCaptureSession.PromotePass.KEEP_HOT, FAR_AWAY, FAR_AWAY, KEEP_HOT_RADIUS);
        assertFalse(capture.tracks(1), "a chunk outside it drains the stored copy as it drains a held record");
        assertEquals(1, losses(session, "createDrops"),
                "the drain reached the promote, where each reconstruct in this level-free fixture counts one");
    }

    @Test
    void aMobKilledAfterComingBackLeavesBothCopiesOut(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(new RecordingPlatformBridge(temporary), true);
        EntityPacketCapture capture = installPacketCapture(session, EntityBudget.ofBytes(Long.MAX_VALUE));
        captureTerrain(session, new ChunkPos(0, 0));
        spawn(capture, 1, FIRST);
        capture.kept(1, capture.spawnCount());
        spawn(capture, 1, FIRST);
        kill(capture, 1);
        session.pollRemovals();

        session.promotePacketEntities(LiveCaptureSession.PromotePass.FINISH, 0, 0, 0);

        assertEquals(0, losses(session, "createDrops"), "neither copy of the dead mob reached the promote");
        assertEquals(0, losses(session, "droppedUncaptured"), "nor was either counted as dropped on uncaptured ground");
        assertFalse(capture.tracks(1), "the kill took the returning record and the older stored copy with it");
    }

    @Test
    void aFinishedRecordOnUncapturedGroundIsHeldUntilItsChunkIsCaptured(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(new RecordingPlatformBridge(temporary), true);
        EntityPacketCapture capture = installPacketCapture(session, EntityBudget.ofBytes(Long.MAX_VALUE));
        spawn(capture, 1, FIRST);
        capture.kept(1, capture.spawnCount());

        session.promotePacketEntities(LiveCaptureSession.PromotePass.KEEP_HOT, FAR_AWAY, FAR_AWAY, KEEP_HOT_RADIUS);
        assertTrue(capture.tracks(1), "no entity is written on ground whose terrain the download has not captured");

        captureTerrain(session, new ChunkPos(0, 0));
        session.promotePacketEntities(LiveCaptureSession.PromotePass.KEEP_HOT, FAR_AWAY, FAR_AWAY, KEEP_HOT_RADIUS);
        assertFalse(capture.tracks(1), "once the chunk is captured, the held copy is drained");
        assertEquals(1, losses(session, "createDrops"), "and reaches the promote");
    }

    @Test
    void aRiderKeptWhileItsVehicleIsShownIsDrainedWithIt(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(new RecordingPlatformBridge(temporary), true);
        EntityPacketCapture capture = installPacketCapture(session, EntityBudget.ofBytes(Long.MAX_VALUE));
        captureTerrain(session, new ChunkPos(0, 0));
        spawn(capture, 1, FIRST);
        spawn(capture, 2, SECOND);
        long riderSpawnNumber = capture.spawnCount();
        capture.recordPassengers(1, new int[] { 2 });

        capture.kept(2, riderSpawnNumber);
        assertEquals(0, capture.storedCount(), "a rider stays with its vehicle rather than moving to the store");

        session.promotePacketEntities(LiveCaptureSession.PromotePass.KEEP_HOT, FAR_AWAY, FAR_AWAY, KEEP_HOT_RADIUS);
        assertFalse(capture.tracks(1), "the vehicle is drained");
        assertFalse(capture.tracks(2), "and its rider in the same pass");
        assertEquals(2, losses(session, "createDrops"), "both reached the promote together");
    }

    private static void skip(EntityPacketCapture capture) {
        spawn(capture, 1, FIRST);
        spawn(capture, 2, SECOND);
        assertEquals(1, capture.entitiesSkipped(), "precondition: the second new id was skipped at the budget");
    }

    private static void spawn(EntityPacketCapture capture, int id, UUID uuid) {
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
        buffer.writeByte(255);
        capture.spawn(id, uuid, ChunkPos.asLong(0, 0), new EntityPos(0.0, 64.0, 0.0, 0f, 0f),
                decoded(new SPacketSpawnMob(), buffer));
    }

    private static int mobType(Class<? extends Entity> type) {
        for (Map.Entry<Integer, Class<? extends Entity>> entry : EntityList.ID_TO_CLASS.entrySet()) {
            if (entry.getValue() == type) {
                return entry.getKey();
            }
        }
        throw new AssertionError(type + " has no entity id");
    }

    private static void kill(EntityPacketCapture capture, int id) {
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
        capture.append(capture.onRemoval(new SPacketDestroyEntities(id), HEALTH, MOB_DATA_IDS, null));
    }

    private static <T extends Packet<?>> T decoded(T packet, PacketBuffer buffer) {
        try {
            packet.readPacketData(buffer);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return packet;
    }

    private static String line(LogCapture captured, String prefix) {
        List<String> found = lines(captured, prefix);
        if (found.isEmpty()) {
            throw new AssertionError("no line starts with " + prefix);
        }
        return found.get(0);
    }

    private static List<String> lines(LogCapture captured, String prefix) {
        List<String> found = new ArrayList<>();
        for (int i = 0; i < captured.count(); i++) {
            if (captured.rendered(i).startsWith(prefix)) {
                found.add(captured.rendered(i));
            }
        }
        return found;
    }

    /**
     * Entity and container capture are off so the constructor publishes no process-wide capture into the static
     * activation slots; a test that needs a capture installs one.
     */
    private static LiveCaptureSession session(HeadlessPlatformBridge bridge, boolean showChatMessages) {
        Properties properties = new Properties();
        properties.setProperty("captureEntities", "false");
        properties.setProperty("captureContainers", "false");
        properties.setProperty("showChatMessages", Boolean.toString(showChatMessages));
        WdlConfig config = WdlConfig.parse(properties);
        assertFalse(config.captureEntities(), "the fixture must not publish an entity capture");
        assertFalse(config.captureContainers(), "the fixture must not publish an interaction capture");
        assertEquals(showChatMessages, config.showChatMessages());
        return new LiveCaptureSession(new VersionAdapterImpl(), bridge, config, null, DimensionType.OVERWORLD,
                DimensionType.OVERWORLD, new DownloadTarget("headless", null, DownloadMode.NEW),
                new SavedChunkIndex(), new CoveredChunkIndex(), new SendRangeEstimator(), false, false,
                BobbyChunkFilter.INACTIVE, true, () -> true, poll -> poll.player(0, 64, 0), () -> {}, null,
                new PlayerEntityIds());
    }

    private static EntityPacketCapture installPacketCapture(LiveCaptureSession session, EntityBudget budget)
            throws Exception {
        EntityPacketCapture capture = new EntityPacketCapture(false, new SendRangeEstimator(),
                new SendRangeSampler(System::nanoTime, false),
                DimensionType.OVERWORLD.getName(), budget, new PlayerEntityIds(), true, true,
                new HopperLookupImpl(BobbyChunkFilter.INACTIVE));
        field("packetCapture").set(session, capture);
        return capture;
    }

    private static void captureTerrain(LiveCaptureSession session, ChunkPos pos) throws Exception {
        LongOpenHashSet allCaptured = (LongOpenHashSet) field("allCaptured").get(session);
        allCaptured.add(ChunkPos.asLong(pos.chunkXPos, pos.chunkZPos));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Integer> countedLosses(LiveCaptureSession session) throws Exception {
        Method method = LiveCaptureSession.class.getDeclaredMethod("countedLosses", int.class, int.class);
        method.setAccessible(true);
        return (Map<String, Integer>) method.invoke(session, 0, 0);
    }

    private static int losses(LiveCaptureSession session, String name) throws Exception {
        return field(name).getInt(session);
    }

    private static Field field(String name) throws NoSuchFieldException {
        Field field = LiveCaptureSession.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
