// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/**
 * Marks on the containers the player opened that were not saved. A mark is drawn only once it is ready, when the last
 * latched click is more than the click window old, so the player is not drawn to it while an earlier click could still
 * pair with an arriving window. Of the marks that become ready together, the latest recorded blinks: hidden for the
 * second half of each period, five times, then drawn steadily.
 */
public final class SkippedContainers {
    /** What the click still latched when a window was skipped would open. */
    public enum PendingContainer {
        NOT_A_CONTAINER,
        MERCHANT,
        NOT_SAVED_UNDER_SETTINGS,
        SAVEABLE
    }

    private static final long[] NO_CELLS = new long[0];
    private static final long BLINK_PERIOD_TICKS = 20L;
    private static final long BLINKS = 5L;

    private final long windowTicks;
    private final List<Mark> marks = new ArrayList<>();
    private long lastObservedClickTick = Long.MIN_VALUE;
    private @Nullable Mark blinkTarget;
    private boolean blinkStarted;
    private long blinkTick;

    public SkippedContainers(long windowTicks) {
        this.windowTicks = windowTicks;
    }

    /**
     * Whether a skipped window gets a hint: the open was superseded, nothing bound, and the latched click is a
     * container that would be saved and is not saved yet.
     */
    public static boolean shouldHint(OpenClickIntent.Target resolved, boolean bound, PendingContainer pending,
            boolean pendingCaptured) {
        return resolved == OpenClickIntent.Target.SUPERSEDED && !bound && pending == PendingContainer.SAVEABLE
                && !pendingCaptured;
    }

    /**
     * The latched click as read this tick, on the block at {@code posKey}. A tick later than any observed before is a
     * newer click and ends the mark on that block; an equal tick is the click already seen.
     */
    public void observeBlockClick(long clickTick, long posKey) {
        if (clickTick > lastObservedClickTick) {
            lastObservedClickTick = clickTick;
            end(mark -> mark.holds(posKey));
        }
    }

    /** As {@link #observeBlockClick}, for a click on {@code entity}. */
    public void observeEntityClick(long clickTick, UUID entity) {
        if (clickTick > lastObservedClickTick) {
            lastObservedClickTick = clickTick;
            end(mark -> entity.equals(mark.entity));
        }
    }

    /** As {@link #observeBlockClick}, but ends no mark. */
    public void observeOtherClick(long clickTick) {
        lastObservedClickTick = Math.max(lastObservedClickTick, clickTick);
    }

    /** Mark the container whose rim covers {@code rimCells}, replacing any mark it had, so it waits again. */
    public void recordBlock(long[] rimCells) {
        end(mark -> mark.sharesCell(rimCells));
        marks.add(new Mark(rimCells, null));
    }

    public void recordEntity(UUID entity) {
        end(mark -> entity.equals(mark.entity));
        marks.add(new Mark(NO_CELLS, entity));
    }

    /** An open bound to the block at {@code posKey}, which ends the mark on its container. */
    public void boundBlock(long posKey) {
        end(mark -> mark.holds(posKey));
    }

    public void boundEntity(UUID entity) {
        end(mark -> entity.equals(mark.entity));
    }

    /**
     * Make every waiting mark ready once the last latched click is more than the window old at {@code nowTick}. The
     * latest recorded of those becomes the blink target, its blink not started.
     */
    public void promote(long nowTick, long lastClickTick) {
        if (nowTick - lastClickTick <= windowTicks) {
            return;
        }
        for (Mark mark : marks) {
            if (!mark.ready) {
                mark.ready = true;
                blinkTarget = mark;
                blinkStarted = false;
                blinkTick = 0L;
            }
        }
    }

    /**
     * Advance the blink by one tick. It starts on the first call with no menu screen open, and from then counts every
     * call, screen or not.
     */
    public void outlineTick(boolean menuScreenOpen) {
        if (blinkStarted) {
            blinkTick++;
        } else if (!menuScreenOpen) {
            blinkStarted = true;
        }
    }

    /** Whether a ready mark lies on the container whose rim covers {@code rimCells}. */
    public boolean readyBlock(long[] rimCells) {
        for (Mark mark : marks) {
            if (mark.ready && mark.sharesCell(rimCells)) {
                return true;
            }
        }
        return false;
    }

    public boolean readyEntity(UUID entity) {
        for (Mark mark : marks) {
            if (mark.ready && entity.equals(mark.entity)) {
                return true;
            }
        }
        return false;
    }

    /** Whether the container whose rim covers {@code rimCells} blinks and is in the hidden half of a blink. */
    public boolean hiddenBlock(long[] rimCells) {
        Mark target = blinkTarget;
        return target != null && target.sharesCell(rimCells) && inHiddenHalf();
    }

    public boolean hiddenEntity(UUID entity) {
        Mark target = blinkTarget;
        return target != null && entity.equals(target.entity) && inHiddenHalf();
    }

    public void clear() {
        marks.clear();
        blinkTarget = null;
    }

    private boolean inHiddenHalf() {
        return blinkTick % BLINK_PERIOD_TICKS >= BLINK_PERIOD_TICKS / 2 && blinkTick / BLINK_PERIOD_TICKS < BLINKS;
    }

    private void end(Predicate<Mark> ended) {
        Iterator<Mark> iterator = marks.iterator();
        while (iterator.hasNext()) {
            Mark mark = iterator.next();
            if (ended.test(mark)) {
                iterator.remove();
                if (mark == blinkTarget) {
                    blinkTarget = null;
                }
            }
        }
    }

    private static final class Mark {
        private final long[] cells;
        private final @Nullable UUID entity;
        private boolean ready;

        Mark(long[] cells, @Nullable UUID entity) {
            this.cells = cells;
            this.entity = entity;
        }

        boolean holds(long cell) {
            for (long own : cells) {
                if (own == cell) {
                    return true;
                }
            }
            return false;
        }

        boolean sharesCell(long[] rimCells) {
            for (long cell : rimCells) {
                if (holds(cell)) {
                    return true;
                }
            }
            return false;
        }
    }
}
