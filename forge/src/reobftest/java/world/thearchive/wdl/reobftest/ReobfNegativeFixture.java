// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.reobftest;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;

// Negative reobf fixture. Its compiled bytecode carries MCP member names in the constant pool (putString, putInt, down,
// getX and the field RayTraceResult.type), where a reobfuscated class carries searge ids. getX is declared on Vec3i,
// BlockPos's superclass, so the scan finds it only by walking the superclasses.
public final class ReobfNegativeFixture {
    private ReobfNegativeFixture() {}

    public static NBTTagCompound write(BlockPos pos) {
        NBTTagCompound tag = new NBTTagCompound();
        BlockPos anchor = pos.down();
        tag.putInt("depth", anchor == pos ? 0 : 1);
        tag.putString("id", "wdl");
        return tag;
    }

    public static Object leakField(RayTraceResult hit) {
        return hit.type;
    }

    public static int inheritedMember(BlockPos pos) {
        return pos.getX();
    }
}
