// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import net.minecraft.nbt.INBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.dimension.DimensionType;
import net.minecraft.world.storage.MapData;

import world.thearchive.wdl.adapter.MapSink;

public final class MapSinkImpl implements MapSink {
    @Override
    public INBTBase serializeMap(MapData saved) {
        // write puts the live colors array into its compound rather than a copy of it, and vanilla's map packet handler
        // keeps writing received pixels into that same array.
        if (saved.dimension != null) {
            return saved.write(new NBTTagCompound()).copy();
        }
        // A filled map can reach the client with a null dimension, which write dereferences (this.dimension.getId()).
        // Stand in the overworld type for the serialize so the image still writes, then restore so the live client map
        // is left as received.
        saved.dimension = DimensionType.OVERWORLD;
        try {
            return saved.write(new NBTTagCompound()).copy();
        } finally {
            saved.dimension = null;
        }
    }
}
