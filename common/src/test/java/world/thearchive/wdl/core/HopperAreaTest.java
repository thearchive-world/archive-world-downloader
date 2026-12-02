// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.testsupport.HopperFixtures;

class HopperAreaTest {
    @Test
    void aBoxNeedsSixNumbers() {
        assertThrows(IllegalArgumentException.class, () -> area(new double[][] { { 0.0, 0.6875, 0.0, 1.0, 2.0 } },
                HopperFixtures.CART_OFFSET, HopperFixtures.CART_BOX));
        assertThrows(IllegalArgumentException.class, () -> area(HopperFixtures.ONE_BOX, HopperFixtures.CART_OFFSET,
                new double[] { -0.49, 0.0, -0.49, 0.49, 0.7, 0.49, 1.0 }));
    }

    @Test
    void anOffsetNeedsThreeNumbers() {
        assertThrows(IllegalArgumentException.class,
                () -> area(HopperFixtures.ONE_BOX, new double[] { -0.5, 0.0 }, HopperFixtures.CART_BOX));
    }

    @Test
    void theAreaKeepsCopiesOfItsBoxes() {
        double[][] hopperBoxes = { { 0.0, 0.6875, 0.0, 1.0, 2.0, 1.0 } };
        double[] cartHopperOffset = { -0.5, 0.0, -0.5 };
        double[] cartBox = { -0.49, 0.0, -0.49, 0.49, 0.7, 0.49 };
        HopperRule rule = new HopperRule(area(hopperBoxes, cartHopperOffset, cartBox));
        hopperBoxes[0][4] = 0.0;
        hopperBoxes[0] = new double[] { 5.0, 5.0, 5.0, 6.0, 6.0, 6.0 };
        cartHopperOffset[1] = 10.0;
        Arrays.fill(cartBox, 0.0);
        assertTrue(rule.inCartReach(0.5, 65.3, 0.5, 0.5, 64.0, 0.5));
        assertTrue(rule.inCartReach(1.2, 64.1, 0.5, 0.5, 64.0, 0.5));
    }

    private static HopperArea area(double[][] hopperBoxes, double[] cartHopperOffset, double[] cartBox) {
        return new HopperArea(hopperBoxes, cartHopperOffset, cartBox, HopperFixtures.LOOKAHEAD,
                HopperFixtures.ITEM_VIEW_RANGE, HopperFixtures.VIEW_MARGIN);
    }
}
