// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.reobftest;

import java.util.List;
import net.minecraft.block.state.IBlockState;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.state.IProperty;
import net.minecraft.util.DamageSource;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3i;
import net.minecraft.wdlfixture.AbsentDescriptorType;
import net.minecraft.wdlfixture.AbsentSignatureType;
import org.jspecify.annotations.Nullable;

// Negative reobf fixture. Its compiled bytecode carries MCP member names in the constant pool (putString, putInt, down,
// getX, has, getInt and the fields RayTraceResult.type and DamageSource.FALL), where a reobfuscated class carries
// searge ids. getX is declared on Vec3i, BlockPos's superclass, so the scan finds it only by walking the superclasses.
// has is declared on IStateHolder, an interface IBlockState extends, so the scan finds it only by walking the
// interfaces. getInt and FALL are each also the real name of a member outside the owner's hierarchy. compareTo is a
// real name declared on Vec3i, so the scan must leave the call on BlockPos unflagged. Two members each name one
// net/minecraft type absent from joined.tsrg, SIGNATURE_ONLY in its generic signature alone and descriptorOnly in its
// method descriptor alone. Neither type's class file is in the scanned jar, where its own header would name the type
// too.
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

    public static boolean interfaceMember(IBlockState state, IProperty<?> property) {
        return state.has(property);
    }

    public static int collidingMethod(NBTTagCompound tag) {
        return tag.getInt("depth");
    }

    public static DamageSource collidingField() {
        return DamageSource.FALL;
    }

    public static int keptInherited(BlockPos pos, Vec3i other) {
        return pos.compareTo(other);
    }

    public static @Nullable AbsentDescriptorType descriptorOnly() {
        return null;
    }
}
