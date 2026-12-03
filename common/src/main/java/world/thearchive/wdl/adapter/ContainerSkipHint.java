// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import java.util.OptionalLong;
import java.util.UUID;
import net.minecraft.client.multiplayer.MultiPlayerLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.core.CapturedContainers;
import world.thearchive.wdl.core.ContainerAssociation;
import world.thearchive.wdl.core.OpenClickIntent;
import world.thearchive.wdl.core.OutlineClass;
import world.thearchive.wdl.core.OutlineClassifier;
import world.thearchive.wdl.core.RecoveredCoverage;
import world.thearchive.wdl.core.SkippedContainers;
import world.thearchive.wdl.core.ToastCopy;
import world.thearchive.wdl.platform.PlatformBridge;

/**
 * Tells the player when a container he opened was skipped, and marks it to open again. It reads the click tracker and
 * the bind and changes neither.
 */
final class ContainerSkipHint {
    private static final Logger LOGGER = LogManager.getLogger(ContainerSkipHint.class);

    private final OpenClickTracker tracker;
    private final PlatformBridge bridge;
    private final SkippedContainers marks;
    private boolean errorLogged;

    ContainerSkipHint(OpenClickTracker tracker, PlatformBridge bridge, SkippedContainers marks) {
        this.tracker = tracker;
        this.bridge = bridge;
        this.marks = marks;
    }

    /**
     * Read the latched click before this tick's open is resolved, since a resolve that consumes it leaves no pending
     * target to read, then make ready the marks that have waited out the click window.
     */
    void beforeOpen(LocalPlayer player) {
        try {
            long clickTick = tracker.lastClickTick();
            OpenClickIntent.Target pending = tracker.pendingTarget();
            Entity clicked = tracker.clickedEntity();
            Entity vehicle = requestedVehicle(player);
            if (pending == OpenClickIntent.Target.BLOCK) {
                marks.observeBlockClick(clickTick, tracker.resolvedBlockPosKey());
            } else if (pending == OpenClickIntent.Target.ENTITY && clicked != null) {
                marks.observeEntityClick(clickTick, clicked.getUUID());
            } else if (pending == OpenClickIntent.Target.VEHICLE && vehicle != null) {
                marks.observeEntityClick(clickTick, vehicle.getUUID());
            } else {
                marks.observeOtherClick(clickTick);
            }
            marks.promote(tracker.currentTick(), clickTick);
        } catch (RuntimeException e) {
            logOnce(e);
        }
    }

    /**
     * Run once per newly opened menu, after its bind: a bind ends the mark on its container, and a superseded open that
     * bound nothing, while the latched click is a saveable container not saved yet, raises the toast and marks it.
     */
    void afterDispatch(MultiPlayerLevel level, LocalPlayer player, ContainerCapture.OpenTarget target,
            ContainerAssociation association, @Nullable UUID boundEntity, CapturedContainers captured,
            RecoveredCoverage recovered, boolean captureEntities, boolean savePlayerEnderChest) {
        try {
            OptionalLong boundPos = association.boundPos();
            boolean bound = boundPos.isPresent();
            if (bound) {
                endBoundMark(association, boundPos.getAsLong(), boundEntity);
            }
            OpenClickIntent.Target resolved = target.superseded() ? OpenClickIntent.Target.SUPERSEDED
                    : OpenClickIntent.Target.NONE;
            OpenClickIntent.Target pending = tracker.pendingTarget();
            if (pending == OpenClickIntent.Target.BLOCK) {
                hintBlock(level, BlockPos.of(tracker.resolvedBlockPosKey()), resolved, bound, captured, recovered,
                        savePlayerEnderChest);
            } else if (pending == OpenClickIntent.Target.ENTITY) {
                hintEntity(tracker.clickedEntity(), resolved, bound, captured, captureEntities);
            } else if (pending == OpenClickIntent.Target.VEHICLE) {
                hintEntity(requestedVehicle(player), resolved, bound, captured, captureEntities);
            }
        } catch (RuntimeException e) {
            logOnce(e);
        }
    }

    void clear() {
        marks.clear();
    }

    SkippedContainers marks() {
        return marks;
    }

    private @Nullable Entity requestedVehicle(LocalPlayer player) {
        Entity vehicle = player.getVehicle();
        return vehicle != null && vehicle.getId() == tracker.resolvedVehicleId() ? vehicle : null;
    }

    private void endBoundMark(ContainerAssociation association, long boundPos, @Nullable UUID boundEntity) {
        ContainerAssociation.BindKind kind = association.boundKind();
        if (kind == ContainerAssociation.BindKind.ENTITY || kind == ContainerAssociation.BindKind.CHESTED_ANIMAL
                || kind == ContainerAssociation.BindKind.MERCHANT) {
            if (boundEntity != null) {
                marks.boundEntity(boundEntity);
            }
            return;
        }
        marks.boundBlock(boundPos);
        association.boundSecondaryPos().ifPresent(marks::boundBlock);
    }

    private void hintBlock(MultiPlayerLevel level, BlockPos pos, OpenClickIntent.Target resolved, boolean bound,
            CapturedContainers captured, RecoveredCoverage recovered, boolean savePlayerEnderChest) {
        BlockEntity blockEntity = level.getBlockEntity(pos);
        long[] cells = OutlineTracker.rimCells(level, pos);
        if (blockEntity == null || cells == null) {
            return;
        }
        boolean ender = blockEntity instanceof EnderChestBlockEntity;
        SkippedContainers.PendingContainer pending = ender && !savePlayerEnderChest
                ? SkippedContainers.PendingContainer.NOT_SAVED_UNDER_SETTINGS
                : SkippedContainers.PendingContainer.SAVEABLE;
        boolean pendingCaptured = OutlineClassifier.classify(cells, OutlineTracker.blockEntityTypeId(blockEntity), null,
                ender, captured, recovered) == OutlineClass.CAPTURED;
        if (SkippedContainers.shouldHint(resolved, bound, pending, pendingCaptured)) {
            bridge.sendToast(ToastCopy.containerSkipped());
            marks.recordBlock(cells);
        }
    }

    private void hintEntity(@Nullable Entity entity, OpenClickIntent.Target resolved, boolean bound,
            CapturedContainers captured, boolean captureEntities) {
        if (entity == null) {
            return;
        }
        SkippedContainers.PendingContainer pending;
        if (entity instanceof AbstractVillager) {
            pending = SkippedContainers.PendingContainer.MERCHANT;
        } else if (OutlineTracker.isContainerEntity(entity)) {
            pending = captureEntities ? SkippedContainers.PendingContainer.SAVEABLE
                    : SkippedContainers.PendingContainer.NOT_SAVED_UNDER_SETTINGS;
        } else {
            pending = SkippedContainers.PendingContainer.NOT_A_CONTAINER;
        }
        UUID uuid = entity.getUUID();
        if (SkippedContainers.shouldHint(resolved, bound, pending, captured.containsEntity(uuid))) {
            bridge.sendToast(ToastCopy.containerSkipped());
            marks.recordEntity(uuid);
        }
    }

    private void logOnce(RuntimeException e) {
        if (!errorLogged) {
            errorLogged = true;
            LOGGER.warn("container skip hint failed; suppressing further errors", e);
        }
    }
}
