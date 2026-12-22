// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.reobftest;

import java.util.List;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.wdlfixture.AbsentDescriptorType;
import net.minecraft.wdlfixture.AbsentSignatureType;
import org.jspecify.annotations.Nullable;

// Negative reobf fixture. Its compiled bytecode carries MCP member names in the constant pool (putString, putInt, down,
// getX and the field RayTraceResult.type), where a reobfuscated class carries searge ids. getX is declared on Vec3i,
// BlockPos's superclass, so the scan finds it only by walking the superclasses. Two members each name one net/minecraft
// type absent from joined.tsrg, SIGNATURE_ONLY in its generic signature alone and descriptorOnly in its method
// descriptor alone. Neither type's class file is in the scanned jar, where its own header would name the type too.
public final class ReobfNegativeFixture {
    public static final @Nullable List<AbsentSignatureType> SIGNATURE_ONLY = null;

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

    public static @Nullable AbsentDescriptorType descriptorOnly() {
        return null;
    }
}
