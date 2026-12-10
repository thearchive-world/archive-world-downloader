// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import java.util.List;
import java.util.Map;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.ChunkStatus;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.gen.Heightmap;
import org.jspecify.annotations.Nullable;

/**
 * All accessors must return data already detached from any live game structure (section copies, cloned light/heightmap
 * arrays, block-entity NBT) so nothing mutable crosses to the save writer thread.
 */
public interface ChunkSnapshotSource {
    ChunkPos chunkPos();

    int minSectionY();

    /** Game time stamped as {@code LastUpdate}. */
    long gameTime();

    long inhabitedTime();

    ChunkStatus status();

    /** Whether the captured light is authoritative for this chunk. */
    boolean lightCorrect();

    /**
     * Heightmaps present on the chunk, keyed by type (raw packed {@code long[]}). May include client-irrelevant
     * entries; the codec selects which to persist.
     */
    Map<Heightmap.Type, long[]> heightmaps();

    /** Per-section snapshot: a section copy plus the captured block/sky light layers (either may be null). */
    List<SectionData> sections();

    /** Block-entity NBT in saved form. */
    List<NBTTagCompound> blockEntities();

    /**
     * Per-chunk biome registry ids (vanilla {@code Level.Biomes}).
     */
    int[] biomes();

    static final class SectionData {
        private final int y;
        private final @Nullable ChunkSection chunkSection;
        private final @Nullable NibbleArray blockLight;
        private final @Nullable NibbleArray skyLight;

        public SectionData(int y, @Nullable ChunkSection chunkSection, @Nullable NibbleArray blockLight,
                @Nullable NibbleArray skyLight) {
            this.y = y;
            this.chunkSection = chunkSection;
            this.blockLight = blockLight;
            this.skyLight = skyLight;
        }

        public int y() {
            return y;
        }

        public @Nullable ChunkSection chunkSection() {
            return chunkSection;
        }

        public @Nullable NibbleArray blockLight() {
            return blockLight;
        }

        public @Nullable NibbleArray skyLight() {
            return skyLight;
        }
    }
}
