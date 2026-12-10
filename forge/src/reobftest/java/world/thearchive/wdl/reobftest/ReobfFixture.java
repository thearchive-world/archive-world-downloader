// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.reobftest;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;

public final class ReobfFixture {

    private ReobfFixture() {}

    public static NBTTagCompound encode(BlockPos pos) {
        NBTTagCompound tag = new NBTTagCompound();
        BlockPos anchor = pos.down().up();
        tag.putInt("marker", anchor == pos ? 1 : 0);
        tag.putString("id", "wdl");
        return tag;
    }

    public static int decode(NBTTagCompound tag) {
        return tag.getInt("marker") + tag.getString("id").length();
    }
}
