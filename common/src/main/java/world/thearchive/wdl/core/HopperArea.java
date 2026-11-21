// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

/**
 * A version's hopper geometry in plain numbers. Each box is {@code {minX, minY, minZ, maxX, maxY, maxZ}}: the hopper
 * boxes relative to the hopper's block, the cart box relative to the cart's position. A cart's hopper boxes are placed
 * at the cart's position plus {@code cartHopperOffset}, an {@code {x, y, z}}. The area keeps copies of the arrays it is
 * given. The rule finds every hopper whose boxes lie within its block sideways and from a quarter block to three blocks
 * above its base.
 *
 * <p>The last three arguments are in blocks: {@code cartLookahead}, how far a moving cart can go on each axis between
 * two of its position updates; {@code itemViewRange}, how far from the view's center the server shows a dropped item;
 * and {@code viewMargin}, how far inside the view an item must lie for a cart's take of it to be waited for.
 */
public final class HopperArea {
    private static final int BOX_NUMBERS = 6;
    private static final int OFFSET_NUMBERS = 3;

    private final double[][] hopperBoxes;
    private final double[] cartHopperOffset;
    private final double[] cartBox;
    private final double cartLookahead;
    private final double itemViewRange;
    private final double viewMargin;

    public HopperArea(double[][] hopperBoxes, double[] cartHopperOffset, double[] cartBox, double cartLookahead,
            double itemViewRange, double viewMargin) {
        this.hopperBoxes = new double[hopperBoxes.length][];
        for (int i = 0; i < hopperBoxes.length; i++) {
            this.hopperBoxes[i] = box(hopperBoxes[i]);
        }
        if (cartHopperOffset.length != OFFSET_NUMBERS) {
            throw new IllegalArgumentException("an offset is three numbers, not " + cartHopperOffset.length);
        }
        this.cartHopperOffset = cartHopperOffset.clone();
        this.cartBox = box(cartBox);
        this.cartLookahead = cartLookahead;
        this.itemViewRange = itemViewRange;
        this.viewMargin = viewMargin;
    }

    double[][] hopperBoxes() {
        return hopperBoxes;
    }

    double[] cartHopperOffset() {
        return cartHopperOffset;
    }

    double[] cartBox() {
        return cartBox;
    }

    double cartLookahead() {
        return cartLookahead;
    }

    double itemViewRange() {
        return itemViewRange;
    }

    double viewMargin() {
        return viewMargin;
    }

    private static double[] box(double[] numbers) {
        if (numbers.length != BOX_NUMBERS) {
            throw new IllegalArgumentException("a box is six numbers, not " + numbers.length);
        }
        return numbers.clone();
    }
}
