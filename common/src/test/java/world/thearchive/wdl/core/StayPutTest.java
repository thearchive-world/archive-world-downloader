// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StayPutTest {
    private static final int L = StayPut.LISTED;
    private static final UUID A = new UUID(0L, 1L);
    private static final UUID B = new UUID(0L, 2L);
    private static final UUID C = new UUID(0L, 3L);
    private static final UUID D = new UUID(0L, 4L);
    private static final UUID E = new UUID(0L, 5L);

    private final RecordingOutcomes outcomes = new RecordingOutcomes();
    private final StayPut rule = new StayPut(outcomes);
    private long time = 1_000L;

    private void stay(StayPut stayPut) {
        stayPut.setting(true);
        stayPut.started();
        waitAt(stayPut, 0.0, 64.0, 0.0);
    }

    private void waitAt(StayPut stayPut, double x, double y, double z) {
        for (long passed = 0L; passed <= 1_800L; passed += 20L) {
            clockedRun(stayPut, x, y, z);
        }
    }

    private void clockedRun(StayPut stayPut, double x, double y, double z) {
        stayPut.player(x, y, z);
        stayPut.clock(time);
        time += 20L;
    }

    private long lastClock() {
        return time - 20L;
    }

    private void run() {
        rule.player(0.0, 64.0, 0.0);
    }

    // Five packets 20 apart: the fifth is 100 past the last before the removal, so the mark falls due in its run.
    private void hold() {
        for (int run = 0; run < 5; run++) {
            clockedRun(rule, 0.0, 64.0, 0.0);
        }
    }

    private void settleRunsBut(int left) {
        for (int run = 0; run < StayPut.SETTLE_RUNS - left; run++) {
            run();
        }
    }

    private void assertNothingYet() {
        assertEquals(Collections.emptyList(), outcomes.calls);
    }

    @Test
    void insideAtExactlyEightBlocksIsStaying() {
        stay(rule);
        rule.player(8.0, 64.0, 0.0);
        assertTrue(rule.removed(5, 1L, A, L, false));
    }

    @Test
    void justBeyondEightBlocksMovesTheAnchor() {
        stay(rule);
        rule.player(8.0001, 64.0, 0.0);
        assertFalse(rule.removed(5, 1L, A, L, false));
        waitAt(rule, 8.0001, 64.0, 0.0);
        assertTrue(rule.removed(6, 1L, B, L, false));
    }

    @Test
    void theDistanceCountsHeight() {
        stay(rule);
        assertTrue(rule.removed(5, 1L, A, L, false));
        rule.player(0.0, 72.5, 0.0);
        assertEquals(Collections.singletonList("unused 5/1"), outcomes.calls);
        assertFalse(rule.removed(6, 1L, B, L, false));
    }

    @Test
    void theTimerCountsGameTimeNotPackets() {
        rule.setting(true);
        rule.started();
        for (long passed = 0L; passed < 1_800L; passed += 5L) {
            rule.player(0.0, 64.0, 0.0);
            rule.clock(1_000L + passed);
        }
        assertFalse(rule.removed(5, 1L, A, L, false));
        rule.player(0.0, 64.0, 0.0);
        rule.clock(2_800L);
        assertTrue(rule.removed(6, 1L, B, L, false));

        StayPut sparse = new StayPut(new RecordingOutcomes());
        sparse.setting(true);
        sparse.started();
        for (int packet = 0; packet < 18; packet++) {
            sparse.player(0.0, 64.0, 0.0);
            sparse.clock(1_000L + 100L * packet);
        }
        assertFalse(sparse.removed(5, 1L, A, L, false));
        sparse.player(0.0, 64.0, 0.0);
        sparse.clock(2_800L);
        assertTrue(sparse.removed(6, 1L, B, L, false));
    }

    @Test
    void theTimerStartsAtTheFirstPacketAfterTheAnchor() {
        rule.setting(true);
        rule.started();
        rule.clock(1_000L);
        for (long gameTime = 1_020L; gameTime <= 2_800L; gameTime += 20L) {
            rule.player(0.0, 64.0, 0.0);
            rule.clock(gameTime);
        }
        assertFalse(rule.removed(5, 1L, A, L, false));
        rule.player(0.0, 64.0, 0.0);
        rule.clock(2_820L);
        assertTrue(rule.removed(6, 1L, B, L, false));
    }

    @Test
    void aStepBackRestarts() {
        stay(rule);
        for (int run = 0; run < 10; run++) {
            clockedRun(rule, 0.0, 64.0, 0.0);
        }
        assertTrue(rule.removed(5, 1L, A, L, false));
        rule.player(0.0, 64.0, 0.0);
        rule.clock(lastClock());
        assertNothingYet();
        rule.clock(lastClock() - 1L);
        assertEquals(Collections.singletonList("unused 5/1"), outcomes.calls);
        assertFalse(rule.removed(6, 1L, B, L, false));
    }

    @Test
    void aJumpPastTwoHundredRestarts() {
        stay(rule);
        long last = lastClock();
        assertTrue(rule.removed(5, 1L, A, L, false));
        rule.player(0.0, 64.0, 0.0);
        rule.clock(last + 200L);
        assertNothingYet();
        assertTrue(rule.removed(6, 1L, B, L, false));
        rule.player(0.0, 64.0, 0.0);
        rule.clock(last + 401L);
        assertEquals(Arrays.asList("unused 5/1", "unused 6/1"), outcomes.calls);
        assertFalse(rule.removed(7, 1L, C, L, false));
    }

    @Test
    void aReadInsideTheEightBlocksIsNoRestart() {
        stay(rule);
        assertTrue(rule.removed(5, 1L, A, L, false));
        rule.player(3.0, 64.0, 0.0);
        assertNothingYet();
        assertTrue(rule.removed(6, 1L, B, L, false));
    }

    @Test
    void aMovePastEightBlocksWhileOffEarnsNoSign() {
        stay(rule);
        rule.setting(false);
        assertFalse(rule.removed(5, 1L, A, L, false));
        rule.player(0.0, 64.0, 9.0);
        rule.spawned(A);
        rule.setting(true);
        waitAt(rule, 0.0, 64.0, 9.0);
        assertTrue(rule.removed(5, 2L, A, L, false));
    }

    @Test
    void theFirstKnownPlaceSetsTheAnchorInAnyState() {
        rule.setting(false);
        rule.started();
        rule.player(-5.0, 0.0, 0.0);
        rule.hidden(A);
        rule.player(4.0, 0.0, 0.0);
        rule.spawned(A);
        rule.setting(true);
        waitAt(rule, 4.0, 0.0, 0.0);
        assertTrue(rule.removed(5, 1L, A, L, false));
    }

    @Test
    void withNoTimePacketNothingIsEverMarked() {
        rule.setting(true);
        rule.started();
        for (int run = 0; run < 2_000; run++) {
            run();
        }
        assertFalse(rule.removed(5, 1L, A, L, false));
        waitAt(rule, 0.0, 64.0, 0.0);
        assertTrue(rule.removed(6, 1L, B, L, false));
    }

    @Test
    void whileNoPlayerIsRead() {
        stay(rule);
        assertTrue(rule.removed(5, 1L, A, L, false));
        hold();
        assertTrue(rule.removed(6, 1L, B, L, false));
        rule.noPlayer();
        assertEquals(Arrays.asList("unused 5/1", "unused 6/1"), outcomes.calls);
        for (long passed = 0L; passed <= 1_800L; passed += 20L) {
            rule.noPlayer();
            rule.clock(time);
            time += 20L;
        }
        assertFalse(rule.removed(7, 1L, C, L, false));
        rule.player(5.0, 64.0, 0.0);
        assertFalse(rule.removed(8, 1L, D, L, false));
        waitAt(rule, 5.0, 64.0, 0.0);
        rule.player(9.0, 64.0, 0.0);
        assertTrue(rule.removed(9, 1L, E, L, false));
    }

    @Test
    void whileTheSettingIsOff() {
        stay(rule);
        assertTrue(rule.removed(5, 1L, A, L, false));
        hold();
        assertTrue(rule.removed(6, 1L, B, L, false));
        rule.setting(false);
        assertEquals(Arrays.asList("unused 5/1", "unused 6/1"), outcomes.calls);
        waitAt(rule, 0.0, 64.0, 0.0);
        assertFalse(rule.removed(7, 1L, C, L, false));
        rule.setting(true);
        assertFalse(rule.removed(8, 1L, D, L, false));
        waitAt(rule, 0.0, 64.0, 0.0);
        assertTrue(rule.removed(9, 1L, E, L, false));
    }

    @Test
    void untilTheStartIsAdopted() {
        rule.setting(true);
        waitAt(rule, 0.0, 64.0, 0.0);
        assertFalse(rule.removed(5, 1L, A, L, false));
        rule.player(5.0, 64.0, 0.0);
        rule.started();
        assertFalse(rule.removed(6, 1L, B, L, false));
        waitAt(rule, 5.0, 64.0, 0.0);
        rule.player(9.0, 64.0, 0.0);
        assertTrue(rule.removed(7, 1L, C, L, false));
    }

    @Test
    void withoutTheStartNothingIsEverMarked() {
        rule.setting(true);
        waitAt(rule, 0.0, 64.0, 0.0);
        waitAt(rule, 0.0, 64.0, 0.0);
        assertFalse(rule.removed(5, 1L, A, L, false));
        rule.started();
        waitAt(rule, 0.0, 64.0, 0.0);
        assertTrue(rule.removed(6, 1L, B, L, false));
    }

    @Test
    void aRestartTakesTheMarksOffAndZeroesTheTimer() {
        stay(rule);
        assertTrue(rule.removed(5, 1L, A, L, false));
        hold();
        assertTrue(rule.removed(6, 1L, B, L, false));
        rule.restart();
        assertEquals(Arrays.asList("unused 5/1", "unused 6/1"), outcomes.calls);
        assertFalse(rule.removed(7, 1L, C, L, false));
        waitAt(rule, 0.0, 64.0, 0.0);
        assertTrue(rule.removed(8, 1L, D, L, false));
    }

    @Test
    void theEndOfOneOffReasonRestartsWhileAnotherHolds() {
        stay(rule);
        rule.setting(false);
        assertFalse(rule.removed(5, 1L, A, L, false));
        rule.noPlayer();
        rule.noPlayer();
        run();
        run();
        rule.spawned(A);
        rule.setting(true);
        waitAt(rule, 0.0, 64.0, 0.0);
        assertTrue(rule.removed(5, 2L, A, L, false));
    }

    @Test
    void aDownloadStartedWithTheSettingOffCanBeSwitchedOn() {
        rule.setting(false);
        rule.started();
        waitAt(rule, 0.0, 64.0, 0.0);
        assertFalse(rule.removed(5, 1L, A, L, false));
        rule.setting(true);
        assertFalse(rule.removed(6, 1L, B, L, false));
        waitAt(rule, 0.0, 64.0, 0.0);
        assertTrue(rule.removed(7, 1L, C, L, false));
    }

    @Test
    void aSwitchOffAndOnRestartsTheWaitWhereThePlayerStands() {
        stay(rule);
        rule.player(5.0, 64.0, 0.0);
        rule.setting(false);
        rule.setting(true);
        waitAt(rule, 5.0, 64.0, 0.0);
        rule.player(9.0, 64.0, 0.0);
        assertTrue(rule.removed(5, 1L, A, L, false));
    }

    @Test
    void aListedMobRemovedAfterTheWaitIsDroppedAfterTheSettleRuns() {
        assertEquals(20, StayPut.SETTLE_RUNS);
        stay(rule);
        long last = lastClock();
        assertTrue(rule.removed(5, 1L, A, L, false));
        for (long passed = 20L; passed <= 80L; passed += 20L) {
            run();
            rule.clock(last + passed);
        }
        run();
        rule.clock(last + 100L);
        for (int run = 1; run < StayPut.SETTLE_RUNS; run++) {
            run();
        }
        assertNothingYet();
        run();
        assertEquals(Collections.singletonList("drop 5/1 " + A), outcomes.calls);
        settleRunsBut(0);
        assertEquals(Collections.singletonList("drop 5/1 " + A), outcomes.calls);
    }

    @Test
    void aBurstInOneRunDropsNothingInThatRun() {
        stay(rule);
        long last = lastClock();
        run();
        assertTrue(rule.removed(5, 1L, A, L, false));
        rule.clock(last + 50L);
        rule.clock(last + 100L);
        assertNothingYet();
        settleRunsBut(1);
        assertNothingYet();
        run();
        assertEquals(Collections.singletonList("drop 5/1 " + A), outcomes.calls);
    }

    @Test
    void anOffReadInsideTheSettleRunsKeepsTheMob() {
        stay(rule);
        assertTrue(rule.removed(5, 1L, A, L, false));
        hold();
        run();
        run();
        rule.noPlayer();
        assertEquals(Collections.singletonList("unused 5/1"), outcomes.calls);
        settleRunsBut(0);
        settleRunsBut(0);
        assertEquals(Collections.singletonList("unused 5/1"), outcomes.calls);
    }

    @Test
    void aLeaveReadAtTheDropsOwnRunKeepsTheMob() {
        stay(rule);
        assertTrue(rule.removed(5, 1L, A, L, false));
        hold();
        settleRunsBut(1);
        assertNothingYet();
        rule.player(9.0, 64.0, 0.0);
        assertEquals(Collections.singletonList("unused 5/1"), outcomes.calls);
        settleRunsBut(0);
        assertEquals(Collections.singletonList("unused 5/1"), outcomes.calls);
    }

    @Test
    void aMobShownAgainInsideTheSettleRunsIsKept() {
        stay(rule);
        assertTrue(rule.removed(5, 1L, A, L, false));
        hold();
        settleRunsBut(5);
        rule.spawned(A);
        assertEquals(Collections.singletonList("unused 5/1"), outcomes.calls);
        settleRunsBut(0);
        assertEquals(Collections.singletonList("unused 5/1"), outcomes.calls);
    }

    @Test
    void closeInsideTheSettleRunsKeepsTheMob() {
        stay(rule);
        assertTrue(rule.removed(5, 1L, A, L, false));
        hold();
        settleRunsBut(5);
        rule.close();
        assertEquals(Collections.singletonList("unused 5/1"), outcomes.calls);
        settleRunsBut(0);
        assertEquals(Collections.singletonList("unused 5/1"), outcomes.calls);
    }

    @Test
    void anUnlistedMobIsNeverMarked() {
        stay(rule);
        assertFalse(rule.removed(5, 1L, A, 0, false));
        assertTrue(rule.removed(6, 1L, B, L, false));
    }

    @Test
    void aKeepSignIsNeverMarked() {
        stay(rule);
        assertFalse(rule.removed(5, 1L, A, L | StayPut.KEEP_SIGN, false));
        assertTrue(rule.removed(6, 1L, B, L, false));
    }

    @Test
    void aRidingMobIsNeverMarked() {
        stay(rule);
        assertFalse(rule.removed(5, 1L, A, L, true));
        assertTrue(rule.removed(6, 1L, B, L, false));
    }

    @Test
    void aRemovalBeforeTheWaitHasRunIsNotMarked() {
        rule.setting(true);
        rule.started();
        for (long passed = 0L; passed < 1_800L; passed += 20L) {
            clockedRun(rule, 0.0, 64.0, 0.0);
        }
        assertFalse(rule.removed(5, 1L, A, L, false));
        clockedRun(rule, 0.0, 64.0, 0.0);
        assertTrue(rule.removed(6, 1L, B, L, false));
    }

    @Test
    void aMarkIsTakenOffWhenTheMobIsShownAgain() {
        stay(rule);
        assertTrue(rule.removed(5, 1L, A, L, false));
        rule.spawned(B);
        assertNothingYet();
        rule.spawned(A);
        assertEquals(Collections.singletonList("unused 5/1"), outcomes.calls);
        hold();
        settleRunsBut(0);
        assertEquals(Collections.singletonList("unused 5/1"), outcomes.calls);
    }

    @Test
    void aMarkedBatShownAgainIsKept() {
        stay(rule);
        assertTrue(rule.removed(5, 1L, A, L | StayPut.NO_RETURN_SIGN, false));
        rule.spawned(A);
        assertEquals(Collections.singletonList("unused 5/1"), outcomes.calls);
        hold();
        settleRunsBut(0);
        assertEquals(Collections.singletonList("unused 5/1"), outcomes.calls);
    }

    @Test
    void aDrainedMarkIsForgottenSilently() {
        stay(rule);
        assertTrue(rule.removed(5, 1L, A, L, false));
        assertTrue(rule.removed(6, 1L, B, L, false));
        rule.forget(6, 2L);
        rule.forget(5, 1L);
        hold();
        settleRunsBut(0);
        rule.restart();
        rule.close();
        assertEquals(Collections.singletonList("drop 6/1 " + B), outcomes.calls);
    }

    @Test
    void closeKeepsEveryPendingMark() {
        stay(rule);
        assertTrue(rule.removed(5, 1L, A, L, false));
        hold();
        assertTrue(rule.removed(6, 1L, B, L, false));
        rule.close();
        assertEquals(Arrays.asList("unused 5/1", "unused 6/1"), outcomes.calls);
    }

    @Test
    void aBurstOfTimePacketsEndsTheHoldOnceAndOnTime() {
        stay(rule);
        long last = lastClock();
        assertTrue(rule.removed(5, 1L, A, L, false));
        run();
        rule.clock(last + 10L);
        rule.clock(last + 30L);
        rule.clock(last + 99L);
        run();
        rule.clock(last + 100L);
        rule.clock(last + 101L);
        run();
        rule.clock(last + 120L);
        settleRunsBut(2);
        assertNothingYet();
        run();
        assertEquals(Collections.singletonList("drop 5/1 " + A), outcomes.calls);
        settleRunsBut(0);
        assertEquals(Collections.singletonList("drop 5/1 " + A), outcomes.calls);
    }

    @Test
    void anExtraTimePacketBeforeTheRemovalMovesTheHoldsStart() {
        stay(rule);
        long last = lastClock();
        run();
        rule.clock(last + 15L);
        assertTrue(rule.removed(5, 1L, A, L, false));
        run();
        rule.clock(last + 100L);
        run();
        rule.clock(last + 115L);
        settleRunsBut(1);
        assertNothingYet();
        run();
        assertEquals(Collections.singletonList("drop 5/1 " + A), outcomes.calls);
    }

    @Test
    void aMobShownAgainWithNoRestartIsNeverMarkedAgain() {
        rule.setting(true);
        rule.started();
        run();
        assertFalse(rule.removed(5, 1L, A, L, false));
        for (int run = 0; run < 10; run++) {
            clockedRun(rule, 0.0, 64.0, 0.0);
        }
        rule.spawned(A);
        waitAt(rule, 0.0, 64.0, 0.0);
        assertFalse(rule.removed(5, 2L, A, L, false));
        assertTrue(rule.removed(6, 1L, B, L, false));
    }

    @Test
    void aMobShownAgainAfterRestartCarriesNoSign() {
        rule.setting(true);
        rule.started();
        for (int run = 0; run < 10; run++) {
            clockedRun(rule, 0.0, 64.0, 0.0);
        }
        assertFalse(rule.removed(5, 1L, A, L, false));
        rule.restart();
        rule.spawned(A);
        waitAt(rule, 0.0, 64.0, 0.0);
        assertTrue(rule.removed(5, 2L, A, L, false));
    }

    @Test
    void theSignOutlastsRestarts() {
        rule.setting(true);
        rule.started();
        run();
        assertFalse(rule.removed(5, 1L, A, L, false));
        rule.spawned(A);
        rule.restart();
        waitAt(rule, 0.0, 64.0, 0.0);
        assertFalse(rule.removed(5, 2L, A, L, false));
        assertTrue(rule.removed(6, 1L, B, L, false));
    }

    @Test
    void aBatShownAgainCarriesNoSign() {
        rule.setting(true);
        rule.started();
        run();
        assertFalse(rule.removed(5, 1L, A, L | StayPut.NO_RETURN_SIGN, false));
        rule.spawned(A);
        waitAt(rule, 0.0, 64.0, 0.0);
        assertTrue(rule.removed(5, 2L, A, L | StayPut.NO_RETURN_SIGN, false));
    }

    @Test
    void aSeededMobHiddenAndShownCarriesTheSign() {
        rule.setting(true);
        rule.started();
        run();
        rule.hidden(A);
        rule.spawned(A);
        waitAt(rule, 0.0, 64.0, 0.0);
        assertFalse(rule.removed(5, 1L, A, L, false));
        assertTrue(rule.removed(6, 1L, B, L, false));
    }

    @Test
    void aMobHiddenBeforeTheStartCarriesNoSign() {
        rule.setting(true);
        run();
        rule.hidden(A);
        rule.started();
        rule.spawned(A);
        waitAt(rule, 0.0, 64.0, 0.0);
        assertTrue(rule.removed(5, 1L, A, L, false));
    }

    @Test
    void theSignIsEarnedWhileTheRuleIsOff() {
        stay(rule);
        rule.setting(false);
        assertFalse(rule.removed(5, 1L, A, L, false));
        rule.spawned(A);
        rule.setting(true);
        waitAt(rule, 0.0, 64.0, 0.0);
        assertFalse(rule.removed(5, 2L, A, L, false));
        assertTrue(rule.removed(6, 1L, B, L, false));
    }

    @Test
    void aMobShownAgainAfterItsOwnDropCarriesTheSign() {
        stay(rule);
        assertTrue(rule.removed(5, 1L, A, L, false));
        hold();
        settleRunsBut(0);
        assertEquals(Collections.singletonList("drop 5/1 " + A), outcomes.calls);
        rule.spawned(A);
        hold();
        assertFalse(rule.removed(5, 2L, A, L, false));
        assertTrue(rule.removed(6, 1L, B, L, false));
    }

    @Test
    void theOldestNoteLeavesPastTheBound() {
        StayPut bounded = new StayPut(outcomes, 2);
        bounded.setting(true);
        bounded.started();
        bounded.player(0.0, 64.0, 0.0);
        assertFalse(bounded.removed(5, 1L, A, L, false));
        assertFalse(bounded.removed(6, 1L, B, L, false));
        assertFalse(bounded.removed(7, 1L, C, L, false));
        bounded.spawned(A);
        bounded.spawned(B);
        bounded.spawned(C);
        waitAt(bounded, 0.0, 64.0, 0.0);
        assertTrue(bounded.removed(5, 2L, A, L, false));
        assertFalse(bounded.removed(6, 2L, B, L, false));
        assertFalse(bounded.removed(7, 2L, C, L, false));
    }

    @Test
    void theOldestSignLeavesPastTheBound() {
        StayPut bounded = new StayPut(outcomes, 2);
        bounded.setting(true);
        bounded.started();
        bounded.player(0.0, 64.0, 0.0);
        assertFalse(bounded.removed(5, 1L, A, L, false));
        bounded.spawned(A);
        assertFalse(bounded.removed(6, 1L, B, L, false));
        bounded.spawned(B);
        assertFalse(bounded.removed(7, 1L, C, L, false));
        bounded.spawned(C);
        waitAt(bounded, 0.0, 64.0, 0.0);
        assertTrue(bounded.removed(5, 2L, A, L, false));
        assertFalse(bounded.removed(6, 2L, B, L, false));
        assertFalse(bounded.removed(7, 2L, C, L, false));
    }

    private static final class RecordingOutcomes implements StayPut.Outcomes {
        final List<String> calls = new ArrayList<>();

        @Override
        public void drop(int id, long spawnNumber, UUID uuid) {
            calls.add("drop " + id + "/" + spawnNumber + " " + uuid);
        }

        @Override
        public void unused(int id, long spawnNumber) {
            calls.add("unused " + id + "/" + spawnNumber);
        }
    }
}
