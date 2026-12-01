// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.Properties;
import net.minecraft.world.level.dimension.DimensionType;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import world.thearchive.wdl.adapter.impl.VersionAdapterImpl;
import world.thearchive.wdl.compat.bobby.BobbyChunkFilter;
import world.thearchive.wdl.core.ChatCopy;
import world.thearchive.wdl.core.CoveredChunkIndex;
import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.PlayerEntityIds;
import world.thearchive.wdl.core.SavedChunkIndex;
import world.thearchive.wdl.core.SendRangeEstimator;
import world.thearchive.wdl.core.ToastCopy;
import world.thearchive.wdl.core.WdlConfig;
import world.thearchive.wdl.testsupport.HeadlessPlatformBridge;
import world.thearchive.wdl.testsupport.TestRegistries;

/**
 * A session that is never finished leaves its signal on, so each test first switches on a sentinel of its own to tell a
 * leftover signal from the session's.
 */
class LiveCaptureSessionContentsSignalTest {
    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.bootstrap();
    }

    @Test
    void aSessionWithContainersOnAndEntitiesOffSwitchesTheSignalOn(@TempDir Path temporary) throws Exception {
        whileBuilt(temporary, true, false, (session, sentinel) -> {
            ContentsSignal signal = ContentsSignal.active();
            assertNotNull(signal, "a download that captures containers records their fills");
            assertNotSame(sentinel, signal, "with a signal of its own, entity capture off or not");
            assertSame(state(session, "contentsSignal"), ContentsSignal.active(),
                    "the signal switched on is the one the session's gate reads");
        });
    }

    @Test
    void aSessionWithContainersOffLeavesTheSignalOff(@TempDir Path temporary) throws Exception {
        whileBuilt(temporary, false, true, (session, sentinel) -> assertSame(sentinel, ContentsSignal.active(),
                "a download that captures no containers switches no signal on"));
    }

    @Test
    void theFinishSwitchesTheSignalOffWithEntityCaptureOff(@TempDir Path temporary) throws Exception {
        whileBuilt(temporary, true, false, (session, sentinel) -> {
            assertSessionSignalOn(sentinel);

            session.completeThroughWriter(Runnable::run, () -> {});

            assertNull(ContentsSignal.active(), "the finish switches the signal off");
        });
    }

    @Test
    void aFinishThatThrowsSwitchesTheSignalOff(@TempDir Path temporary) throws Exception {
        whileBuilt(temporary, true, true, (session, sentinel) -> {
            assertSessionSignalOn(sentinel);

            session.completeThroughWriter(Runnable::run, () -> {
                throw new IllegalStateException("the finish blew up before it reached the drain");
            });

            assertNull(ContentsSignal.active(), "a finish that threw must not leave markers queued with no download");
        });
    }

    private static void assertSessionSignalOn(ContentsSignal sentinel) {
        ContentsSignal signal = ContentsSignal.active();
        assertNotNull(signal, "precondition: the session switched its signal on");
        assertNotSame(sentinel, signal, "precondition: the signal on is the session's");
    }

    private static void whileBuilt(Path temporary, boolean containers, boolean entities, SessionBody body)
            throws Exception {
        ContentsSignal sentinel = new ContentsSignal(() -> null);
        ContentsSignal.activate(sentinel);
        @Nullable
        LiveCaptureSession session = null;
        try {
            session = session(temporary, containers, entities);
            body.run(session, sentinel);
        } finally {
            if (session != null) {
                switchOff(session);
            }
            ContentsSignal signal = ContentsSignal.active();
            if (signal != null) {
                ContentsSignal.deactivate(signal);
            }
            ContentsSignal.deactivate(sentinel);
        }
    }

    private static void switchOff(LiveCaptureSession session) throws Exception {
        OpenClickTracker tracker = state(session, "openClickTracker");
        if (tracker != null) {
            OpenClickTracker.deactivate(tracker);
        }
        InteractionCapture interaction = state(session, "interactionCapture");
        if (interaction != null) {
            InteractionCapture.deactivate(interaction);
        }
        EntityPacketCapture capture = state(session, "packetCapture");
        if (capture != null) {
            EntityPacketCapture.deactivate(capture);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> @Nullable T state(LiveCaptureSession session, String name) throws Exception {
        Field field = LiveCaptureSession.class.getDeclaredField(name);
        field.setAccessible(true);
        return (T) field.get(session);
    }

    private static LiveCaptureSession session(Path configDirectory, boolean containers, boolean entities) {
        Properties properties = new Properties();
        properties.setProperty("captureContainers", Boolean.toString(containers));
        properties.setProperty("captureEntities", Boolean.toString(entities));
        WdlConfig config = WdlConfig.parse(properties);
        assertEquals(containers, config.captureContainers(), "the fixture's container toggle took");
        assertEquals(entities, config.captureEntities(), "the fixture's entity toggle took");
        return new LiveCaptureSession(new VersionAdapterImpl(), new QuietBridge(configDirectory), config, null,
                DimensionType.field_18954, DimensionType.field_18954,
                new DownloadTarget("headless", null, DownloadMode.NEW), new SavedChunkIndex(),
                new CoveredChunkIndex(), new SendRangeEstimator(), false, false, BobbyChunkFilter.INACTIVE, true,
                () -> true, poll -> poll.player(0, 64, 0), () -> {}, null, new PlayerEntityIds());
    }

    @FunctionalInterface
    private interface SessionBody {
        void run(LiveCaptureSession session, ContentsSignal sentinel) throws Exception;
    }

    /** A finish that throws before anything was written tells the player the save failed. */
    private static final class QuietBridge extends HeadlessPlatformBridge {
        QuietBridge(Path configDirectory) {
            super(configDirectory);
        }

        @Override
        public void sendChat(ChatCopy line) {}

        @Override
        public void sendToast(ToastCopy toast) {}
    }
}
