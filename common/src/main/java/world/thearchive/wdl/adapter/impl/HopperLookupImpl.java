// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import net.minecraft.block.BlockHopper;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.init.Blocks;
import net.minecraft.util.EntitySelectors;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.shapes.VoxelShape;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.dimension.DimensionType;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.compat.bobby.BobbyChunkFilter;
import world.thearchive.wdl.core.HopperLookup;

/** Reads the client's level, on the client thread only; a Bobby cached chunk is read as not loaded. */
public final class HopperLookupImpl implements HopperLookup {
    private final BobbyChunkFilter bobbyFilter;

    public HopperLookupImpl(BobbyChunkFilter bobbyFilter) {
        this.bobbyFilter = bobbyFilter;
    }

    /** The entity stream's spelling of {@code dimension}. */
    public static String dimensionId(DimensionType dimension) {
        return DimensionType.getKey(dimension).toString();
    }

    @Override
    public Block at(int x, int y, int z) {
        WorldClient level = Minecraft.getInstance().world;
        if (level == null) {
            return Block.UNLOADED;
        }
        BlockPos pos = new BlockPos(x, y, z);
        if (!level.isBlockPresent(pos)) {
            return Block.UNLOADED;
        }
        Chunk chunk = level.getChunk(pos);
        if (bobbyFilter.isBobbyChunk(chunk)) {
            return Block.UNLOADED;
        }
        IBlockState state = chunk.getBlockState(pos);
        if (state.getBlock() instanceof BlockHopper) {
            return state.get(BlockHopper.ENABLED) ? Block.HOPPER_ENABLED : Block.HOPPER_DISABLED;
        }
        VoxelShape collision = state.getCollisionShape(level, pos);
        // The chunk's own read with CHECK, because the world's getTileEntity creates a missing block entity. A
        // cauldron or flower pot is how a translator shows a composter or decorated pot, which a hopper pulls from.
        if (chunk.getTileEntity(pos, Chunk.EnumCreateEntityType.CHECK) != null
                || state.getBlock() == Blocks.CAULDRON || state.getBlock() == Blocks.FLOWER_POT
                || net.minecraft.block.Block.isOpaque(collision)) {
            return Block.BLOCKING;
        }
        return collision.isEmpty() ? Block.EMPTY : Block.OTHER;
    }

    @Override
    public @Nullable String dimension() {
        WorldClient level = Minecraft.getInstance().world;
        return level == null ? null : dimensionId(level.getDimension().getType());
    }

    @Override
    public boolean containerEntityIn(int x, int y, int z) {
        WorldClient level = Minecraft.getInstance().world;
        return level != null
                && !level.getEntitiesInAABBexcluding((Entity) null, new AxisAlignedBB(new BlockPos(x, y, z)),
                        EntitySelectors.HAS_INVENTORY).isEmpty();
    }
}
