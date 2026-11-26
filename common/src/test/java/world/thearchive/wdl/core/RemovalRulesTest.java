// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.UUID;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.core.RemovalRules.Kind;
import world.thearchive.wdl.core.RemovalRules.Verdict;

class RemovalRulesTest {
    private static EntityStreamEvent removed(boolean endSignal, boolean burstSignal, float health) {
        return EntityStreamEvent.removed(1, 1L, new UUID(0L, 1L), endSignal, burstSignal, health, false, false, false,
                null, 0L, null, 0L);
    }

    private static EntityStreamEvent answered(boolean takenRightBefore, boolean takenLate, boolean atHopper) {
        EntityStreamEvent event = EntityStreamEvent.removed(1, 1L, new UUID(0L, 1L), false, false,
                EntityStreamEvent.HEALTH_UNKNOWN, takenRightBefore, takenLate, false,
                new ItemFacts("home", 0.5, 64.0, 0.5, "pebble", 4), 1L, () -> true, 0L);
        event.answerHopper(atHopper);
        return event;
    }

    private static EntityStreamEvent atHopper(boolean takenRightBefore, boolean takenLate) {
        return answered(takenRightBefore, takenLate, true);
    }

    private static EntityStreamEvent taken(boolean takenRightBefore, boolean takenLate) {
        return EntityStreamEvent.removed(1, 1L, new UUID(0L, 1L), false, false, EntityStreamEvent.HEALTH_UNKNOWN,
                takenRightBefore, takenLate, false, null, 0L, null, 0L);
    }

    @Test
    void aLivingEntityAnnouncedEndedAtZeroHealthCountsAsDeath() {
        assertEquals(Verdict.DEATH, RemovalRules.decide(Kind.LIVING, removed(true, false, 0.0f), true));
        assertEquals(Verdict.DEATH, RemovalRules.decide(Kind.LIVING, removed(true, false, -0.0f), true));
        assertEquals(Verdict.DEATH, RemovalRules.decide(Kind.LIVING, removed(true, false, -3.0f), true));
    }

    @Test
    void aLivingEntityAnnouncedEndedWithHealthLeftIsKept() {
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.LIVING, removed(true, false, Float.MIN_VALUE), true));
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.LIVING, removed(true, false, 20.0f), true));
    }

    @Test
    void zeroHealthWithoutTheAnnouncementIsKept() {
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.LIVING, removed(false, false, 0.0f), true));
    }

    @Test
    void healthNeverSyncedCountsAsAlive() {
        assertEquals(Verdict.KEEP,
                RemovalRules.decide(Kind.LIVING, removed(true, false, EntityStreamEvent.HEALTH_UNKNOWN), true));
    }

    @Test
    void aBurstDoesNotEndTheLivingEntity() {
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.LIVING, removed(false, true, 0.0f), true));
    }

    @Test
    void aThrownEntityAnnouncedEndedCountsAsProjectileEnd() {
        assertEquals(Verdict.PROJECTILE_END,
                RemovalRules.decide(Kind.THROWN, removed(true, false, EntityStreamEvent.HEALTH_UNKNOWN), true));
        assertEquals(Verdict.PROJECTILE_END, RemovalRules.decide(Kind.THROWN, removed(true, false, 5.0f), true));
    }

    @Test
    void aThrownEntityWithoutTheAnnouncementIsKept() {
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.THROWN, removed(false, false, 0.0f), true));
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.THROWN, removed(false, true, 0.0f), true));
    }

    @Test
    void aBurstFireworkCountsAsProjectileEnd() {
        assertEquals(Verdict.PROJECTILE_END,
                RemovalRules.decide(Kind.FIREWORK, removed(false, true, EntityStreamEvent.HEALTH_UNKNOWN), true));
    }

    @Test
    void aFireworkWithoutTheBurstIsKept() {
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.FIREWORK, removed(false, false, 0.0f), true));
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.FIREWORK, removed(true, false, 0.0f), true));
    }

    @Test
    void anyOtherKindIsKeptWhateverTheStreamShowed() {
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.OTHER, removed(true, true, 0.0f), true));
    }

    @Test
    void aSpawnNeverCountsAsDrop() {
        EntityStreamEvent spawn = EntityStreamEvent.spawned(1, 1L, new UUID(0L, 1L));
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.LIVING, spawn, true));
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.THROWN, spawn, true));
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.FIREWORK, spawn, true));
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.OTHER, spawn, true));
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.ITEM, spawn, true));
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.ARROW, spawn, true));
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.XP_ORB, spawn, true));
    }

    @Test
    void anItemTakenRightBeforeIsPickup() {
        assertEquals(Verdict.PICKUP, RemovalRules.decide(Kind.ITEM, taken(true, false), true));
    }

    @Test
    void anItemTakenLateIsLatePickup() {
        assertEquals(Verdict.LATE_PICKUP, RemovalRules.decide(Kind.ITEM, taken(false, true), true));
    }

    @Test
    void anItemTakenBothWaysIsPickup() {
        assertEquals(Verdict.PICKUP, RemovalRules.decide(Kind.ITEM, taken(true, true), true));
    }

    @Test
    void anItemWithNeitherSignIsKept() {
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.ITEM, taken(false, false), true));
    }

    @Test
    void anArrowTakenRightBeforeIsPickup() {
        assertEquals(Verdict.PICKUP, RemovalRules.decide(Kind.ARROW, taken(true, false), true));
    }

    @Test
    void anArrowTakenLateIsLatePickup() {
        assertEquals(Verdict.LATE_PICKUP, RemovalRules.decide(Kind.ARROW, taken(false, true), true));
    }

    @Test
    void anArrowTakenBothWaysIsPickup() {
        assertEquals(Verdict.PICKUP, RemovalRules.decide(Kind.ARROW, taken(true, true), true));
    }

    @Test
    void anArrowWithNeitherSignIsKept() {
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.ARROW, taken(false, false), true));
    }

    @Test
    void anOrbTakenRightBeforeIsPickup() {
        assertEquals(Verdict.PICKUP, RemovalRules.decide(Kind.XP_ORB, taken(true, false), true));
        assertEquals(Verdict.PICKUP, RemovalRules.decide(Kind.XP_ORB, taken(true, true), true));
    }

    @Test
    void anOrbTakenLateIsKept() {
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.XP_ORB, taken(false, true), true));
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.XP_ORB, taken(false, false), true));
    }

    @Test
    void noKindIsDroppedByTakeWithoutThePickupRules() {
        for (Kind kind : Kind.values()) {
            assertEquals(Verdict.KEEP, RemovalRules.decide(kind, taken(true, false), false), kind.name());
            assertEquals(Verdict.KEEP, RemovalRules.decide(kind, taken(false, true), false), kind.name());
            assertEquals(Verdict.KEEP, RemovalRules.decide(kind, taken(true, true), false), kind.name());
        }
        EntityStreamEvent death = EntityStreamEvent.removed(1, 1L, new UUID(0L, 1L), true, false, 0.0f, true, true,
                false, null, 0L, null, 0L);
        assertEquals(Verdict.DEATH, RemovalRules.decide(Kind.LIVING, death, false));
    }

    @Test
    void aLivingEntityWithBothTakeSignsIsKept() {
        EntityStreamEvent event = EntityStreamEvent.removed(1, 1L, new UUID(0L, 1L), false, false, 20.0f, true, true,
                false, null, 0L, null, 0L);
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.LIVING, event, true));
    }

    @Test
    void anyOtherKindIsKeptWithBothTakeSigns() {
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.OTHER, taken(true, true), true));
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.THROWN, taken(true, true), true));
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.FIREWORK, taken(true, true), true));
    }

    @Test
    void anItemAtHopperIsHopperDrop() {
        assertEquals(Verdict.HOPPER, RemovalRules.decide(Kind.ITEM, atHopper(false, false), true));
    }

    @Test
    void aPickupWinsOverHopper() {
        assertEquals(Verdict.PICKUP, RemovalRules.decide(Kind.ITEM, atHopper(true, false), true));
        assertEquals(Verdict.PICKUP, RemovalRules.decide(Kind.ITEM, atHopper(true, true), true));
        assertEquals(Verdict.LATE_PICKUP, RemovalRules.decide(Kind.ITEM, atHopper(false, true), true));
    }

    @Test
    void anItemNotAtHopperIsKept() {
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.ITEM, answered(false, false, false), true));
        EntityStreamEvent pending = EntityStreamEvent.removed(1, 1L, new UUID(0L, 1L), false, false,
                EntityStreamEvent.HEALTH_UNKNOWN, false, false, false,
                new ItemFacts("home", 0.5, 64.0, 0.5, "pebble", 4), 1L, () -> true, 0L);
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.ITEM, pending, true));
    }

    @Test
    void noOtherKindReadsTheHopperAnswer() {
        for (Kind kind : Kind.values()) {
            if (kind == Kind.ITEM) {
                continue;
            }
            for (boolean rightBefore : new boolean[] { false, true }) {
                for (boolean late : new boolean[] { false, true }) {
                    assertEquals(RemovalRules.decide(kind, taken(rightBefore, late), true),
                            RemovalRules.decide(kind, atHopper(rightBefore, late), true), kind.name());
                }
            }
        }
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.ARROW, atHopper(false, false), true));
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.XP_ORB, atHopper(false, false), true));
    }

    @Test
    void theHopperRuleHoldsWithoutThePickupRules() {
        assertEquals(Verdict.HOPPER, RemovalRules.decide(Kind.ITEM, atHopper(false, false), false));
        assertEquals(Verdict.HOPPER, RemovalRules.decide(Kind.ITEM, atHopper(true, true), false));
    }
}
