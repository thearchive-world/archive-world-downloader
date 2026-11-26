// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;

class EntityStreamEventTest {
    private static final UUID ID = new UUID(1L, 2L);
    private static final ItemFacts FACTS = new ItemFacts("home", 1.5, 64.0, -2.5, "pebble", 12);
    private static final BooleanSupplier ACCEPTING = () -> true;

    private static EntityStreamEvent itemRemoval() {
        return EntityStreamEvent.removed(8, 4L, ID, false, false, 1.0f, false, false, false, FACTS, 6L, ACCEPTING, 3L);
    }

    @Test
    void aSpawnCarriesItsIdentityAndNothingTheStreamShowedLater() {
        EntityStreamEvent event = EntityStreamEvent.spawned(7, 3L, ID);
        assertEquals(EntityStreamEvent.Type.SPAWNED, event.type());
        assertEquals(7, event.id());
        assertEquals(3L, event.spawnNumber());
        assertEquals(ID, event.uuid());
        assertFalse(event.endSignal());
        assertFalse(event.burstSignal());
        assertTrue(Float.isNaN(event.health()));
    }

    @Test
    void aRemovalCarriesWhatTheStreamShowed() {
        EntityStreamEvent event = EntityStreamEvent.removed(8, 4L, ID, true, false, 0.0f, false, false, false, null, 0L,
                null, 0L);
        assertEquals(EntityStreamEvent.Type.REMOVED, event.type());
        assertEquals(8, event.id());
        assertEquals(4L, event.spawnNumber());
        assertEquals(ID, event.uuid());
        assertTrue(event.endSignal());
        assertFalse(event.burstSignal());
        assertEquals(0.0f, event.health());
        assertTrue(EntityStreamEvent.removed(8, 4L, ID, false, true, 2.5f, false, false, false, null, 0L, null, 0L)
                .burstSignal());
        assertEquals(2.5f,
                EntityStreamEvent.removed(8, 4L, ID, false, true, 2.5f, false, false, false, null, 0L, null, 0L)
                        .health());
    }

    @Test
    void aRemovalCarriesItsTakeSigns() {
        EntityStreamEvent neither = EntityStreamEvent.removed(8, 4L, ID, false, false, 1.0f, false, false, false, null,
                0L, null, 0L);
        assertFalse(neither.takenRightBefore());
        assertFalse(neither.takenLate());
        EntityStreamEvent rightBefore = EntityStreamEvent.removed(8, 4L, ID, false, false, 1.0f, true, false, false,
                null, 0L, null, 0L);
        assertTrue(rightBefore.takenRightBefore());
        assertFalse(rightBefore.takenLate());
        EntityStreamEvent late = EntityStreamEvent.removed(8, 4L, ID, false, false, 1.0f, false, true, false, null, 0L,
                null, 0L);
        assertFalse(late.takenRightBefore());
        assertTrue(late.takenLate());
        EntityStreamEvent both = EntityStreamEvent.removed(8, 4L, ID, false, false, 1.0f, true, true, false, null, 0L,
                null, 0L);
        assertTrue(both.takenRightBefore());
        assertTrue(both.takenLate());
    }

    @Test
    void aSpawnCarriesNoTakeSign() {
        EntityStreamEvent event = EntityStreamEvent.spawned(7, 3L, ID);
        assertFalse(event.takenRightBefore());
        assertFalse(event.takenLate());
    }

    @Test
    void aRemovalWithFactsIsPendingUntilAnswered() {
        EntityStreamEvent event = itemRemoval();
        assertEquals(EntityStreamEvent.HOPPER_PENDING, event.hopper());
        assertSame(FACTS, event.facts());
        assertEquals(6L, event.timeCount());
        assertSame(ACCEPTING, event.accepting());
        assertEquals(3L, event.builtAt());
    }

    @Test
    void aRemovalWithoutFactsIsNoHopper() {
        EntityStreamEvent event = EntityStreamEvent.removed(8, 4L, ID, false, false, 1.0f, false, false, false, null,
                6L, ACCEPTING, 0L);
        assertNull(event.facts());
        assertEquals(EntityStreamEvent.HOPPER_NONE, event.hopper());
        event.answerHopper(true);
        assertEquals(EntityStreamEvent.HOPPER_NONE, event.hopper());
    }

    @Test
    void theFirstHopperAnswerStands() {
        EntityStreamEvent atHopper = itemRemoval();
        atHopper.answerHopper(true);
        atHopper.answerHopper(false);
        assertEquals(EntityStreamEvent.HOPPER_AT, atHopper.hopper());
        EntityStreamEvent noHopper = itemRemoval();
        noHopper.answerHopper(false);
        noHopper.answerHopper(true);
        assertEquals(EntityStreamEvent.HOPPER_NONE, noHopper.hopper());
    }

    @Test
    void aRiseCarriesItsCounts() {
        EntityStreamEvent event = EntityStreamEvent.rose(8, 4L, FACTS, 5, 7L);
        assertEquals(EntityStreamEvent.Type.ROSE, event.type());
        assertEquals(8, event.id());
        assertEquals(4L, event.spawnNumber());
        assertSame(FACTS, event.facts());
        assertEquals(5, event.previousCount());
        assertEquals(7L, event.timeCount());
        assertEquals(EntityStreamEvent.HOPPER_NONE, event.hopper());
    }

    @Test
    void anEmptyingCarriesTheCountBeforeTheTake() {
        EntityStreamEvent event = EntityStreamEvent.emptied(8, 4L, FACTS, 7L);
        assertEquals(EntityStreamEvent.Type.EMPTIED, event.type());
        assertEquals(8, event.id());
        assertEquals(4L, event.spawnNumber());
        assertSame(FACTS, event.facts());
        assertEquals(7L, event.timeCount());
        assertEquals(EntityStreamEvent.HOPPER_NONE, event.hopper());
    }

    @Test
    void aTimedEventCarriesItsCountAndItsGameTime() {
        EntityStreamEvent event = EntityStreamEvent.timed(9L, 24_000L);
        assertEquals(EntityStreamEvent.Type.TIMED, event.type());
        assertEquals(9L, event.timeCount());
        assertEquals(24_000L, event.gameTime());
        assertNull(event.facts());
        assertEquals(EntityStreamEvent.HOPPER_NONE, event.hopper());
    }

    @Test
    void aRemovalCarriesItsRidingAnswer() {
        assertTrue(EntityStreamEvent.removed(8, 4L, ID, false, false, 1.0f, false, false, true, null, 0L, null, 0L)
                .riding());
        assertFalse(EntityStreamEvent.removed(8, 4L, ID, false, false, 1.0f, false, false, false, null, 0L, null, 0L)
                .riding());
        assertFalse(EntityStreamEvent.spawned(7, 3L, ID).riding());
    }

    @Test
    void aRestartEventHasItsOwnType() {
        EntityStreamEvent event = EntityStreamEvent.restart();
        assertEquals(EntityStreamEvent.Type.RESTART, event.type());
        assertNull(event.facts());
        assertEquals(EntityStreamEvent.HOPPER_NONE, event.hopper());
    }

    @Test
    void aStartedEventHasItsOwnType() {
        EntityStreamEvent event = EntityStreamEvent.started();
        assertEquals(EntityStreamEvent.Type.STARTED, event.type());
        assertNull(event.facts());
        assertEquals(EntityStreamEvent.HOPPER_NONE, event.hopper());
    }

    @Test
    void aHiddenEventCarriesItsUuid() {
        EntityStreamEvent event = EntityStreamEvent.hidden(ID);
        assertEquals(EntityStreamEvent.Type.HIDDEN, event.type());
        assertEquals(ID, event.uuid());
        assertNull(event.facts());
        assertEquals(EntityStreamEvent.HOPPER_NONE, event.hopper());
    }

    @Test
    void aSpawnIsNoHopper() {
        assertEquals(EntityStreamEvent.HOPPER_NONE, EntityStreamEvent.spawned(7, 3L, ID).hopper());
    }

    @Test
    void aCartAtHopperAfterTheMarkerFoundNoneIsAtHopper() {
        EntityStreamEvent markerFirst = itemRemoval();
        markerFirst.answerHopper(false);
        markerFirst.openCartWait();
        markerFirst.closeCartWait(true);
        assertEquals(EntityStreamEvent.HOPPER_AT, markerFirst.hopper());
        EntityStreamEvent cartFirst = itemRemoval();
        cartFirst.openCartWait();
        cartFirst.closeCartWait(true);
        cartFirst.answerHopper(false);
        assertEquals(EntityStreamEvent.HOPPER_AT, cartFirst.hopper());
    }

    @Test
    void theMarkerAtHopperWithWaitOpenIsAtHopper() {
        EntityStreamEvent event = itemRemoval();
        event.openCartWait();
        event.answerHopper(true);
        assertEquals(EntityStreamEvent.HOPPER_AT, event.hopper());
        event.closeCartWait(false);
        assertEquals(EntityStreamEvent.HOPPER_AT, event.hopper());
    }

    @Test
    void anAnsweredMarkerWithWaitOpenIsPending() {
        EntityStreamEvent event = itemRemoval();
        event.answerHopper(false);
        event.openCartWait();
        event.openCartWait();
        assertEquals(EntityStreamEvent.HOPPER_PENDING, event.hopper());
        event.closeCartWait(false);
        assertEquals(EntityStreamEvent.HOPPER_PENDING, event.hopper(), "one of the two waits is still open");
        event.closeCartWait(false);
        assertEquals(EntityStreamEvent.HOPPER_NONE, event.hopper());
        EntityStreamEvent unanswered = itemRemoval();
        unanswered.openCartWait();
        unanswered.closeCartWait(false);
        assertEquals(EntityStreamEvent.HOPPER_PENDING, unanswered.hopper(), "the marker has not answered");
    }

    @Test
    void giveUpReturnsTheFinalVerdictAndLaterAnswersChangeNothing() {
        EntityStreamEvent waiting = itemRemoval();
        waiting.openCartWait();
        assertEquals(EntityStreamEvent.HOPPER_NONE, waiting.giveUp());
        waiting.answerHopper(true);
        waiting.closeCartWait(true);
        waiting.openCartWait();
        assertEquals(EntityStreamEvent.HOPPER_NONE, waiting.hopper());
        assertEquals(EntityStreamEvent.HOPPER_NONE, waiting.giveUp());
        EntityStreamEvent markerAt = itemRemoval();
        markerAt.answerHopper(true);
        assertEquals(EntityStreamEvent.HOPPER_AT, markerAt.giveUp());
        EntityStreamEvent cartAt = itemRemoval();
        cartAt.openCartWait();
        cartAt.openCartWait();
        cartAt.closeCartWait(true);
        assertEquals(EntityStreamEvent.HOPPER_AT, cartAt.giveUp());
        cartAt.closeCartWait(false);
        assertEquals(EntityStreamEvent.HOPPER_AT, cartAt.hopper());
        EntityStreamEvent unanswered = itemRemoval();
        assertEquals(EntityStreamEvent.HOPPER_NONE, unanswered.giveUp());
        assertEquals(EntityStreamEvent.HOPPER_NONE, unanswered.hopper());
    }

    @Test
    void markerPendingIsFalseOnceTheMarkerAnsweredOrTheEventClosed() {
        EntityStreamEvent answered = itemRemoval();
        answered.openCartWait();
        assertTrue(answered.markerPending());
        answered.answerHopper(false);
        assertFalse(answered.markerPending());
        EntityStreamEvent closed = itemRemoval();
        closed.giveUp();
        assertFalse(closed.markerPending());
        assertFalse(
                EntityStreamEvent.removed(8, 4L, ID, false, false, 1.0f, false, false, false, null, 6L, ACCEPTING, 0L)
                        .markerPending());
        assertFalse(EntityStreamEvent.spawned(7, 3L, ID).markerPending());
    }

    @Test
    void markerAnsweredReadsTheFrozenState() {
        EntityStreamEvent unanswered = itemRemoval();
        assertFalse(unanswered.markerAnswered());
        unanswered.openCartWait();
        unanswered.giveUp();
        unanswered.answerHopper(false);
        assertFalse(unanswered.markerAnswered(), "an answer after the give-up is not taken");
        EntityStreamEvent answered = itemRemoval();
        answered.answerHopper(true);
        answered.giveUp();
        assertTrue(answered.markerAnswered());
        EntityStreamEvent answeredNone = itemRemoval();
        answeredNone.answerHopper(false);
        assertTrue(answeredNone.markerAnswered());
    }
}
