// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.client;

import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.core.CaptureState;
import world.thearchive.wdl.core.SaveStage;

/** Decides when a saving screen holds menu screens after a leave, what screen to reopen, and when the skip shows. */
public final class SaveWaitGate<S> {
    private static final long SKIP_STALL_MILLIS = 10_000L;

    private boolean armed;
    private boolean waived;
    private @Nullable S remembered;
    private boolean clockStarted;
    private SaveStage lastStage = SaveStage.NONE;
    private float lastProgress;
    private long lastChangeMillis;

    public void observe(CaptureState state) {
        if (state != CaptureState.SAVING) {
            armed = false;
            waived = false;
        }
    }

    public void armIfSaving(CaptureState state) {
        if (state == CaptureState.SAVING) {
            armed = true;
            remembered = null;
            clockStarted = false;
        }
    }

    public boolean holds(CaptureState state, SaveStage stage) {
        if (!armed) {
            return false;
        }
        if (state != CaptureState.SAVING || stage == SaveStage.COMPRESSING) {
            armed = false;
            return false;
        }
        return !waived;
    }

    public void remember(@Nullable S requested) {
        if (remembered == null) {
            remembered = requested;
        }
    }

    public @Nullable S takeRemembered() {
        S taken = remembered;
        remembered = null;
        return taken;
    }

    public void waive() {
        waived = true;
    }

    public void disarm() {
        armed = false;
    }

    public boolean skipOffered(SaveStage stage, float progress, long nowMillis) {
        if (!clockStarted || stage != lastStage || Float.compare(progress, lastProgress) != 0) {
            clockStarted = true;
            lastStage = stage;
            lastProgress = progress;
            lastChangeMillis = nowMillis;
            return false;
        }
        return nowMillis - lastChangeMillis >= SKIP_STALL_MILLIS;
    }
}
