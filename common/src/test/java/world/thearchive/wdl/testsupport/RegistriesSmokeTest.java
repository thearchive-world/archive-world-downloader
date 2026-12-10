// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.testsupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.registry.IRegistry;
import org.junit.jupiter.api.Test;

class RegistriesSmokeTest {
    @Test
    void bootstrapsAndBindsVanillaClasses() {
        TestRegistries.bootstrap();

        NBTTagCompound tag = new NBTTagCompound();
        tag.putString("wdl_test_marker", "archive");
        assertEquals("archive", tag.getString("wdl_test_marker"));

        BlockPos pos = new BlockPos(1, 2, 3);
        assertEquals(1, pos.getX());
        assertEquals(2, pos.getY());
        assertEquals(3, pos.getZ());

        ResourceLocation stoneId = new ResourceLocation("minecraft", "stone");
        assertSame(Blocks.STONE, IRegistry.BLOCK.getOrDefault(stoneId));
        assertEquals(stoneId, IRegistry.BLOCK.getKey(Blocks.STONE));

        assertSame(Block.class, IRegistry.BLOCK.getOrDefault(new ResourceLocation("minecraft", "granite")).getClass());
    }
}
