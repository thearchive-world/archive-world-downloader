// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.Wdl;
import world.thearchive.wdl.adapter.LiveCaptureSession;
import world.thearchive.wdl.adapter.OutlineDrawSet;
import world.thearchive.wdl.adapter.OutlineRim;
import world.thearchive.wdl.adapter.OutlineTracker;
import world.thearchive.wdl.adapter.VersionAdapter;
import world.thearchive.wdl.compat.bobby.BobbyChunkFilter;
import world.thearchive.wdl.core.CaptureController;
import world.thearchive.wdl.core.CaptureState;
import world.thearchive.wdl.core.CapturedContainers;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.EntityBudget;
import world.thearchive.wdl.core.MarkerHue;
import world.thearchive.wdl.core.SendRangeSampler;
import world.thearchive.wdl.core.WdlConfig;
import world.thearchive.wdl.fabric.FabricPlatformBridge;
import world.thearchive.wdl.platform.PlatformBridge;

/**
 * {@link #start} asserts the {@code isRemoteWorld()} entry condition {@code Wdl.startDownload} guards on, plus the
 * fixture precondition {@code !isLocalServer()} that makes this a real multiplayer connection, before recording begins,
 * so the suite checks the production activation gate's condition and not only the capture engine. That gate holds on
 * the dedicated-server connection the fixture provides; on a singleplayer integrated server's memory connection it
 * would not, turning the run red instead of silently passing.
 */
@SuppressWarnings("UnstableApiUsage")
final class CaptureDriver {
    private static final int SAVE_TIMEOUT_TICKS = 200;
    private static final int WAIT_TICKS = 200;
    private static final String ENTITY_ACCUMULATOR = "world.thearchive.wdl.adapter.EntityPacketAccumulator";

    private final ClientGameTestContext context;
    private final CaptureController controller;
    private final DownloadTarget target;
    private final PlatformBridge bridge;
    private final AtomicReference<@Nullable Thread> pokeThread;
    private final AtomicInteger disconnectRuns = new AtomicInteger();

    private volatile WdlConfig liveConfig;
    private volatile @Nullable String firstDisconnectThread;
    private volatile boolean firstDisconnectHadLevel;
    private volatile boolean firstDisconnectHadPlayer;

    private CaptureDriver(ClientGameTestContext context, CaptureController controller, DownloadTarget target,
            PlatformBridge bridge, WdlConfig config, AtomicReference<@Nullable Thread> pokeThread) {
        this.context = context;
        this.controller = controller;
        this.target = target;
        this.bridge = bridge;
        this.liveConfig = config;
        this.pokeThread = pokeThread;
    }

    static CaptureDriver start(ClientGameTestContext context, DownloadTarget target, WdlConfig config) {
        return start(context, target, config, false);
    }

    static CaptureDriver start(ClientGameTestContext context, DownloadTarget target, WdlConfig config,
            boolean overlayActive) {
        CaptureController controller = new CaptureController();
        PlatformBridge bridge = new FabricPlatformBridge();
        AtomicReference<@Nullable Thread> pokeThread = new AtomicReference<>();
        // Record where the completion poke lands, not just that it landed. The state a poke produces is
        // thread-blind, so without this an executor that runs the poke on the writer's background thread
        // would leave every state assertion green with nothing checking the thread the poke runs on.
        Runnable poke = () -> {
            pokeThread.set(Thread.currentThread());
            controller.tick();
        };
        context.runOnClient(client -> {
            Check.that(!Minecraft.getInstance().isLocalServer(), "activation gate fixture check failed: the "
                    + "fixture must be a real multiplayer connection, not a local server");
            Check.that(bridge.isRemoteWorld(), "activation gate failed: the fixture is not a remote world");
            VersionAdapter adapter = ServiceLoader.load(VersionAdapter.class, Wdl.class.getClassLoader())
                    .findFirst().orElseThrow();
            controller.start(() -> new LiveCaptureSession(adapter, bridge, config, client.level, target,
                    controller.savedChunks(), controller.coveredChunks(), controller.sendRange(), overlayActive,
                    client.getCameraEntity() != client.player, BobbyChunkFilter.resolve(bridge), true,
                    config::cleanUpMobsWhenStill, poke));
        });
        return new CaptureDriver(context, controller, target, bridge, config, pokeThread);
    }

    @Nullable
    Thread completionPokeThread() {
        return pokeThread.get();
    }

    /**
     * Call it before {@link #stopAndAwaitSave}, since the controller returns the empty set once idle.
     */
    boolean isCaptured(Predicate<CapturedContainers> query) {
        return context.computeOnClient(client -> query.test(controller.capturedContainers()));
    }

    int containerCount() {
        return context.computeOnClient(client -> controller.counts().containers());
    }

    List<AABB> entityRimBoxes() {
        return context.computeOnClient(client -> {
            List<AABB> boxes = new ArrayList<>();
            for (List<OutlineRim> sectionRims : tickedDrawSet(client).sections().values()) {
                for (OutlineRim rim : sectionRims) {
                    if (rim.isEntityRim()) {
                        boxes.add(rim.box());
                    }
                }
            }
            return List.copyOf(boxes);
        });
    }

    @Nullable
    MarkerHue blockRimHue(BlockPos cell) {
        return blockRimHue(new AABB(cell));
    }

    @Nullable
    MarkerHue pairRimHue(BlockPos firstHalf, BlockPos secondHalf) {
        return blockRimHue(new AABB(firstHalf).minmax(new AABB(secondHalf)));
    }

    @Nullable
    private MarkerHue blockRimHue(AABB cellBox) {
        return context.computeOnClient(client -> {
            for (List<OutlineRim> sectionRims : tickedDrawSet(client).sections().values()) {
                for (OutlineRim rim : sectionRims) {
                    if (!rim.isEntityRim() && rim.cellBox().equals(cellBox)) {
                        return rim.hue();
                    }
                }
            }
            return null;
        });
    }

    /**
     * Not {@code Wdl.outlineDrawSet()}: that static draw-set is rebuilt only while the static {@code Wdl.controller} is
     * recording, and this driver records on its own controller, so the static tracker stays cleared for a driver-run
     * test's whole life.
     */
    private OutlineDrawSet tickedDrawSet(Minecraft client) {
        OutlineTracker tracker = new OutlineTracker();
        tracker.useBobbyFilter(BobbyChunkFilter.resolve(bridge));
        tracker.useSkippedContainers(controller.skippedContainers());
        // One tick rescans at most a fixed number of chunks, so tick once per chunk of the clamp square to rescan it
        // all, which holds while the whole square is loaded: an unloaded chunk uses up a rescan on every tick.
        int clampRadius = Math.ceilDiv(liveConfig.outline().outlineDistance(), 16);
        int clampChunks = (2 * clampRadius + 1) * (2 * clampRadius + 1);
        for (int tick = 0; tick < clampChunks; tick++) {
            tracker.tick(client.level, client.gameRenderer.getMainCamera().getPosition(), liveConfig.outline(),
                    controller.aidToggles(liveConfig), controller.capturedContainers(), controller.recoveredCoverage());
        }
        return tracker.drawSet();
    }

    /**
     * Commit a settings edit mid-download: the running session keeps the config it started with, and only the aid reads
     * see the new one.
     */
    void editSettings(WdlConfig edited) {
        liveConfig = edited;
    }

    long[] overlaySavedChunks(String dimensionId) {
        return controller.overlaySavedChunks(liveConfig, dimensionId);
    }

    long[] rawSavedChunks(String dimensionId) {
        return controller.savedChunks().snapshot(dimensionId);
    }

    long[] overlayCoveredChunks(String dimensionId) {
        return controller.overlayCoveredChunks(liveConfig, dimensionId);
    }

    int rangeRadiusChunks(String dimensionId, int capChunks) {
        return controller.sendRange().radiusChunks(dimensionId, capChunks);
    }

    boolean isCalibrated(String dimensionId) {
        return controller.sendRange().isCalibrated(dimensionId);
    }

    int storedEntityCount() {
        return context.computeOnClient(client -> {
            try {
                Method storedCount = Class.forName(ENTITY_ACCUMULATOR).getDeclaredMethod("storedCount");
                storedCount.setAccessible(true);
                return (Integer) storedCount.invoke(entityCapture());
            } catch (ReflectiveOperationException e) {
                throw new AssertionError("could not read the entity capture's stored count", e);
            }
        });
    }

    void replaceEntityBudget(EntityBudget budget) {
        context.runOnClient(client -> {
            try {
                Field field = Class.forName(ENTITY_ACCUMULATOR).getDeclaredField("budget");
                field.setAccessible(true);
                field.set(entityCapture(), budget);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError("could not replace the entity capture's budget", e);
            }
        });
    }

    private Object entityCapture() throws ReflectiveOperationException {
        Field captureField = LiveCaptureSession.class.getDeclaredField("packetCapture");
        captureField.setAccessible(true);
        Object capture = captureField.get(session());
        Check.that(capture != null, "the recording session captures no entities");
        return capture;
    }

    private Object session() throws ReflectiveOperationException {
        Field sessionField = CaptureController.class.getDeclaredField("session");
        sessionField.setAccessible(true);
        Object session = sessionField.get(controller);
        Check.that(session instanceof LiveCaptureSession, "no live capture session is recording");
        return session;
    }

    /**
     * The writer runs its queue in order on one thread, so the latch task runs only after every task queued before it;
     * the wait never ticks the controller, whose tick can queue more writes.
     */
    void awaitWriterDrained() {
        CountDownLatch drained = new CountDownLatch(1);
        context.runOnClient(client -> {
            try {
                Field writerField = LiveCaptureSession.class.getDeclaredField("writer");
                writerField.setAccessible(true);
                Object writer = writerField.get(session());
                Check.that(writer != null, "the recording session has opened no save writer");
                Method submit = writer.getClass().getDeclaredMethod("submit", Runnable.class);
                submit.setAccessible(true);
                submit.invoke(writer, (Runnable) drained::countDown);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError("could not reach the recording session's save writer", e);
            }
        });
        for (int tick = 0; tick < WAIT_TICKS && drained.getCount() > 0; tick++) {
            context.waitTick();
        }
        Check.that(drained.getCount() == 0, "the save writer did not drain within " + WAIT_TICKS + " ticks");
    }

    CaptureDriver tick(int ticks) {
        for (int tick = 0; tick < ticks; tick++) {
            context.runOnClient(client -> controller.tick());
            context.waitTick();
        }
        return this;
    }

    void tickUntil(BooleanSupplier condition, String failure) {
        tickUntil(condition, () -> failure);
    }

    void tickUntil(BooleanSupplier condition, Supplier<String> failure) {
        for (int tick = 0; tick < WAIT_TICKS; tick++) {
            if (condition.getAsBoolean()) {
                return;
            }
            tick(1);
        }
        if (!condition.getAsBoolean()) {
            throw new AssertionError(failure.get() + " within " + WAIT_TICKS + " ticks");
        }
    }

    void tickUntilWindowExpired() {
        long ticks = SendRangeSampler.WINDOW_NANOS / 50_000_000L + 20;
        tick((int) ticks);
    }

    CaptureState state() {
        return context.computeOnClient(client -> controller.state());
    }

    /**
     * Wire this driver's controller to the bridge's disconnect hook, as production's startup does, through a wrapper
     * that records the first run's thread, world and player, and counts every run. Without it a disconnect leaves the
     * driver recording, because the driver deliberately runs its own controller.
     */
    void armDisconnectAutoStop() {
        bridge.onDisconnect(() -> {
            if (disconnectRuns.get() == 0) {
                Minecraft minecraft = Minecraft.getInstance();
                firstDisconnectHadLevel = minecraft.level != null;
                firstDisconnectHadPlayer = minecraft.player != null;
                firstDisconnectThread = Thread.currentThread().getName();
            }
            disconnectRuns.incrementAndGet();
            controller.onDisconnect();
        });
    }

    @Nullable
    String firstDisconnectThread() {
        return firstDisconnectThread;
    }

    boolean firstDisconnectHadLevel() {
        return firstDisconnectHadLevel;
    }

    boolean firstDisconnectHadPlayer() {
        return firstDisconnectHadPlayer;
    }

    int disconnectRuns() {
        return disconnectRuns.get();
    }

    Path awaitSaveAfterDisconnect() {
        boolean saved = false;
        for (int tick = 0; tick < SAVE_TIMEOUT_TICKS && !saved; tick++) {
            saved = context.computeOnClient(client -> {
                controller.tick();
                return controller.state() == CaptureState.IDLE;
            });
            if (!saved) {
                context.waitTick();
            }
        }
        if (!saved) {
            throw new AssertionError("capture '" + target.folderName() + "' did not finish saving after the "
                    + "disconnect within " + SAVE_TIMEOUT_TICKS + " ticks");
        }
        return saveRoot();
    }

    Path stopAndAwaitSave() {
        return stopAndAwaitSave(true, "did not finish saving");
    }

    Path stopAndAwaitSaveWithoutTick() {
        return stopAndAwaitSave(false, "did not reach IDLE via the completion poke");
    }

    /**
     * The hold lasts until this driver's next tick, or until the writer has waited ten seconds and lets itself go.
     */
    void stopWithWriterHeld() {
        context.runOnClient(client -> {
            controller.onServerJoin();
            controller.stop();
        });
    }

    private Path stopAndAwaitSave(boolean tickController, String timeoutReason) {
        context.runOnClient(client -> controller.stop());
        boolean saved = false;
        for (int tick = 0; tick < SAVE_TIMEOUT_TICKS && !saved; tick++) {
            saved = context.computeOnClient(client -> {
                if (tickController) {
                    controller.tick();
                }
                return controller.state() == CaptureState.IDLE;
            });
            if (!saved) {
                context.waitTick();
            }
        }
        if (!saved) {
            throw new AssertionError("capture '" + target.folderName() + "' " + timeoutReason + " within "
                    + SAVE_TIMEOUT_TICKS + " ticks");
        }
        return saveRoot();
    }

    Path saveRoot() {
        return context.computeOnClient(client -> client.getLevelSource().getBaseDir().resolve(target.folderName()));
    }

    static Path capture(ClientGameTestContext context, DownloadTarget target, WdlConfig config, int captureTicks) {
        return start(context, target, config).tick(captureTicks).stopAndAwaitSave();
    }
}
