// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.core.HopperLookup.Block;

class HopperRuleTest {
    static final double[][] ONE_BOX = { { 0.0, 0.6875, 0.0, 1.0, 2.0, 1.0 } };
    static final double[][] TWO_BOXES = { { 0.125, 0.6875, 0.125, 0.875, 1.0, 0.875 },
            { 0.0, 1.0, 0.0, 1.0, 2.0, 1.0 } };
    static final double[] CART_OFFSET = { -0.5, 0.0, -0.5 };
    static final double[] CART_BOX = { -0.49, 0.0, -0.49, 0.49, 0.7, 0.49 };
    static final double LOOKAHEAD = 2.0;
    static final double ITEM_VIEW_RANGE = 96.0;
    static final double VIEW_MARGIN = 16.0;
    static final HopperArea AREA = new HopperArea(ONE_BOX, CART_OFFSET, CART_BOX, LOOKAHEAD, ITEM_VIEW_RANGE,
            VIEW_MARGIN);

    private static final int HOPPER_X = -3;
    private static final int HOPPER_Y = 64;
    private static final int HOPPER_Z = -7;
    private static final double CART_X = -2.5;
    private static final double CART_Y = 64.0;
    private static final double CART_Z = -6.5;

    private final FakeLookup lookup = new FakeLookup();
    private final HopperRule rule = new HopperRule(AREA);

    @Test
    void anItemInsideThePickupAreaIsAtTheHopper() {
        coveredHopper();
        assertTrue(at(0.5, 0.75, 0.5));
        assertTrue(at(0.5, 1.5, 0.5));
        assertTrue(at(0.95, 1.9, 0.05));
    }

    @Test
    void anItemOneBlockBesideAnOpenHopperIsAtIt() {
        openHopper();
        assertTrue(at(-0.5, 1.5, 0.5));
        assertTrue(at(1.5, 1.5, 0.5));
        assertTrue(at(0.5, 1.5, -0.5));
        assertTrue(at(0.5, 1.5, 1.5));
        assertTrue(at(-0.5, 0.75, 0.5));
    }

    @Test
    void anItemNearTheFarEdgeOfTheMarginIsAtTheHopper() {
        openHopper();
        assertTrue(at(2.05, 1.5, 0.5));
        assertFalse(at(2.13, 1.5, 0.5));
        assertTrue(at(-1.05, 1.5, 0.5));
        assertFalse(at(-1.13, 1.5, 0.5));
        assertTrue(at(0.5, 1.5, 2.05));
        assertFalse(at(0.5, 1.5, 2.13));
        assertTrue(at(0.5, 1.5, -1.05));
        assertFalse(at(0.5, 1.5, -1.13));
    }

    @Test
    void anItemTwoBlocksBesideIsNot() {
        openHopper();
        assertFalse(at(2.5, 1.5, 0.5));
        assertFalse(at(-1.5, 1.5, 0.5));
        assertFalse(at(0.5, 1.5, 2.5));
        assertFalse(at(0.5, 1.5, -1.5));
    }

    @Test
    void anItemBesideCoveredHopperIsNot() {
        coveredHopper();
        assertFalse(at(-0.5, 1.5, 0.5));
        assertFalse(at(1.5, 1.5, 0.5));
        assertFalse(at(0.5, 1.5, -0.5));
        assertFalse(at(0.5, 1.5, 1.5));
    }

    @Test
    void anItemOnTheCarpetOfCoveredHopperIsAtIt() {
        coveredHopper();
        assertTrue(at(0.5, 1.0625, 0.5));
    }

    @Test
    void anItemOnTheTopFaceOfSlabAboveIsNot() {
        coveredHopper();
        assertFalse(at(0.5, 2.0, 0.5));
    }

    @Test
    void anItemTouchingTheAreaIsNot() {
        coveredHopper();
        assertFalse(at(-0.125, 1.5, 0.5));
        assertFalse(at(1.125, 1.5, 0.5));
        assertFalse(at(0.5, 0.4375, 0.5));
        assertFalse(at(0.5, 1.5, -0.125));
        assertFalse(at(0.5, 1.5, 1.125));
    }

    @Test
    void anItemHighInAnOpenColumnIsAtTheHopper() {
        openHopper();
        emptyColumn(1, 100, -1);
        assertTrue(at(0.5, 100.5, 0.5));
        assertTrue(at(0.9, 100.5, 0.1));
    }

    @Test
    void aBlockInTheColumnHidesTheHopper() {
        openHopper();
        emptyColumn(1, 100, -1);
        lookup.put(HOPPER_X, HOPPER_Y + 50, HOPPER_Z, Block.OTHER);
        assertFalse(at(0.5, 100.5, 0.5));
    }

    @Test
    void anUnloadedBlockInTheColumnEndsTheWalk() {
        openHopper();
        emptyColumn(1, 100, 50);
        assertFalse(at(0.5, 100.5, 0.5));
    }

    @Test
    void aDisabledHopperDoesNotCount() {
        lookup.put(HOPPER_X, HOPPER_Y, HOPPER_Z, Block.HOPPER_DISABLED);
        emptyColumn(1, 5, -1);
        assertFalse(at(0.5, 0.75, 0.5));
        assertFalse(at(-0.5, 1.5, 0.5));
        assertFalse(at(0.5, 5.5, 0.5));
    }

    @Test
    void aHopperUnderBlockingBlockDoesNotCount() {
        lookup.put(HOPPER_X, HOPPER_Y, HOPPER_Z, Block.HOPPER_ENABLED);
        lookup.put(HOPPER_X, HOPPER_Y + 1, HOPPER_Z, Block.BLOCKING);
        assertFalse(at(0.5, 0.75, 0.5));
        assertFalse(at(-0.5, 0.75, 0.5));
        lookup.put(HOPPER_X, HOPPER_Y + 1, HOPPER_Z, Block.HOPPER_ENABLED);
        assertFalse(at(0.5, 0.75, 0.5));
        lookup.put(HOPPER_X, HOPPER_Y + 1, HOPPER_Z, Block.HOPPER_DISABLED);
        assertFalse(at(0.5, 0.75, 0.5));
    }

    @Test
    void aHopperUnderContainerEntityDoesNotCount() {
        openHopper();
        emptyColumn(1, 3, -1);
        lookup.container(HOPPER_X, HOPPER_Y + 1, HOPPER_Z);
        assertFalse(at(0.5, 0.75, 0.5));
        assertFalse(at(-0.5, 1.5, 0.5));
        assertFalse(at(0.5, 3.5, 0.5));
    }

    @Test
    void aHopperInAnUnloadedChunkDoesNotCount() {
        lookup.put(HOPPER_X, HOPPER_Y + 1, HOPPER_Z, Block.EMPTY);
        assertFalse(at(0.5, 0.75, 0.5));
        assertFalse(at(0.5, 1.5, 0.5));
    }

    @Test
    void aCartReachesAnItemInItsArea() {
        assertTrue(inCartReach(0.0, 0.1, 0.0));
        assertTrue(inCartReach(0.7, 0.1, 0.0));
        assertTrue(inCartReach(-0.7, 0.1, 0.0));
        assertTrue(inCartReach(0.0, 0.1, 0.7));
        assertTrue(inCartReach(0.0, 0.1, -0.7));
        assertTrue(inCartReach(0.0, 1.0, 0.0));
    }

    @Test
    void aCartReachesThroughFullBlock() {
        assertTrue(inCartReach(0.0, 1.3, 0.0));
    }

    @Test
    void aCartDoesNotReachOneBlockBeside() {
        assertFalse(inCartReach(1.0, 0.1, 0.0));
        assertFalse(inCartReach(-1.0, 0.1, 0.0));
        assertFalse(inCartReach(0.0, 0.1, 1.0));
        assertFalse(inCartReach(0.0, 0.1, -1.0));
    }

    @Test
    void theCartOffsetPlacesTheHopperBoxes() {
        HopperRule raised = new HopperRule(new HopperArea(ONE_BOX, new double[] { -0.5, 1.0, -0.5 }, CART_BOX,
                LOOKAHEAD, ITEM_VIEW_RANGE, VIEW_MARGIN));
        assertTrue(raised.inCartReach(CART_X, CART_Y + 2.5, CART_Z, CART_X, CART_Y, CART_Z));
        assertFalse(raised.inCartReach(CART_X, CART_Y + 1.0, CART_Z, CART_X, CART_Y, CART_Z));
        assertTrue(raised.inCartSweep(CART_X, CART_Y + 2.5, CART_Z, CART_X, CART_Y, CART_Z, CART_X, CART_Y, CART_Z));
        assertFalse(raised.inCartSweep(CART_X, CART_Y + 1.0, CART_Z, CART_X, CART_Y, CART_Z, CART_X, CART_Y, CART_Z));
    }

    @Test
    void theWalkStopsAtTheFloor() {
        for (int y = -64; y <= 10; y++) {
            lookup.put(HOPPER_X, y, HOPPER_Z, Block.EMPTY);
        }
        assertFalse(rule.atHopper(HOPPER_X + 0.5, 10.5, HOPPER_Z + 0.5, lookup));
    }

    @Test
    void theTwoBoxAreaCountsTheBowlAndTheBlockAbove() {
        HopperRule twoBoxes = new HopperRule(new HopperArea(TWO_BOXES, CART_OFFSET, CART_BOX, LOOKAHEAD,
                ITEM_VIEW_RANGE, VIEW_MARGIN));
        coveredHopper();
        assertTrue(twoBoxes.atHopper(HOPPER_X + 0.5, HOPPER_Y + 0.75, HOPPER_Z + 0.5, lookup));
        assertTrue(twoBoxes.atHopper(HOPPER_X + 0.5, HOPPER_Y + 1.0625, HOPPER_Z + 0.5, lookup));
        assertFalse(twoBoxes.atHopper(HOPPER_X - 0.1, HOPPER_Y + 0.75, HOPPER_Z + 0.5, lookup));
        assertFalse(twoBoxes.atHopper(HOPPER_X + 0.5, HOPPER_Y + 0.75, HOPPER_Z - 0.1, lookup));
        assertTrue(at(-0.1, 0.75, 0.5));
    }

    @Test
    void aSweepCatchesAnItemAheadOfTheKnownPosition() {
        assertFalse(inCartReach(1.5, 1.0, 0.0));
        assertTrue(sweep(1.5, 1.0, 0.0, 0.0, 0.0, 0.0, 1.25, 0.0, 0.0));
        assertTrue(sweep(2.0, 1.0, 0.0, 0.0, 0.0, 0.0, 4.0, 0.0, 0.0));
        assertTrue(sweep(-1.5, 1.0, 0.0, 0.0, 0.0, 0.0, -1.25, 0.0, 0.0));
        assertTrue(sweep(0.0, 1.0, 1.5, 0.0, 0.0, 0.0, 0.0, 0.0, 1.25));
        assertTrue(sweep(0.0, 1.0, -2.0, 0.0, 0.0, 0.0, 0.0, 0.0, -4.0));
        assertTrue(sweep(0.0, 2.5, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0));
        assertTrue(sweep(0.0, -1.5, 0.0, 0.0, 0.0, 0.0, 0.0, -2.5, 0.0));
        assertTrue(sweep(2.0, 0.1, 0.0, 0.0, 0.0, 0.0, 4.0, 0.0, 0.0));
        assertTrue(sweep(12.0, 1.0, 0.0, 10.0, 0.0, 0.0, 14.0, 0.0, 0.0));
    }

    @Test
    void aSweepMissesAnItemBesideTheTrack() {
        assertFalse(sweep(2.0, 1.0, 1.0, 0.0, 0.0, 0.0, 4.0, 0.0, 0.0));
        assertFalse(sweep(2.0, 0.1, 1.0, 0.0, 0.0, 0.0, 4.0, 0.0, 0.0));
        assertFalse(sweep(2.0, 3.0, 0.0, 0.0, 0.0, 0.0, 4.0, 0.0, 0.0));
        assertFalse(sweep(-1.5, 1.0, 0.0, 0.0, 0.0, 0.0, 1.25, 0.0, 0.0));
        assertFalse(sweep(3.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.25, 0.0, 0.0));
        assertFalse(sweep(2.0, 1.0, 0.0, 1.25, 0.0, 0.0, 0.0, 0.0, 0.0));
        assertFalse(sweep(1.0, 1.0, -0.5, 0.0, 0.0, 0.0, 2.0, 0.0, 2.0));
    }

    @Test
    void aSweepOfStillCartIsTheReach() {
        double[][] items = { { 0.0, 1.0, 0.0 }, { 0.7, 0.1, 0.0 }, { -0.7, 0.1, 0.0 }, { 0.0, 0.1, 0.7 },
                { 0.0, 0.1, -0.7 }, { 1.0, 0.1, 0.0 }, { 0.0, 0.1, 1.0 }, { 0.0, 2.5, 0.0 }, { 0.0, -0.5, 0.0 } };
        for (double[] item : items) {
            assertEquals(inCartReach(item[0], item[1], item[2]),
                    sweep(item[0], item[1], item[2], 0.0, 0.0, 0.0, 0.0, 0.0, 0.0), Arrays.toString(item));
        }
        assertTrue(sweep(0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0));
        assertFalse(sweep(1.0, 0.1, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0));
    }

    @Test
    void aSweepTouchingTheItemDoesNotCount() {
        assertFalse(sweep(1.625, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0), "touching at the end");
        assertTrue(sweep(1.5, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0));
        assertFalse(sweep(-0.625, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0), "touching at the start");
        assertTrue(sweep(-0.5, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0));
        assertFalse(sweep(0.5, 1.0, 0.625, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0), "touching beside");
        assertFalse(sweep(0.5, 1.0, -0.625, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0), "touching on the other side");
        assertTrue(sweep(0.5, 1.0, 0.5, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0));
        assertFalse(sweep(0.0, 1.0, 1.25, 0.0, 0.0, 0.0, 1.0, 0.0, 1.0), "touching at a corner");
        assertTrue(sweep(0.0, 1.0, 1.125, 0.0, 0.0, 0.0, 1.0, 0.0, 1.0));
    }

    @Test
    void theLookaheadHoldsAnItemTwoBlocksOut() {
        assertTrue(inCartLookahead(2.5, 3.0, 0.0));
        assertTrue(inCartLookahead(-2.5, 3.0, 0.0));
        assertTrue(inCartLookahead(0.0, 3.0, 2.5));
        assertTrue(inCartLookahead(0.0, 3.0, -2.5));
        assertTrue(inCartLookahead(0.0, 3.875, 0.0));
        assertTrue(inCartLookahead(0.0, -1.75, 0.0));
        assertTrue(inCartLookahead(2.8, 0.1, 0.0));
        assertTrue(inCartLookahead(0.0, 0.1, -2.8));
        assertTrue(inCartLookahead(0.0, -2.125, 0.0));
        HopperRule raised = new HopperRule(new HopperArea(ONE_BOX, new double[] { -0.5, 5.0, -0.5 }, CART_BOX,
                LOOKAHEAD, ITEM_VIEW_RANGE, VIEW_MARGIN));
        assertTrue(raised.inCartLookahead(CART_X, CART_Y + 3.5, CART_Z, CART_X, CART_Y, CART_Z));
        assertFalse(raised.inCartLookahead(CART_X, CART_Y + 3.375, CART_Z, CART_X, CART_Y, CART_Z));
    }

    @Test
    void theLookaheadMissesAnItemJustPastIt() {
        assertFalse(inCartLookahead(2.625, 3.0, 0.0));
        assertFalse(inCartLookahead(-2.625, 3.0, 0.0));
        assertFalse(inCartLookahead(0.0, 3.0, 2.625));
        assertFalse(inCartLookahead(0.0, 3.0, -2.625));
        assertFalse(inCartLookahead(0.0, 4.0, 0.0));
        assertFalse(inCartLookahead(2.9, 0.1, 0.0));
        assertFalse(inCartLookahead(0.0, 0.1, -2.9));
        assertFalse(inCartLookahead(0.0, -2.25, 0.0));
    }

    @Test
    void anItemWellInsideTheViewOpensWaits() {
        assertTrue(rule.wellInsideView(110.0, -20.0, 100.0, -40.0, 160));
        assertTrue(rule.wellInsideView(-30.0, 110.0, -40.0, 100.0, 160));
        assertTrue(rule.wellInsideView(-79.5, 0.0, 0.0, 0.0, 160));
        assertTrue(rule.wellInsideView(0.0, 79.5, 0.0, 0.0, 160));
        assertTrue(rule.wellInsideView(47.5, 63.5, 0.0, 0.0, 160));
        assertTrue(rule.wellInsideView(5.0, 5.0, 5.0, 5.0, 160));
    }

    @Test
    void anItemAtTheViewLimitOpensNone() {
        assertFalse(rule.wellInsideView(180.0, -40.0, 100.0, -40.0, 160));
        assertFalse(rule.wellInsideView(0.0, -80.0, 0.0, 0.0, 160));
        assertFalse(rule.wellInsideView(48.0, 64.0, 0.0, 0.0, 160));
        assertFalse(rule.wellInsideView(80.5, 0.0, 0.0, 0.0, 160));
        assertFalse(rule.wellInsideView(0.0, 80.5, 0.0, 0.0, 96));
        assertTrue(rule.wellInsideView(0.0, 79.5, 0.0, 0.0, 96));
    }

    @Test
    void theRenderDistanceShortensTheViewLimit() {
        assertTrue(rule.wellInsideView(47.5, 0.0, 0.0, 0.0, 64));
        assertFalse(rule.wellInsideView(48.0, 0.0, 0.0, 0.0, 64));
        assertFalse(rule.wellInsideView(0.0, 50.0, 0.0, 0.0, 64));
        assertFalse(rule.wellInsideView(0.0, 0.0, 0.0, 0.0, 16));
    }

    @Test
    void anUnknownPlayerOpensNone() {
        assertFalse(rule.wellInsideView(0.0, 0.0, 0.0, 0.0, 0));
        assertFalse(rule.wellInsideView(1.0, 1.0, 0.0, 0.0, 0));
    }

    private boolean at(double dx, double dy, double dz) {
        return rule.atHopper(HOPPER_X + dx, HOPPER_Y + dy, HOPPER_Z + dz, lookup);
    }

    private boolean inCartReach(double dx, double dy, double dz) {
        return rule.inCartReach(CART_X + dx, CART_Y + dy, CART_Z + dz, CART_X, CART_Y, CART_Z);
    }

    private boolean inCartLookahead(double dx, double dy, double dz) {
        return rule.inCartLookahead(CART_X + dx, CART_Y + dy, CART_Z + dz, CART_X, CART_Y, CART_Z);
    }

    private boolean sweep(double dx, double dy, double dz, double fromDx, double fromDy, double fromDz, double toDx,
            double toDy, double toDz) {
        return rule.inCartSweep(CART_X + dx, CART_Y + dy, CART_Z + dz, CART_X + fromDx, CART_Y + fromDy,
                CART_Z + fromDz, CART_X + toDx, CART_Y + toDy, CART_Z + toDz);
    }

    private void openHopper() {
        lookup.put(HOPPER_X, HOPPER_Y, HOPPER_Z, Block.HOPPER_ENABLED);
        lookup.put(HOPPER_X, HOPPER_Y + 1, HOPPER_Z, Block.EMPTY);
    }

    // A carpet or a slab above the hopper.
    private void coveredHopper() {
        lookup.put(HOPPER_X, HOPPER_Y, HOPPER_Z, Block.HOPPER_ENABLED);
        lookup.put(HOPPER_X, HOPPER_Y + 1, HOPPER_Z, Block.OTHER);
    }

    private void emptyColumn(int fromAbove, int toAbove, int skippedAbove) {
        for (int above = fromAbove; above <= toAbove; above++) {
            if (above != skippedAbove) {
                lookup.put(HOPPER_X, HOPPER_Y + above, HOPPER_Z, Block.EMPTY);
            }
        }
    }

    static final class FakeLookup implements HopperLookup {
        private final Map<List<Integer>, Block> blocks = new HashMap<>();
        private final Set<List<Integer>> containers = new HashSet<>();

        void put(int x, int y, int z, Block block) {
            blocks.put(Arrays.asList(x, y, z), block);
        }

        void container(int x, int y, int z) {
            containers.add(Arrays.asList(x, y, z));
        }

        @Override
        public Block at(int x, int y, int z) {
            Block block = blocks.get(Arrays.asList(x, y, z));
            return block == null ? Block.UNLOADED : block;
        }

        @Override
        public @Nullable String dimension() {
            return "minecraft:overworld";
        }

        @Override
        public boolean containerEntityIn(int x, int y, int z) {
            return containers.contains(Arrays.asList(x, y, z));
        }
    }
}
