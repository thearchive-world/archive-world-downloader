// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import world.thearchive.wdl.core.HopperArea;

public final class HopperGeometry {
    static final double[][] HOPPER_BOXES = { { 0.125, 0.6875, 0.125, 0.875, 1.0, 0.875 },
            { 0.0, 1.0, 0.0, 1.0, 2.0, 1.0 } };

    static final double[] CART_HOPPER_OFFSET = { -0.5, 0.0, -0.5 };

    static final double[] CART_BOX = { -0.49, 0.0, -0.49, 0.49, 0.7, 0.49 };

    public static final HopperArea AREA = new HopperArea(HOPPER_BOXES, CART_HOPPER_OFFSET, CART_BOX, 2.0, 64.0, 32.0);

    private HopperGeometry() {}
}
