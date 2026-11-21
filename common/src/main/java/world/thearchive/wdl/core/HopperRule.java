// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import world.thearchive.wdl.core.HopperLookup.Block;

/**
 * Tests of an item's last known position against hoppers, hopper carts and the view. The item's box is a quarter block
 * wide and high, centered sideways on that position and rising from it; it is inside a box only when the two overlap on
 * every axis, so touching a face does not count. Any thread may call every method but {@link #atHopper}, which may be
 * called on any thread its lookup may be read on.
 */
public final class HopperRule {
    private static final double ITEM_HALF_WIDTH = 0.125;
    private static final double ITEM_HEIGHT = 0.25;
    private static final double OPEN_MARGIN = 1.0;
    private static final double CART_MARGIN = 0.25;
    private static final int SIDEWAYS_BLOCKS = 2;
    private static final int BELOW_BLOCKS = 2;

    private enum Cover {
        STOPPED, OPEN, COVERED
    }

    private final double[][] hopperBoxes;
    private final double[] cartHopperOffset;
    private final double[] cartBox;
    private final double cartLookahead;
    private final double itemViewRange;
    private final double viewMargin;

    public HopperRule(HopperArea area) {
        hopperBoxes = area.hopperBoxes();
        cartHopperOffset = area.cartHopperOffset();
        cartBox = area.cartBox();
        cartLookahead = area.cartLookahead();
        itemViewRange = area.itemViewRange();
        viewMargin = area.viewMargin();
    }

    /**
     * Whether an enabled hopper the lookup shows counts the item. A hopper under a blocking block, another hopper or a
     * container entity counts nothing. One under an empty block counts an item inside its area grown by a block
     * sideways, or anywhere above it in a column of empty blocks; one under any other block counts only an item inside
     * its area.
     */
    public boolean atHopper(double x, double y, double z, HopperLookup lookup) {
        int blockX = (int) Math.floor(x);
        int blockY = (int) Math.floor(y);
        int blockZ = (int) Math.floor(z);
        return nearHopper(x, y, z, blockX, blockY, blockZ, lookup) || inOpenColumn(blockX, blockY, blockZ, lookup);
    }

    boolean inCartReach(double x, double y, double z, double cartX, double cartY, double cartZ) {
        return inHopperBoxes(x, y, z, cartX + cartHopperOffset[0], cartY + cartHopperOffset[1],
                cartZ + cartHopperOffset[2], 0.0, 0.0)
                || inside(x, y, z, cartBox, cartX, cartY, cartZ, CART_MARGIN, 0.0);
    }

    boolean inCartLookahead(double x, double y, double z, double cartX, double cartY, double cartZ) {
        return inHopperBoxes(x, y, z, cartX + cartHopperOffset[0], cartY + cartHopperOffset[1],
                cartZ + cartHopperOffset[2], cartLookahead, cartLookahead)
                || inside(x, y, z, cartBox, cartX, cartY, cartZ, CART_MARGIN + cartLookahead, cartLookahead);
    }

    boolean inCartSweep(double x, double y, double z, double fromX, double fromY, double fromZ, double toX,
            double toY, double toZ) {
        for (double[] box : hopperBoxes) {
            if (sweeps(x, y, z, box, cartHopperOffset[0], cartHopperOffset[1], cartHopperOffset[2], 0.0, fromX, fromY,
                    fromZ, toX, toY, toZ)) {
                return true;
            }
        }
        return sweeps(x, y, z, cartBox, 0.0, 0.0, 0.0, CART_MARGIN, fromX, fromY, fromZ, toX, toY, toZ);
    }

    /**
     * Whether the item lies horizontally closer to {@code viewX, viewZ} than the shorter of the area's item view range
     * and {@code viewBlocks}, less the area's view margin; {@code viewBlocks} is 0 when that point is not known in the
     * item's world.
     */
    public boolean wellInsideView(double x, double z, double viewX, double viewZ, int viewBlocks) {
        double dx = x - viewX;
        double dz = z - viewZ;
        return Math.sqrt(dx * dx + dz * dz) < Math.min(itemViewRange, viewBlocks) - viewMargin;
    }

    boolean pastLookahead(double fromX, double fromY, double fromZ, double toX, double toY, double toZ) {
        return Math.abs(toX - fromX) > cartLookahead || Math.abs(toY - fromY) > cartLookahead
                || Math.abs(toZ - fromZ) > cartLookahead;
    }

    private boolean nearHopper(double x, double y, double z, int blockX, int blockY, int blockZ,
            HopperLookup lookup) {
        for (int hopperY = blockY - BELOW_BLOCKS; hopperY <= blockY; hopperY++) {
            for (int hopperX = blockX - SIDEWAYS_BLOCKS; hopperX <= blockX + SIDEWAYS_BLOCKS; hopperX++) {
                for (int hopperZ = blockZ - SIDEWAYS_BLOCKS; hopperZ <= blockZ + SIDEWAYS_BLOCKS; hopperZ++) {
                    if (lookup.at(hopperX, hopperY, hopperZ) != Block.HOPPER_ENABLED) {
                        continue;
                    }
                    Cover cover = cover(hopperX, hopperY, hopperZ, lookup);
                    if (cover != Cover.STOPPED && inHopperBoxes(x, y, z, hopperX, hopperY, hopperZ,
                            cover == Cover.OPEN ? OPEN_MARGIN : 0.0, 0.0)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean inOpenColumn(int blockX, int blockY, int blockZ, HopperLookup lookup) {
        int columnY = blockY;
        Block block = lookup.at(blockX, columnY, blockZ);
        while (block == Block.EMPTY) {
            columnY--;
            block = lookup.at(blockX, columnY, blockZ);
        }
        return block == Block.HOPPER_ENABLED && cover(blockX, columnY, blockZ, lookup) == Cover.OPEN;
    }

    private static Cover cover(int hopperX, int hopperY, int hopperZ, HopperLookup lookup) {
        Block above = lookup.at(hopperX, hopperY + 1, hopperZ);
        if (above == Block.BLOCKING || above == Block.HOPPER_ENABLED || above == Block.HOPPER_DISABLED
                || lookup.containerEntityIn(hopperX, hopperY + 1, hopperZ)) {
            return Cover.STOPPED;
        }
        return above == Block.EMPTY ? Cover.OPEN : Cover.COVERED;
    }

    private boolean inHopperBoxes(double x, double y, double z, double originX, double originY, double originZ,
            double sidewaysMargin, double verticalMargin) {
        for (double[] box : hopperBoxes) {
            if (inside(x, y, z, box, originX, originY, originZ, sidewaysMargin, verticalMargin)) {
                return true;
            }
        }
        return false;
    }

    private static boolean inside(double x, double y, double z, double[] box, double originX, double originY,
            double originZ, double sidewaysMargin, double verticalMargin) {
        return x - ITEM_HALF_WIDTH < originX + box[3] + sidewaysMargin
                && x + ITEM_HALF_WIDTH > originX + box[0] - sidewaysMargin
                && y < originY + box[4] + verticalMargin
                && y + ITEM_HEIGHT > originY + box[1] - verticalMargin
                && z - ITEM_HALF_WIDTH < originZ + box[5] + sidewaysMargin
                && z + ITEM_HALF_WIDTH > originZ + box[2] - sidewaysMargin;
    }

    private static boolean sweeps(double x, double y, double z, double[] box, double offsetX, double offsetY,
            double offsetZ, double margin, double fromX, double fromY, double fromZ, double toX, double toY,
            double toZ) {
        double[] span = { Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY };
        return narrow(span, x - ITEM_HALF_WIDTH - offsetX - box[3] - margin,
                x + ITEM_HALF_WIDTH - offsetX - box[0] + margin, fromX, toX)
                && narrow(span, y - offsetY - box[4], y + ITEM_HEIGHT - offsetY - box[1], fromY, toY)
                && narrow(span, z - ITEM_HALF_WIDTH - offsetZ - box[5] - margin,
                        z + ITEM_HALF_WIDTH - offsetZ - box[2] + margin, fromZ, toZ);
    }

    /**
     * Narrows {@code span}, the open part {@code {after, before}} of a step from 0 to 1, to where the position on one
     * axis lies strictly between {@code low} and {@code high}, and says whether any of the step is left.
     */
    private static boolean narrow(double[] span, double low, double high, double from, double to) {
        double step = to - from;
        if (step == 0.0) {
            return low < from && from < high;
        }
        double atLow = (low - from) / step;
        double atHigh = (high - from) / step;
        span[0] = Math.max(span[0], Math.min(atLow, atHigh));
        span[1] = Math.min(span[1], Math.max(atLow, atHigh));
        return span[0] < span[1] && span[0] < 1.0 && span[1] > 0.0;
    }
}
