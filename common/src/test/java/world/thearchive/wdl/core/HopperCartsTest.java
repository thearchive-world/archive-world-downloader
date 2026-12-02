// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.testsupport.HopperFixtures;

class HopperCartsTest {
    private static final String OVERWORLD = "minecraft:overworld";
    private static final String NETHER = "minecraft:the_nether";
    private static final double WIRE_STEP = 1.0 / 4096.0;

    private final HopperCarts carts = new HopperCarts();
    private final HopperRule rule = new HopperRule(HopperFixtures.AREA);

    @Test
    void aSpawnedCartReachesAnItemInItsArea() {
        carts.spawned(7, 1L, OVERWORLD, 10.5, 64.0, 20.5);
        assertTrue(carts.reaches(OVERWORLD, 10.5, 64.1, 20.5, rule));
        assertFalse(carts.reaches(OVERWORLD, 12.5, 64.1, 20.5, rule));
    }

    @Test
    void aMovedCartReachesFromItsNewPlace() {
        carts.spawned(7, 1L, OVERWORLD, 10.5, 64.0, 20.5);
        carts.moved(7, 1L, path(30.5, 64.0, 20.5), rule);
        assertTrue(carts.reaches(OVERWORLD, 30.5, 64.1, 20.5, rule));
        assertFalse(carts.reaches(OVERWORLD, 10.5, 64.1, 20.5, rule));
        carts.drop(7, 1L);
        assertFalse(carts.reaches(OVERWORLD, 30.5, 64.1, 20.5, rule));
    }

    @Test
    void aMoveOfAnUnheldIdAddsNothing() {
        carts.spawned(8, 1L, OVERWORLD, 10.5, 64.0, 20.5);
        carts.moved(7, 1L, path(30.5, 64.0, 20.5), rule);
        assertFalse(carts.reaches(OVERWORLD, 30.5, 64.1, 20.5, rule));
        assertTrue(carts.reaches(OVERWORLD, 10.5, 64.1, 20.5, rule));
    }

    @Test
    void aDropTakesOnlyItsOwnSpawn() {
        carts.spawned(7, 1L, OVERWORLD, 10.5, 64.0, 20.5);
        carts.spawned(7, 2L, OVERWORLD, 10.5, 64.0, 20.5);
        carts.drop(7, 1L);
        assertTrue(carts.reaches(OVERWORLD, 10.5, 64.1, 20.5, rule));
        carts.drop(7, 2L);
        assertFalse(carts.reaches(OVERWORLD, 10.5, 64.1, 20.5, rule));
    }

    @Test
    void aCartInAnotherDimensionDoesNotReach() {
        carts.spawned(7, 1L, NETHER, 10.5, 64.0, 20.5);
        carts.spawned(8, 1L, OVERWORLD, 40.5, 64.0, 20.5);
        assertFalse(carts.reaches(OVERWORLD, 10.5, 64.1, 20.5, rule));
        assertTrue(carts.reaches(NETHER, 10.5, 64.1, 20.5, rule));
    }

    @Test
    void noCartReachesNothing() {
        assertFalse(carts.reaches(OVERWORLD, 10.5, 64.1, 20.5, rule));
    }

    @Test
    void aSeedNeverReplacesSpawnedCart() {
        carts.spawned(7, 1L, OVERWORLD, 10.5, 64.0, 20.5);
        carts.seeded(7, OVERWORLD, 30.5, 64.0, 20.5);
        assertArrayEquals(new double[] { 10.5, 64.0, 20.5 }, carts.position(7, 1L));
        assertNull(carts.position(7, HopperCarts.SEEDED));
        carts.seeded(8, OVERWORLD, 30.5, 64.0, 20.5);
        carts.seeded(8, OVERWORLD, 50.5, 64.0, 20.5);
        assertArrayEquals(new double[] { 30.5, 64.0, 20.5 }, carts.position(8, HopperCarts.SEEDED));
        assertNull(carts.position(8, 1L));
        assertNull(carts.position(9, HopperCarts.SEEDED));
        assertTrue(carts.reaches(OVERWORLD, 30.5, 64.1, 20.5, rule));
    }

    @Test
    void aSpawnReplacesSeedAndClosesItsWaits() {
        carts.seeded(7, OVERWORLD, 10.5, 64.0, 20.5);
        carts.moved(7, HopperCarts.SEEDED, path(11.75, 64.0, 20.5), rule);
        EntityStreamEvent removal = removal();
        carts.openWaits(removal, OVERWORLD, 12.5, 65.0, 20.5, rule);
        assertEquals(EntityStreamEvent.HOPPER_PENDING, removal.hopper());
        carts.spawned(7, 1L, OVERWORLD, 12.5, 64.0, 20.5);
        assertEquals(EntityStreamEvent.HOPPER_NONE, removal.hopper(), "a spawn closes the wait, not at a hopper");
        assertNull(carts.position(7, HopperCarts.SEEDED));
        assertArrayEquals(new double[] { 12.5, 64.0, 20.5 }, carts.position(7, 1L));
    }

    @Test
    void aMoveOnlyMovesTheNamedRecord() {
        moving(7, 2L, OVERWORLD, 20.5);
        EntityStreamEvent removal = removal();
        carts.openWaits(removal, OVERWORLD, 12.5, 65.0, 20.5, rule);
        carts.moved(7, 1L, path(12.75, 64.0, 20.5), rule);
        assertArrayEquals(new double[] { 11.75, 64.0, 20.5 }, carts.position(7, 2L));
        assertEquals(EntityStreamEvent.HOPPER_PENDING, removal.hopper(), "a move of another spawn closes nothing");
        carts.moved(8, 1L, path(12.75, 64.0, 20.5), rule);
        assertNull(carts.position(8, 1L));
        carts.moved(7, 2L, path(12.75, 64.0, 20.5), rule);
        assertArrayEquals(new double[] { 12.75, 64.0, 20.5 }, carts.position(7, 2L));
        assertEquals(EntityStreamEvent.HOPPER_AT, removal.hopper());
    }

    @Test
    void dropSeededTakesOnlySeedsAndClosesTheirWaits() {
        carts.seeded(7, OVERWORLD, 10.5, 64.0, 20.5);
        carts.moved(7, HopperCarts.SEEDED, path(11.75, 64.0, 20.5), rule);
        carts.seeded(8, OVERWORLD, 100.5, 64.0, 20.5);
        moving(9, 1L, OVERWORLD, 60.5);
        EntityStreamEvent nearSeed = removal();
        carts.openWaits(nearSeed, OVERWORLD, 12.5, 65.0, 20.5, rule);
        EntityStreamEvent nearSpawned = removal();
        carts.openWaits(nearSpawned, OVERWORLD, 12.5, 65.0, 60.5, rule);
        carts.dropSeeded();
        assertNull(carts.position(7, HopperCarts.SEEDED));
        assertNull(carts.position(8, HopperCarts.SEEDED));
        assertArrayEquals(new double[] { 11.75, 64.0, 60.5 }, carts.position(9, 1L));
        assertEquals(EntityStreamEvent.HOPPER_NONE, nearSeed.hopper(), "the seed's wait closed, not at a hopper");
        assertEquals(EntityStreamEvent.HOPPER_PENDING, nearSpawned.hopper());
    }

    @Test
    void aWaitClosesAtHopperWhenTheNextPositionSweepsTheItem() {
        moving(7, 1L, OVERWORLD, 20.5);
        EntityStreamEvent removal = removal();
        carts.openWaits(removal, OVERWORLD, 12.5, 65.0, 20.5, rule);
        assertEquals(EntityStreamEvent.HOPPER_PENDING, removal.hopper());
        carts.moved(7, 1L, path(12.75, 64.0, 20.5), rule);
        assertEquals(EntityStreamEvent.HOPPER_AT, removal.hopper());
    }

    @Test
    void aWaitClosesNotAtHopperWhenTheSweepMisses() {
        moving(7, 1L, OVERWORLD, 20.5);
        EntityStreamEvent reversed = removal();
        carts.openWaits(reversed, OVERWORLD, 12.5, 65.0, 20.5, rule);
        carts.moved(7, 1L, path(10.5, 64.0, 20.5), rule);
        assertEquals(EntityStreamEvent.HOPPER_NONE, reversed.hopper());
        moving(8, 1L, OVERWORLD, 40.5);
        EntityStreamEvent turned = removal();
        carts.openWaits(turned, OVERWORLD, 12.5, 65.0, 40.5, rule);
        carts.moved(8, 1L, path(11.75, 64.0, 42.25), rule);
        assertEquals(EntityStreamEvent.HOPPER_NONE, turned.hopper());
    }

    @Test
    void aWaitClosesNotAtHopperOnStepLongerThanTheLookahead() {
        assertStepJudged(7, 20.5, new double[] { 12.5, 65.0, 20.5 }, path(14.0, 64.0, 20.5),
                EntityStreamEvent.HOPPER_NONE);
        assertStepJudged(8, 40.5, new double[] { 11.75, 66.0, 40.5 }, path(11.75, 66.25, 40.5),
                EntityStreamEvent.HOPPER_NONE);
        assertStepJudged(9, 60.5, new double[] { 11.75, 65.0, 61.5 }, path(11.75, 64.0, 62.75),
                EntityStreamEvent.HOPPER_NONE);
        assertStepJudged(10, 80.5, new double[] { 11.0, 65.0, 80.5 }, path(9.5, 64.0, 80.5),
                EntityStreamEvent.HOPPER_NONE);
    }

    @Test
    void aStepOfExactlyTheLookaheadIsSwept() {
        assertStepJudged(7, 20.5, new double[] { 12.5, 65.0, 20.5 }, path(13.75, 64.0, 20.5),
                EntityStreamEvent.HOPPER_AT);
        assertStepJudged(8, 40.5, new double[] { 11.75, 66.0, 40.5 }, path(11.75, 66.0, 40.5),
                EntityStreamEvent.HOPPER_AT);
        assertStepJudged(9, 60.5, new double[] { 11.75, 65.0, 61.5 }, path(11.75, 64.0, 62.5),
                EntityStreamEvent.HOPPER_AT);
    }

    @Test
    void aWaitFollowsEveryStepOfPath() {
        assertStepJudged(7, 20.5, new double[] { 13.25, 65.0, 21.5 },
                path(12.75, 64.0, 20.5, 12.75, 64.0, 22.25, 11.75, 64.0, 22.25), EntityStreamEvent.HOPPER_AT);
        assertStepJudged(8, 40.5, new double[] { 12.5, 65.0, 40.5 }, path(13.75, 64.0, 40.5, 13.75, 64.0, 42.0),
                EntityStreamEvent.HOPPER_AT);
        assertStepJudged(9, 60.5, new double[] { 13.25, 65.0, 61.5 }, path(12.75, 64.0, 60.5, 11.75, 64.0, 60.5),
                EntityStreamEvent.HOPPER_NONE);
        assertArrayEquals(new double[] { 11.75, 64.0, 22.25 }, carts.position(7, 1L));
    }

    @Test
    void aDroppedCartClosesItsWaitsNotAtHopper() {
        moving(7, 1L, OVERWORLD, 20.5);
        EntityStreamEvent removal = removal();
        carts.openWaits(removal, OVERWORLD, 12.5, 65.0, 20.5, rule);
        carts.drop(7, 2L);
        assertEquals(EntityStreamEvent.HOPPER_PENDING, removal.hopper(), "a drop of another spawn closes nothing");
        carts.drop(7, 1L);
        assertEquals(EntityStreamEvent.HOPPER_NONE, removal.hopper());
        assertNull(carts.position(7, 1L));
    }

    @Test
    void aCartStoppedByStillUpdateOpensNoWait() {
        moving(7, 1L, OVERWORLD, 20.5);
        EntityStreamEvent beforeTheStop = removal();
        carts.openWaits(beforeTheStop, OVERWORLD, 12.5, 65.0, 20.5, rule);
        carts.moved(7, 1L, path(11.75, 64.0, 20.5), rule);
        assertEquals(EntityStreamEvent.HOPPER_NONE, beforeTheStop.hopper(), "the still update closes the wait");
        EntityStreamEvent afterTheStop = removal();
        carts.openWaits(afterTheStop, OVERWORLD, 12.5, 65.0, 20.5, rule);
        assertEquals(EntityStreamEvent.HOPPER_NONE, afterTheStop.hopper());
    }

    @Test
    void aOneUnitMoveLeavesTheCartParked() {
        double[][] units = { { WIRE_STEP, 0.0, 0.0 }, { 0.0, WIRE_STEP, 0.0 }, { 0.0, 0.0, WIRE_STEP } };
        for (int axis = 0; axis < units.length; axis++) {
            int id = 7 + axis;
            double z = 20.5 + 20.0 * axis;
            double[] unit = units[axis];
            carts.spawned(id, 1L, OVERWORLD, 10.5, 64.0, z);
            carts.moved(id, 1L, path(10.5 + unit[0], 64.0 + unit[1], z + unit[2]), rule);
            EntityStreamEvent afterOneUnit = removal();
            carts.openWaits(afterOneUnit, OVERWORLD, 11.25, 65.0, z, rule);
            assertEquals(EntityStreamEvent.HOPPER_NONE, afterOneUnit.hopper(), "one unit on axis " + axis);
            carts.moved(id, 1L, path(10.5 - unit[0], 64.0 - unit[1], z - unit[2]), rule);
            EntityStreamEvent afterTwoUnits = removal();
            carts.openWaits(afterTwoUnits, OVERWORLD, 11.25, 65.0, z, rule);
            assertEquals(EntityStreamEvent.HOPPER_PENDING, afterTwoUnits.hopper(), "two units on axis " + axis);
        }
    }

    @Test
    void aNewCartOpensNoWaitUntilItMoves() {
        carts.spawned(7, 1L, OVERWORLD, 10.5, 64.0, 20.5);
        EntityStreamEvent spawned = removal();
        carts.openWaits(spawned, OVERWORLD, 11.25, 65.0, 20.5, rule);
        assertEquals(EntityStreamEvent.HOPPER_NONE, spawned.hopper());
        carts.seeded(8, OVERWORLD, 10.5, 64.0, 40.5);
        EntityStreamEvent seeded = removal();
        carts.openWaits(seeded, OVERWORLD, 11.25, 65.0, 40.5, rule);
        assertEquals(EntityStreamEvent.HOPPER_NONE, seeded.hopper());
        carts.moved(7, 1L, path(10.75, 64.0, 20.5), rule);
        EntityStreamEvent moved = removal();
        carts.openWaits(moved, OVERWORLD, 11.5, 65.0, 20.5, rule);
        assertEquals(EntityStreamEvent.HOPPER_PENDING, moved.hopper());
    }

    @Test
    void aCartOutOfLookaheadOpensNoWait() {
        moving(7, 1L, OVERWORLD, 20.5);
        EntityStreamEvent outside = removal();
        carts.openWaits(outside, OVERWORLD, 14.5, 67.0, 20.5, rule);
        assertEquals(EntityStreamEvent.HOPPER_NONE, outside.hopper());
        EntityStreamEvent inside = removal();
        carts.openWaits(inside, OVERWORLD, 14.25, 67.0, 20.5, rule);
        assertEquals(EntityStreamEvent.HOPPER_PENDING, inside.hopper());
    }

    @Test
    void aCartOfAnotherDimensionOpensNoWait() {
        moving(7, 1L, NETHER, 20.5);
        EntityStreamEvent overworld = removal();
        carts.openWaits(overworld, OVERWORLD, 12.5, 65.0, 20.5, rule);
        assertEquals(EntityStreamEvent.HOPPER_NONE, overworld.hopper());
        EntityStreamEvent nether = removal();
        carts.openWaits(nether, NETHER, 12.5, 65.0, 20.5, rule);
        assertEquals(EntityStreamEvent.HOPPER_PENDING, nether.hopper());
    }

    @Test
    void aCornerStepStaysInsideTheLookahead() {
        assertStepJudged(7, 20.5, new double[] { 13.5, 65.0, 22.0 }, path(13.625, 64.0, 22.0),
                EntityStreamEvent.HOPPER_AT);
    }

    @Test
    void aSecondCartsSweepCountsAfterTheFirstMisses() {
        moving(7, 1L, OVERWORLD, 20.5);
        carts.spawned(8, 1L, OVERWORLD, 14.5, 64.0, 20.5);
        carts.moved(8, 1L, path(13.25, 64.0, 20.5), rule);
        EntityStreamEvent missedFirst = removal();
        carts.openWaits(missedFirst, OVERWORLD, 12.5, 65.0, 20.5, rule);
        carts.moved(7, 1L, path(10.5, 64.0, 20.5), rule);
        assertEquals(EntityStreamEvent.HOPPER_PENDING, missedFirst.hopper(), "the other cart's wait is open");
        carts.moved(8, 1L, path(12.25, 64.0, 20.5), rule);
        assertEquals(EntityStreamEvent.HOPPER_AT, missedFirst.hopper());

        EntityStreamEvent sweptFirst = removal();
        carts.openWaits(sweptFirst, OVERWORLD, 11.375, 65.0, 20.5, rule);
        carts.moved(8, 1L, path(11.25, 64.0, 20.5), rule);
        assertEquals(EntityStreamEvent.HOPPER_AT, sweptFirst.hopper());
        carts.moved(7, 1L, path(9.5, 64.0, 20.5), rule);
        assertEquals(EntityStreamEvent.HOPPER_AT, sweptFirst.hopper(), "a later miss changes nothing");
    }

    private void assertStepJudged(int id, double z, double[] item, double[] path, byte verdict) {
        moving(id, 1L, OVERWORLD, z);
        EntityStreamEvent removal = removal();
        carts.openWaits(removal, OVERWORLD, item[0], item[1], item[2], rule);
        assertEquals(EntityStreamEvent.HOPPER_PENDING, removal.hopper(), "the cart " + id + " opened a wait");
        carts.moved(id, 1L, path, rule);
        assertEquals(verdict, removal.hopper(), "the cart " + id);
    }

    private void moving(int id, long spawnNumber, String dimension, double z) {
        carts.spawned(id, spawnNumber, dimension, 10.5, 64.0, z);
        carts.moved(id, spawnNumber, path(11.75, 64.0, z), rule);
    }

    // Only a cart wait keeps the removal pending.
    private static EntityStreamEvent removal() {
        EntityStreamEvent event = EntityStreamEvent.removed(9, 1L, new UUID(0L, 9L), false, false,
                EntityStreamEvent.HEALTH_UNKNOWN, false, false, false,
                new ItemFacts(OVERWORLD, 0.0, 0.0, 0.0, "pebble", 1), 0L, null, 0L);
        event.answerHopper(false);
        return event;
    }

    private static double[] path(double... points) {
        return points;
    }
}
