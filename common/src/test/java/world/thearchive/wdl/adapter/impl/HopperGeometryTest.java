// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import net.minecraft.entity.item.EntityMinecartHopper;
import net.minecraft.util.math.AxisAlignedBB;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.testsupport.HeadlessLevel;
import world.thearchive.wdl.testsupport.TestRegistries;

class HopperGeometryTest {
    // The game reads the cart's size as floats, so its box is the float width's half, not exactly 0.49.
    private static final double FLOAT_TOLERANCE = 1.0e-6;

    @BeforeAll
    static void bootstrapVanillaStatics() {
        TestRegistries.bootstrap();
    }

    @Test
    void theAreaIsTheVersionsPickupArea() {
        // TileEntityHopper.getCaptureItems builds its box inline: half a block each way sideways from the hopper's
        // center, and from the center's height up 1.5 blocks.
        assertEquals(1, HopperGeometry.HOPPER_BOXES.length, "the pickup area is one box");
        assertArrayEquals(new double[] { 0.0, 0.5, 0.0, 1.0, 2.0, 1.0 }, HopperGeometry.HOPPER_BOXES[0],
                "the box is the game's own, relative to the hopper's block");
    }

    @Test
    void theCartNumbersAreTheCartsOwn() {
        double x = 10.0;
        double y = 64.0;
        double z = -3.0;
        EntityMinecartHopper cart = new EntityMinecartHopper(HeadlessLevel.get());
        cart.setPosition(x, y, z);
        AxisAlignedBB box = cart.getEntityBoundingBox();

        // A hopper minecart's hopper sits at its x, half a block above its feet and its z, where a hopper block's sits
        // at its center, so the cart's offset is that point less half a block on each axis.
        assertArrayEquals(new double[] { 0.0 - 0.5, 0.5 - 0.5, 0.0 - 0.5 }, HopperGeometry.CART_HOPPER_OFFSET);
        assertArrayEquals(new double[] { box.minX - x, box.minY - y, box.minZ - z, box.maxX - x, box.maxY - y,
                box.maxZ - z }, HopperGeometry.CART_BOX, FLOAT_TOLERANCE, "the cart's box is 0.98 wide and 0.7 high");
    }
}
