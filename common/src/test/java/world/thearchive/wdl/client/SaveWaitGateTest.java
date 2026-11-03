// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import world.thearchive.wdl.core.CaptureState;
import world.thearchive.wdl.core.SaveStage;

class SaveWaitGateTest {
    private static final long T0 = 1_700_000_000_000L;

    private static SaveWaitGate<String> armed() {
        SaveWaitGate<String> gate = new SaveWaitGate<>();
        gate.armIfSaving(CaptureState.SAVING);
        return gate;
    }

    @Test
    void neverHoldsWithoutLeaving() {
        SaveWaitGate<String> gate = new SaveWaitGate<>();
        assertFalse(gate.holds(CaptureState.SAVING, SaveStage.WRITING_CHUNKS),
                "a gate nobody armed lets every screen through");
    }

    @Test
    void holdsAfterLeavingWhileSaving() {
        SaveWaitGate<String> gate = armed();
        assertTrue(gate.holds(CaptureState.SAVING, SaveStage.WRITING_CHUNKS), "chunk writing holds");
        assertTrue(gate.holds(CaptureState.SAVING, SaveStage.WRITING_MAPS), "map writing holds");
    }

    @Test
    void armingOutsideSavingDoesNothing() {
        SaveWaitGate<String> gate = new SaveWaitGate<>();
        gate.armIfSaving(CaptureState.RECORDING);
        gate.armIfSaving(CaptureState.IDLE);
        assertFalse(gate.holds(CaptureState.SAVING, SaveStage.WRITING_CHUNKS), "only a leave while saving arms");
    }

    @Test
    void letsGoAtTheZip() {
        SaveWaitGate<String> gate = armed();
        assertFalse(gate.holds(CaptureState.SAVING, SaveStage.COMPRESSING), "compressing lets go");
        assertFalse(gate.holds(CaptureState.SAVING, SaveStage.WRITING_CHUNKS), "letting go disarms for good");
    }

    @Test
    void letsGoWhenTheStateLeavesSaving() {
        SaveWaitGate<String> gate = armed();
        assertFalse(gate.holds(CaptureState.IDLE, SaveStage.NONE), "idle lets go");
        assertFalse(gate.holds(CaptureState.SAVING, SaveStage.WRITING_CHUNKS), "and stays let go");
    }

    @Test
    void neverHoldsWhileRestoring() {
        SaveWaitGate<String> gate = armed();
        assertFalse(gate.holds(CaptureState.RESTORING, SaveStage.NONE), "a restore is not a save");
    }

    @Test
    void remembersOnlyTheFirstTarget() {
        SaveWaitGate<String> gate = armed();
        gate.remember("kick");
        gate.remember("title");
        assertEquals("kick", gate.takeRemembered(), "the first target wins");
        assertNull(gate.takeRemembered(), "taking clears it");
    }

    @Test
    void aWaiverLastsForTheRestOfTheSave() {
        SaveWaitGate<String> gate = armed();
        gate.waive();
        assertFalse(gate.holds(CaptureState.SAVING, SaveStage.WRITING_CHUNKS), "a waived gate lets go");
        gate.armIfSaving(CaptureState.SAVING);
        assertFalse(gate.holds(CaptureState.SAVING, SaveStage.WRITING_CHUNKS), "a second leave keeps the waiver");
        gate.observe(CaptureState.IDLE);
        gate.armIfSaving(CaptureState.SAVING);
        assertTrue(gate.holds(CaptureState.SAVING, SaveStage.WRITING_CHUNKS), "the next save starts unwaived");
    }

    @Test
    void disarmingEndsOnlyThisHold() {
        SaveWaitGate<String> gate = armed();
        gate.disarm();
        assertFalse(gate.holds(CaptureState.SAVING, SaveStage.WRITING_CHUNKS), "a disarmed gate lets go");
        gate.armIfSaving(CaptureState.SAVING);
        assertTrue(gate.holds(CaptureState.SAVING, SaveStage.WRITING_CHUNKS), "the next leave in the save holds again");
    }

    @Test
    void aNewLeaveForgetsTheOldTarget() {
        SaveWaitGate<String> gate = armed();
        gate.remember("old");
        gate.armIfSaving(CaptureState.SAVING);
        assertNull(gate.takeRemembered(), "re-arming drops the old target");
    }

    @Test
    void skipClockStartsAtTheFirstReading() {
        SaveWaitGate<String> gate = armed();
        assertFalse(gate.skipOffered(SaveStage.NONE, 0f, T0), "the first reading starts the clock");
        assertFalse(gate.skipOffered(SaveStage.NONE, 0f, T0 + 9_999), "just short of the stall");
        assertTrue(gate.skipOffered(SaveStage.NONE, 0f, T0 + 10_000), "the stall is reached");
    }

    @Test
    void progressRestartsTheSkipClock() {
        SaveWaitGate<String> gate = armed();
        assertFalse(gate.skipOffered(SaveStage.NONE, 0f, T0));
        assertTrue(gate.skipOffered(SaveStage.NONE, 0f, T0 + 10_000));
        assertFalse(gate.skipOffered(SaveStage.WRITING_CHUNKS, 0.6f, T0 + 10_001), "a change restarts the clock");
        assertFalse(gate.skipOffered(SaveStage.WRITING_CHUNKS, 0.6f, T0 + 20_000), "just short again");
        assertTrue(gate.skipOffered(SaveStage.WRITING_CHUNKS, 0.6f, T0 + 20_001), "stalled again");
        assertFalse(gate.skipOffered(SaveStage.WRITING_MAPS, 0.6f, T0 + 20_002), "a stage change alone restarts it");
        assertFalse(gate.skipOffered(SaveStage.WRITING_MAPS, 0.6f, T0 + 30_001), "just short of the new stall");
        assertTrue(gate.skipOffered(SaveStage.WRITING_MAPS, 0.6f, T0 + 30_002), "stalled on the new stage");
    }

    @Test
    void aNewLeaveRestartsTheSkipClock() {
        SaveWaitGate<String> gate = armed();
        assertFalse(gate.skipOffered(SaveStage.NONE, 0f, T0));
        assertTrue(gate.skipOffered(SaveStage.NONE, 0f, T0 + 10_000));
        gate.armIfSaving(CaptureState.SAVING);
        assertFalse(gate.skipOffered(SaveStage.NONE, 0f, T0 + 10_000), "re-arming restarts the clock");
    }

    @Test
    void leavingSavingDisarms() {
        SaveWaitGate<String> gate = armed();
        gate.observe(CaptureState.IDLE);
        assertFalse(gate.holds(CaptureState.SAVING, SaveStage.WRITING_CHUNKS), "observing a state past saving disarms");
    }

    @Test
    void aProgressChangeAloneRestartsTheSkipClock() {
        SaveWaitGate<String> gate = armed();
        assertFalse(gate.skipOffered(SaveStage.WRITING_CHUNKS, 0.1f, T0));
        assertTrue(gate.skipOffered(SaveStage.WRITING_CHUNKS, 0.1f, T0 + 10_000));
        assertFalse(gate.skipOffered(SaveStage.WRITING_CHUNKS, 0.2f, T0 + 10_001), "progress alone restarts the clock");
        assertFalse(gate.skipOffered(SaveStage.WRITING_CHUNKS, 0.2f, T0 + 20_000), "just short of the new stall");
        assertTrue(gate.skipOffered(SaveStage.WRITING_CHUNKS, 0.2f, T0 + 20_001), "stalled at the new progress");
    }
}
