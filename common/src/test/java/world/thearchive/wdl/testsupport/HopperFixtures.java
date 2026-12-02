// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.testsupport;

import world.thearchive.wdl.core.HopperArea;

public final class HopperFixtures {
    public static final double[][] ONE_BOX = { { 0.0, 0.6875, 0.0, 1.0, 2.0, 1.0 } };
    public static final double[] CART_OFFSET = { -0.5, 0.0, -0.5 };
    public static final double[] CART_BOX = { -0.49, 0.0, -0.49, 0.49, 0.7, 0.49 };
    public static final double LOOKAHEAD = 2.0;
    public static final double ITEM_VIEW_RANGE = 96.0;
    public static final double VIEW_MARGIN = 16.0;
    public static final HopperArea AREA = new HopperArea(ONE_BOX, CART_OFFSET, CART_BOX, LOOKAHEAD, ITEM_VIEW_RANGE,
            VIEW_MARGIN);

    private HopperFixtures() {}
}
