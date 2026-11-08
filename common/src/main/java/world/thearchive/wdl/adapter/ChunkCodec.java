// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;

public interface ChunkCodec {
    /**
     * Snapshot {@code chunk} (with its level) into an immutable {@link ChunkSnapshotSource} on the main thread,
     * detached so it may cross to the save writer thread for {@link #encode}.
     */
    ChunkSnapshotSource capture(LevelChunk chunk, RegistryAccess registries);

    /**
     * Encode an already-captured {@link ChunkSnapshotSource} to the vanilla region-file NBT. When
     * {@code synthesizeBlending} is set, on a version whose world generation blends old chunks, the chunk carries a
     * synthesized {@code blending_data} marker so a freshly generated neighbor blends against it instead of walling; on
     * other versions the encode ignores the flag. {@code targetDimension} is the vanilla dimension the chunk is written
     * under (a {@code VanillaDimensions.forType} result); it selects the save frame the heightmaps are computed in and,
     * with {@code synthesizeBlending}, the blending marker.
     */
    CompoundTag encode(ChunkSnapshotSource snapshot, RegistryAccess registries, boolean synthesizeBlending,
            ResourceKey<Level> targetDimension);
}
