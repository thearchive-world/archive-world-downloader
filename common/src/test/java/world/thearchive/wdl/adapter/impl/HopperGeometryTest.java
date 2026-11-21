// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.block.entity.Hopper;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.testsupport.TestRegistries;

class HopperGeometryTest {
    // The game reads the cart's size as floats, so its box is the float width's half, not exactly 0.49.
    private static final double FLOAT_TOLERANCE = 1.0e-6;

    @BeforeAll
    static void bootstrapVanillaStatics() {
        TestRegistries.frozen();
    }

    @Test
    void theAreaIsTheVersionsPickupArea() {
        AABB suck = Hopper.SUCK_AABB;

        assertEquals(1, HopperGeometry.HOPPER_BOXES.length, "the pickup area is one column box");
        assertArrayEquals(new double[] { suck.minX, suck.minY, suck.minZ, suck.maxX, suck.maxY, suck.maxZ },
                HopperGeometry.HOPPER_BOXES[0], "the box is the game's own, relative to the hopper's block");
    }

    @Test
    void theCartNumbersAreTheCartsOwn() {
        double x = 10.0;
        double y = 64.0;
        double z = -3.0;
        AABB box = EntityTypes.HOPPER_MINECART.getDimensions().makeBoundingBox(x, y, z);

        // A hopper minecart's hopper sits at its x, half a block above its feet and its z, and the game places the
        // pickup area half a block back from that hopper position on each axis.
        assertArrayEquals(new double[] { 0.0 - 0.5, 0.5 - 0.5, 0.0 - 0.5 }, HopperGeometry.CART_HOPPER_OFFSET);
        assertArrayEquals(new double[] { box.minX - x, box.minY - y, box.minZ - z, box.maxX - x, box.maxY - y,
                box.maxZ - z }, HopperGeometry.CART_BOX, FLOAT_TOLERANCE, "the cart's box is 0.98 wide and 0.7 high");
    }
}
