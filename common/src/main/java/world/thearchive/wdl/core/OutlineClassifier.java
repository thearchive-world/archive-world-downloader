// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

public final class OutlineClassifier {
    private OutlineClassifier() {}

    public static OutlineClass classify(long[] blockKeys, @Nullable String liveTypeId, @Nullable UUID entityId,
            boolean ender, CapturedContainers captured, RecoveredCoverage recovered) {
        // No rim once any copy of the shared ender inventory exists, captured this session or carried forward from a
        // prior download, and never the recovered hue: an ender chest has no per-position content to mark recovered.
        if (ender && (captured.enderCaptured() || recovered.enderRecovered())) {
            return OutlineClass.CAPTURED;
        }
        if (entityId != null && captured.containsEntity(entityId)) {
            return OutlineClass.CAPTURED;
        }
        for (long blockKey : blockKeys) {
            if (captured.containsPlacedBlock(blockKey)
                    && !(captured.containsBlock(blockKey) && capturedTypeMatches(captured, blockKey, liveTypeId))) {
                return OutlineClass.UNSAVED;
            }
        }
        for (long blockKey : blockKeys) {
            if (captured.containsBlock(blockKey) && capturedTypeMatches(captured, blockKey, liveTypeId)) {
                return OutlineClass.CAPTURED;
            }
        }
        if (entityId != null && recovered.containsEntity(entityId)) {
            return OutlineClass.RECOVERED;
        }
        for (long blockKey : blockKeys) {
            if (recovered.contains(blockKey) && savedTypeMatches(recovered, blockKey, liveTypeId)) {
                return OutlineClass.RECOVERED;
            }
        }
        return OutlineClass.UNSAVED;
    }

    /**
     * The {@link OutlineClass#RECOVERED} test reads {@code capturedMask | savedMask}, not {@code savedMask} alone: the
     * carry-forward for a slot-captured container unions its slots per slot rather than replacing the list.
     */
    public static OutlineClass classifyBookshelf(int occupiedMask, int capturedMask, int savedMask) {
        if ((occupiedMask & ~capturedMask) == 0) {
            return OutlineClass.CAPTURED;
        }
        if ((occupiedMask & ~(capturedMask | savedMask)) == 0) {
            return OutlineClass.RECOVERED;
        }
        return OutlineClass.UNSAVED;
    }

    public static OutlineClass classifyBookshelf(long posKey, int occupiedMask, CapturedContainers captured,
            RecoveredCoverage recovered) {
        int savedMask = captured.containsPlacedBlock(posKey) ? 0 : recovered.bookshelfSavedSlots(posKey);
        return classifyBookshelf(occupiedMask, captured.bookshelfCapturedSlots(posKey), savedMask);
    }

    /** The rim hue for a classification: the recovered hue for {@link OutlineClass#RECOVERED}, else the unsaved hue. */
    public static MarkerHue hueFor(OutlineClass classification, OutlineConfig config) {
        return classification == OutlineClass.RECOVERED ? config.recoveredColor() : config.unscannedColor();
    }

    /**
     * A captured key with no recorded type falls back to bare membership, so the gate only ever adds precision and
     * never re-rims a validly captured container.
     */
    private static boolean capturedTypeMatches(CapturedContainers captured, long blockKey,
            @Nullable String liveTypeId) {
        String recorded = captured.capturedBlockType(blockKey);
        return recorded == null || recorded.equals(liveTypeId);
    }

    private static boolean savedTypeMatches(RecoveredCoverage recovered, long blockKey,
            @Nullable String liveTypeId) {
        String saved = recovered.savedBlockType(blockKey);
        return saved == null || liveTypeId == null || saved.equals(liveTypeId);
    }
}
