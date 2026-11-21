// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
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
        return DimensionType.getName(dimension).toString();
    }

    @Override
    public Block at(int x, int y, int z) {
        MultiPlayerLevel level = Minecraft.getInstance().level;
        if (level == null) {
            return Block.UNLOADED;
        }
        BlockPos pos = new BlockPos(x, y, z);
        if (!level.isLoaded(pos)) {
            return Block.UNLOADED;
        }
        LevelChunk chunk = level.getChunkAt(pos);
        if (bobbyFilter.isBobbyChunk(chunk)) {
            return Block.UNLOADED;
        }
        BlockState state = chunk.getBlockState(pos);
        if (state.getBlock() instanceof HopperBlock) {
            return state.getValue(HopperBlock.ENABLED) ? Block.HOPPER_ENABLED : Block.HOPPER_DISABLED;
        }
        VoxelShape collision = state.getCollisionShape(level, pos);
        // The chunk's own read with CHECK, because the level's getBlockEntity creates a missing block entity. A
        // cauldron or flower pot is how a translator shows a composter or decorated pot, which a hopper pulls from.
        if (chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK) != null
                || state.getBlock() == Blocks.CAULDRON || state.getBlock() == Blocks.FLOWER_POT
                || net.minecraft.world.level.block.Block.isShapeFullBlock(collision)) {
            return Block.BLOCKING;
        }
        return collision.isEmpty() ? Block.EMPTY : Block.OTHER;
    }

    @Override
    public @Nullable String dimension() {
        MultiPlayerLevel level = Minecraft.getInstance().level;
        return level == null ? null : dimensionId(level.getDimension().getType());
    }

    @Override
    public boolean containerEntityIn(int x, int y, int z) {
        MultiPlayerLevel level = Minecraft.getInstance().level;
        return level != null && !level.getEntities((Entity) null, new AABB(new BlockPos(x, y, z)),
                EntitySelector.CONTAINER_ENTITY_SELECTOR).isEmpty();
    }
}
