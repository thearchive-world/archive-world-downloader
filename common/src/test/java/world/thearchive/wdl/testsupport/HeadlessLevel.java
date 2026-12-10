// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.testsupport;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.fluid.Fluid;
import net.minecraft.item.crafting.RecipeManager;
import net.minecraft.profiler.Profiler;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.tags.NetworkTagManager;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EmptyTickList;
import net.minecraft.world.GameType;
import net.minecraft.world.ITickList;
import net.minecraft.world.World;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.dimension.DimensionType;
import net.minecraft.world.storage.WorldInfo;
import org.jspecify.annotations.Nullable;

public final class HeadlessLevel extends World {
    private final NetworkTagManager tags = new NetworkTagManager();

    private HeadlessLevel() {
        super(null, null,
                new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.DEFAULT), "MpServer"),
                DimensionType.OVERWORLD.create(), new Profiler(), true);
    }

    /** A fresh headless overworld; runs the vanilla bootstrap first so the dimension registry is populated. */
    public static HeadlessLevel get() {
        TestRegistries.bootstrap();
        return new HeadlessLevel();
    }

    @Override
    protected @Nullable IChunkProvider createChunkProvider() {
        return null;
    }

    @Override
    public @Nullable Chunk getChunk(int chunkX, int chunkZ) {
        return null;
    }

    @Override
    public boolean isChunkLoaded(int chunkX, int chunkZ, boolean forced) {
        return false;
    }

    @Override
    public void notifyBlockUpdate(BlockPos pos, IBlockState oldState, IBlockState newState, int flags) {}

    @Override
    public void playSound(@Nullable EntityPlayer player, double x, double y, double z, SoundEvent sound,
            SoundCategory source, float volume, float pitch) {}

    @Override
    public @Nullable Entity getEntityByID(int id) {
        return null;
    }

    @Override
    public void sendBlockBreakProgress(int breakerId, BlockPos pos, int progress) {}

    @Override
    public ITickList<Block> getPendingBlockTicks() {
        return EmptyTickList.get();
    }

    @Override
    public ITickList<Fluid> getPendingFluidTicks() {
        return EmptyTickList.get();
    }

    @Override
    public @Nullable Scoreboard getScoreboard() {
        return null;
    }

    @Override
    public @Nullable RecipeManager getRecipeManager() {
        return null;
    }

    @Override
    public NetworkTagManager getTags() {
        return this.tags;
    }
}
