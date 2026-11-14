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
        return EntityStreamEvent.removed(1, 1L, new UUID(0L, 1L), endSignal, burstSignal, health);
    }

    @Test
    void aLivingEntityAnnouncedEndedAtZeroHealthCountsAsDeath() {
        assertEquals(Verdict.DEATH, RemovalRules.decide(Kind.LIVING, removed(true, false, 0.0f)));
        assertEquals(Verdict.DEATH, RemovalRules.decide(Kind.LIVING, removed(true, false, -0.0f)));
        assertEquals(Verdict.DEATH, RemovalRules.decide(Kind.LIVING, removed(true, false, -3.0f)));
    }

    @Test
    void aLivingEntityAnnouncedEndedWithHealthLeftIsKept() {
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.LIVING, removed(true, false, Float.MIN_VALUE)));
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.LIVING, removed(true, false, 20.0f)));
    }

    @Test
    void zeroHealthWithoutTheAnnouncementIsKept() {
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.LIVING, removed(false, false, 0.0f)));
    }

    @Test
    void healthNeverSyncedCountsAsAlive() {
        assertEquals(Verdict.KEEP,
                RemovalRules.decide(Kind.LIVING, removed(true, false, EntityStreamEvent.HEALTH_UNKNOWN)));
    }

    @Test
    void aBurstDoesNotEndTheLivingEntity() {
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.LIVING, removed(false, true, 0.0f)));
    }

    @Test
    void aThrownEntityAnnouncedEndedCountsAsProjectileEnd() {
        assertEquals(Verdict.PROJECTILE_END,
                RemovalRules.decide(Kind.THROWN, removed(true, false, EntityStreamEvent.HEALTH_UNKNOWN)));
        assertEquals(Verdict.PROJECTILE_END, RemovalRules.decide(Kind.THROWN, removed(true, false, 5.0f)));
    }

    @Test
    void aThrownEntityWithoutTheAnnouncementIsKept() {
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.THROWN, removed(false, false, 0.0f)));
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.THROWN, removed(false, true, 0.0f)));
    }

    @Test
    void aBurstFireworkCountsAsProjectileEnd() {
        assertEquals(Verdict.PROJECTILE_END,
                RemovalRules.decide(Kind.FIREWORK, removed(false, true, EntityStreamEvent.HEALTH_UNKNOWN)));
    }

    @Test
    void aFireworkWithoutTheBurstIsKept() {
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.FIREWORK, removed(false, false, 0.0f)));
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.FIREWORK, removed(true, false, 0.0f)));
    }

    @Test
    void anyOtherKindIsKeptWhateverTheStreamShowed() {
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.OTHER, removed(true, true, 0.0f)));
    }

    @Test
    void aSpawnNeverCountsAsDrop() {
        EntityStreamEvent spawn = EntityStreamEvent.spawned(1, 1L, new UUID(0L, 1L));
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.LIVING, spawn));
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.THROWN, spawn));
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.FIREWORK, spawn));
        assertEquals(Verdict.KEEP, RemovalRules.decide(Kind.OTHER, spawn));
    }
}
