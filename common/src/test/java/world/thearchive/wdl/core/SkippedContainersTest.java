// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class SkippedContainersTest {
    private static final long WINDOW = 400L;
    private static final long CHEST = 100L;
    private static final long BARREL = 200L;
    private static final long HOPPER = 250L;
    private static final long LOWER_HALF = 300L;
    private static final long UPPER_HALF = 301L;
    private static final UUID CART = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
    private static final UUID OTHER_CART = UUID.fromString("00000000-0000-0000-0000-0000000000bb");

    @Test
    void aSkipRecordsMarkThatIsNotReady() {
        SkippedContainers marks = new SkippedContainers(WINDOW);
        marks.observeBlockClick(0L, CHEST);

        marks.recordBlock(cells(CHEST));
        marks.outlineTick(false);

        assertFalse(marks.readyBlock(cells(CHEST)));
        assertFalse(marks.hiddenBlock(cells(CHEST)), "a waiting mark has no blink");
    }

    @Test
    void aMarkIsReadyFromTheLastClickNotFromTheSkip() {
        SkippedContainers marks = new SkippedContainers(WINDOW);
        marks.observeBlockClick(0L, CHEST);
        marks.recordBlock(cells(CHEST));
        marks.observeBlockClick(200L, BARREL);

        marks.promote(401L, 200L);
        assertFalse(marks.readyBlock(cells(CHEST)), "401 ticks after the skip, the later click is only 201 old");

        marks.promote(600L, 200L);
        assertFalse(marks.readyBlock(cells(CHEST)), "a click exactly the window old is still fresh");

        marks.promote(601L, 200L);
        assertTrue(marks.readyBlock(cells(CHEST)), "401 ticks after the last click the mark is ready");
    }

    @Test
    void aMarkWaitsWhileConsumedClickIsFresh() {
        SkippedContainers marks = skippedChest();
        marks.observeBlockClick(300L, BARREL);

        marks.promote(350L, 300L);
        assertFalse(marks.readyBlock(cells(CHEST)), "the barrel's click at 300 was consumed, and is still fresh");

        marks.promote(700L, 300L);
        assertFalse(marks.readyBlock(cells(CHEST)));

        marks.promote(701L, 300L);
        assertTrue(marks.readyBlock(cells(CHEST)));
    }

    @Test
    void aReadyMarkStaysReadyWhileOtherContainersAreClicked() {
        SkippedContainers marks = readyChest();

        marks.observeBlockClick(500L, BARREL);
        marks.promote(510L, 500L);
        marks.boundBlock(BARREL);
        marks.observeEntityClick(520L, CART);
        marks.recordEntity(CART);
        marks.promote(530L, 520L);

        assertTrue(marks.readyBlock(cells(CHEST)));
        assertFalse(marks.readyEntity(CART), "the newly skipped cart waits");
    }

    @Test
    void aNewerClickOnTheMarkedContainerEndsTheMark() {
        SkippedContainers marks = readyChest();
        blinkTo(marks, 10);
        assertTrue(marks.hiddenBlock(cells(CHEST)), "the only ready mark blinks");

        marks.observeBlockClick(450L, CHEST);

        assertFalse(marks.readyBlock(cells(CHEST)), "the yellow goes at the click");
        assertFalse(marks.hiddenBlock(cells(CHEST)), "and so does its blink");
    }

    @Test
    void theClickPendingAtTheSkipDoesNotEndItsMark() {
        SkippedContainers marks = new SkippedContainers(WINDOW);
        marks.observeBlockClick(40L, CHEST);
        marks.recordBlock(cells(CHEST));

        marks.observeBlockClick(40L, CHEST);
        marks.promote(441L, 40L);

        assertTrue(marks.readyBlock(cells(CHEST)), "the click still latched at the skip is the one already seen");
    }

    @Test
    void aClickOnTheMarkedContainerSeenAfterTheSkipEndsTheMark() {
        SkippedContainers marks = new SkippedContainers(WINDOW);
        marks.observeBlockClick(40L, CHEST);
        marks.recordBlock(cells(CHEST));

        marks.observeBlockClick(45L, CHEST);
        marks.promote(446L, 45L);

        assertFalse(marks.readyBlock(cells(CHEST)));
    }

    @Test
    void aClickOnSomethingElseEndsNoMark() {
        SkippedContainers marks = new SkippedContainers(WINDOW);
        marks.observeBlockClick(40L, CHEST);
        marks.recordBlock(cells(CHEST));

        marks.observeOtherClick(45L);
        marks.observeBlockClick(45L, CHEST);
        marks.promote(446L, 45L);
        assertTrue(marks.readyBlock(cells(CHEST)), "a click at the tick already seen is not newer");

        marks.observeBlockClick(46L, CHEST);
        assertFalse(marks.readyBlock(cells(CHEST)));
    }

    @Test
    void aBindToTheMarkedContainerEndsTheMark() {
        SkippedContainers ready = readyChest();
        ready.boundBlock(CHEST);
        assertFalse(ready.readyBlock(cells(CHEST)));

        SkippedContainers waiting = skippedChest();
        waiting.boundBlock(CHEST);
        waiting.promote(401L, 0L);
        assertFalse(waiting.readyBlock(cells(CHEST)), "a bind ends a waiting mark too");
    }

    @Test
    void aBindToAnotherContainerLeavesTheMark() {
        SkippedContainers marks = skippedChest();

        marks.boundBlock(BARREL);
        marks.promote(401L, 0L);

        assertTrue(marks.readyBlock(cells(CHEST)), "only a bind to the marked container ends its mark");
    }

    @Test
    void aSecondSkipMakesTheMarkWaitAgain() {
        SkippedContainers marks = skippedChest();
        marks.recordEntity(CART);
        marks.promote(401L, 0L);
        assertTrue(marks.readyBlock(cells(CHEST)));
        assertTrue(marks.readyEntity(CART));
        marks.observeBlockClick(500L, BARREL);

        marks.recordBlock(cells(CHEST));
        marks.promote(900L, 500L);
        assertFalse(marks.readyBlock(cells(CHEST)));
        assertTrue(marks.readyEntity(CART), "a second skip on the chest leaves the cart's mark ready");

        marks.promote(901L, 500L);
        assertTrue(marks.readyBlock(cells(CHEST)));

        marks.observeOtherClick(1000L);
        marks.recordEntity(CART);
        marks.promote(1400L, 1000L);
        assertFalse(marks.readyEntity(CART));
        assertTrue(marks.readyBlock(cells(CHEST)), "a second skip on the cart leaves the chest's mark ready");

        marks.promote(1401L, 1000L);
        assertTrue(marks.readyEntity(CART));
    }

    @Test
    void eitherHalfOfMarkedDoubleChestCounts() {
        SkippedContainers marks = new SkippedContainers(WINDOW);
        marks.observeBlockClick(0L, UPPER_HALF);
        marks.recordBlock(cells(UPPER_HALF, LOWER_HALF));
        marks.promote(401L, 0L);
        blinkTo(marks, 10);
        assertTrue(marks.readyBlock(cells(LOWER_HALF, UPPER_HALF)));
        assertTrue(marks.hiddenBlock(cells(LOWER_HALF, UPPER_HALF)));

        SkippedContainers clicked = new SkippedContainers(WINDOW);
        clicked.recordBlock(cells(LOWER_HALF, UPPER_HALF));
        clicked.observeBlockClick(10L, UPPER_HALF);
        clicked.promote(411L, 10L);
        assertFalse(clicked.readyBlock(cells(LOWER_HALF, UPPER_HALF)), "a click on the upper half ends the mark");

        SkippedContainers bound = new SkippedContainers(WINDOW);
        bound.recordBlock(cells(LOWER_HALF, UPPER_HALF));
        bound.boundBlock(LOWER_HALF);
        bound.promote(401L, 0L);
        assertFalse(bound.readyBlock(cells(LOWER_HALF, UPPER_HALF)), "a bind to the lower half ends it");
    }

    @Test
    void anEntityMarkEndsOnNewerClickOrBind() {
        SkippedContainers clicked = new SkippedContainers(WINDOW);
        clicked.observeEntityClick(40L, CART);
        clicked.recordEntity(CART);
        clicked.observeEntityClick(40L, CART);
        clicked.promote(441L, 40L);
        blinkTo(clicked, 10);
        assertTrue(clicked.readyEntity(CART), "the click pending at the skip leaves the mark");
        assertTrue(clicked.hiddenEntity(CART));
        assertFalse(clicked.readyEntity(OTHER_CART));
        assertFalse(clicked.hiddenEntity(OTHER_CART));
        assertFalse(clicked.readyBlock(cells(CHEST)), "an entity mark covers no block");

        clicked.observeEntityClick(500L, CART);
        assertFalse(clicked.readyEntity(CART));
        assertFalse(clicked.hiddenEntity(CART));

        SkippedContainers bound = new SkippedContainers(WINDOW);
        bound.recordEntity(CART);
        bound.boundEntity(OTHER_CART);
        bound.promote(401L, 0L);
        assertTrue(bound.readyEntity(CART), "a bind to another cart leaves the mark");

        bound.boundEntity(CART);
        assertFalse(bound.readyEntity(CART));
    }

    @Test
    void clearEmptiesEveryMarkAndStopsTheBlink() {
        SkippedContainers marks = new SkippedContainers(WINDOW);
        marks.recordBlock(cells(CHEST));
        marks.recordEntity(CART);
        marks.promote(401L, 0L);
        blinkTo(marks, 10);
        assertTrue(marks.hiddenEntity(CART));

        marks.clear();

        assertFalse(marks.readyBlock(cells(CHEST)));
        assertFalse(marks.readyEntity(CART));
        assertFalse(marks.hiddenEntity(CART));
        assertFalse(marks.hiddenBlock(cells(CHEST)));
    }

    @Test
    void onlyTheLatestOfMarksReadyTogetherBlinks() {
        SkippedContainers marks = new SkippedContainers(WINDOW);
        marks.recordBlock(cells(CHEST));
        marks.recordBlock(cells(BARREL));
        marks.promote(401L, 0L);
        blinkTo(marks, 10);

        assertTrue(marks.readyBlock(cells(CHEST)));
        assertTrue(marks.readyBlock(cells(BARREL)));
        assertTrue(marks.hiddenBlock(cells(BARREL)), "the latest recorded blinks");
        assertFalse(marks.hiddenBlock(cells(CHEST)));

        marks.boundBlock(CHEST);
        assertTrue(marks.hiddenBlock(cells(BARREL)), "ending another mark leaves the blink");

        marks.observeBlockClick(500L, HOPPER);
        marks.recordBlock(cells(HOPPER));
        marks.promote(901L, 500L);
        blinkTo(marks, 10);
        assertTrue(marks.hiddenBlock(cells(HOPPER)), "a mark ready later takes the blink over");
        assertFalse(marks.hiddenBlock(cells(BARREL)));
    }

    @Test
    void theBlinkHidesOnTheSecondOfEachTenTickPair() {
        SkippedContainers marks = readyChest();

        for (int tick = 0; tick < 150; tick++) {
            marks.promote(401L + tick, 0L);
            marks.outlineTick(false);
            boolean hidden = tick < 100 && (tick / 10) % 2 == 1;
            assertEquals(hidden, marks.hiddenBlock(cells(CHEST)), "blink tick " + tick);
            assertTrue(marks.readyBlock(cells(CHEST)), "blink tick " + tick);
        }
    }

    @Test
    void theBlinkWaitsForTheMenuScreenToClose() {
        SkippedContainers marks = readyChest();
        for (int call = 0; call < 25; call++) {
            marks.outlineTick(true);
            assertFalse(marks.hiddenBlock(cells(CHEST)), "no blink behind an open menu screen");
        }

        blinkTo(marks, 10);
        assertTrue(marks.hiddenBlock(cells(CHEST)), "the blink started at the first call with the screen closed");

        marks.observeBlockClick(500L, BARREL);
        marks.recordBlock(cells(BARREL));
        marks.promote(901L, 500L);
        for (int call = 0; call < 25; call++) {
            marks.outlineTick(true);
            assertFalse(marks.hiddenBlock(cells(BARREL)), "a later blink waits for the screen as well");
        }
        marks.outlineTick(false);
        for (int call = 0; call < 10; call++) {
            marks.outlineTick(true);
        }
        assertTrue(marks.hiddenBlock(cells(BARREL)), "once started, a blink counts with the screen open");
    }

    @Test
    void onlySupersededUnboundUnsavedSaveableContainerHints() {
        assertTrue(SkippedContainers.shouldHint(OpenClickIntent.Target.SUPERSEDED, false,
                SkippedContainers.PendingContainer.SAVEABLE, false));
    }

    @Test
    void everyOtherCombinationIsSilent() {
        int hinting = 0;
        for (OpenClickIntent.Target resolved : OpenClickIntent.Target.values()) {
            for (boolean bound : new boolean[] { false, true }) {
                for (SkippedContainers.PendingContainer pending : SkippedContainers.PendingContainer.values()) {
                    for (boolean captured : new boolean[] { false, true }) {
                        boolean expected = resolved == OpenClickIntent.Target.SUPERSEDED && !bound
                                && pending == SkippedContainers.PendingContainer.SAVEABLE && !captured;
                        assertEquals(expected, SkippedContainers.shouldHint(resolved, bound, pending, captured),
                                resolved + " bound=" + bound + " " + pending + " captured=" + captured);
                        if (expected) {
                            hinting++;
                        }
                    }
                }
            }
        }
        assertEquals(1, hinting, "exactly one combination of the 80 hints");
    }

    private static long[] cells(long... keys) {
        return keys;
    }

    private static SkippedContainers skippedChest() {
        SkippedContainers marks = new SkippedContainers(WINDOW);
        marks.observeBlockClick(0L, CHEST);
        marks.recordBlock(cells(CHEST));
        return marks;
    }

    private static SkippedContainers readyChest() {
        SkippedContainers marks = skippedChest();
        marks.promote(401L, 0L);
        assertTrue(marks.readyBlock(cells(CHEST)));
        return marks;
    }

    private static void blinkTo(SkippedContainers marks, int blinkTick) {
        for (int call = 0; call <= blinkTick; call++) {
            marks.outlineTick(false);
        }
    }
}
