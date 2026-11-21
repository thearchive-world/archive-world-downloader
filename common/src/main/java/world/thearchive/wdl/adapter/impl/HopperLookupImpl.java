// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.block.BlockHopper;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.init.Blocks;
import net.minecraft.util.EntitySelectors;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.DimensionType;
import net.minecraft.world.chunk.Chunk;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.compat.bobby.BobbyChunkFilter;
import world.thearchive.wdl.core.HopperLookup;

/** Reads the client's level, on the client thread only; a Bobby cached chunk is read as not loaded. */
public final class HopperLookupImpl implements HopperLookup {
    private static final int BUILD_HEIGHT = 256;

    private final BobbyChunkFilter bobbyFilter;

    public HopperLookupImpl(BobbyChunkFilter bobbyFilter) {
        this.bobbyFilter = bobbyFilter;
    }

    /** The entity stream's spelling of {@code dimension}. */
    public static String dimensionId(DimensionType dimension) {
        return dimension.getName();
    }

    @Override
    public Block at(int x, int y, int z) {
        WorldClient level = Minecraft.getMinecraft().world;
        if (level == null || y < 0 || y >= BUILD_HEIGHT) {
            return Block.UNLOADED;
        }
        Chunk chunk = level.getChunkProvider().getLoadedChunk(x >> 4, z >> 4);
        if (chunk == null || bobbyFilter.isBobbyChunk(chunk)) {
            return Block.UNLOADED;
        }
        BlockPos pos = new BlockPos(x, y, z);
        IBlockState state = chunk.getBlockState(pos);
        if (state.getBlock() instanceof BlockHopper) {
            return state.getValue(BlockHopper.ENABLED) ? Block.HOPPER_ENABLED : Block.HOPPER_DISABLED;
        }
        // The chunk's own read with CHECK, because the level's getTileEntity creates a missing block entity. A
        // cauldron or flower pot is how a translator shows a composter or decorated pot, which a hopper pulls from.
        if (chunk.getTileEntity(pos, Chunk.EnumCreateEntityType.CHECK) != null
                || state.getBlock() == Blocks.CAULDRON || state.getBlock() == Blocks.FLOWER_POT
                || isFullCube(level, pos, state)) {
            return Block.BLOCKING;
        }
        return state.getCollisionBoundingBox(level, pos) == null ? Block.EMPTY : Block.OTHER;
    }

    @Override
    public @Nullable String dimension() {
        WorldClient level = Minecraft.getMinecraft().world;
        return level == null ? null : dimensionId(level.provider.getDimensionType());
    }

    @Override
    public boolean containerEntityIn(int x, int y, int z) {
        WorldClient level = Minecraft.getMinecraft().world;
        return level != null && !level.getEntitiesInAABBexcluding(null, new AxisAlignedBB(new BlockPos(x, y, z)),
                EntitySelectors.HAS_INVENTORY).isEmpty();
    }

    private static boolean isFullCube(WorldClient level, BlockPos pos, IBlockState state) {
        AxisAlignedBB space = new AxisAlignedBB(pos);
        List<AxisAlignedBB> boxes = new ArrayList<>();
        state.addCollisionBoxToList(level, pos, space, boxes, null, false);
        return boxes.size() == 1 && boxes.get(0).equals(space);
    }
}
