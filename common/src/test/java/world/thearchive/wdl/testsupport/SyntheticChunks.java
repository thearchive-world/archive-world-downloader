// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.testsupport;

import com.google.common.collect.ImmutableList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.registry.IRegistry;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.ChunkStatus;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.gen.Heightmap;

import world.thearchive.wdl.adapter.ChunkSnapshotSource;

public final class SyntheticChunks {
    /** A standard overworld column: 0..256, so {@code minSectionY == 0}. */
    public static final int MIN_Y = 0;
    public static final int HEIGHT = 256;
    public static final long GAME_TIME = 1234L;

    /**
     * The terminal LEVELCHUNK status a saved full chunk carries, {@code "postprocessed"} in its NBT.
     */
    private static final ChunkStatus FULL = ChunkStatus.POSTPROCESSED;

    public static final long WORLD_SURFACE_SENTINEL = 0x0102030405060708L;

    /** Uniform per-cell light levels for the lit fixture, distinct so a swapped layer is caught. */
    public static final byte BLOCK_LIGHT_FILL = 7;
    public static final byte SKY_LIGHT_FILL = 15;

    /**
     * Packed long[] length of a 256-tall world's heightmap.
     */
    private static final int HEIGHTMAP_LONGS = 36;

    private SyntheticChunks() {}

    /**
     * A FULL chunk at (0,0): a single stone block in the bottom section, the rest air, PLAINS biomes.
     */
    public static ChunkSnapshotSource full(boolean lightCorrect) {
        return fullWithBlockEntities(lightCorrect, ImmutableList.of());
    }

    /**
     * As {@link #full} but with the given block-entity NBT (saved form, each carrying its own {@code id} +
     * {@code x/y/z}).
     */
    public static ChunkSnapshotSource fullWithBlockEntities(boolean lightCorrect,
            List<NBTTagCompound> blockEntities) {
        return fullWithBlockEntities(lightCorrect, blockEntities, true);
    }

    /**
     * As {@link #fullWithBlockEntities} without the producer-shape check.
     */
    public static ChunkSnapshotSource fullWithMalformedBlockEntities(boolean lightCorrect,
            List<NBTTagCompound> blockEntities) {
        return fullWithBlockEntities(lightCorrect, blockEntities, false);
    }

    private static ChunkSnapshotSource fullWithBlockEntities(boolean lightCorrect,
            List<NBTTagCompound> blockEntities, boolean checkShape) {
        TestRegistries.bootstrap();
        int minSectionY = MIN_Y;

        ChunkSection bottom = new ChunkSection(minSectionY << 4, true);
        bottom.set(0, 0, 0, Blocks.STONE.getDefaultState());
        ChunkSection air = new ChunkSection((minSectionY + 1) << 4, true);

        List<ChunkSnapshotSource.SectionData> sections = new ArrayList<>();
        sections.add(new ChunkSnapshotSource.SectionData(minSectionY, bottom, null, null));
        sections.add(new ChunkSnapshotSource.SectionData(minSectionY + 1, air, null, null));

        return new Snapshot(
                new ChunkPos(0, 0), minSectionY, GAME_TIME, 0L, FULL,
                lightCorrect, standardHeightmaps(), sections, saved(blockEntities, checkShape),
                plainsBiomes());
    }

    /**
     * Every block entity, checked against its producer's shape when {@code checkShape} is set; without the check a
     * snapshot is a way a hand-built block entity reaches production code unchecked.
     */
    private static List<NBTTagCompound> saved(List<NBTTagCompound> blockEntities, boolean checkShape) {
        List<NBTTagCompound> stamped = new ArrayList<>();
        for (NBTTagCompound blockEntity : blockEntities) {
            NBTTagCompound copy = blockEntity.copy();
            if (checkShape) {
                FixtureFidelity.assertBlockEntityShape(copy);
            }
            copy.putBoolean(FixtureFidelity.KEEP_PACKED, false);
            stamped.add(copy);
        }
        return ImmutableList.copyOf(stamped);
    }

    private static Map<Heightmap.Type, long[]> standardHeightmaps() {
        Map<Heightmap.Type, long[]> heightmaps = new EnumMap<>(Heightmap.Type.class);
        heightmaps.put(Heightmap.Type.OCEAN_FLOOR, new long[HEIGHTMAP_LONGS]);
        heightmaps.put(Heightmap.Type.WORLD_SURFACE, filled(WORLD_SURFACE_SENTINEL));
        heightmaps.put(Heightmap.Type.MOTION_BLOCKING, new long[HEIGHTMAP_LONGS]);
        heightmaps.put(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, new long[HEIGHTMAP_LONGS]);
        return heightmaps;
    }

    /**
     * A snapshot of {@code worldPos}'s chunk carrying {@code state} at {@code worldPos}.
     */
    public static ChunkSnapshotSource withBlockAt(BlockPos worldPos, IBlockState state) {
        TestRegistries.bootstrap();
        ChunkSection section = new ChunkSection((worldPos.getY() >> 4) << 4, true);
        section.set(worldPos.getX() & 15, worldPos.getY() & 15, worldPos.getZ() & 15, state);
        List<ChunkSnapshotSource.SectionData> sections = ImmutableList
                .of(new ChunkSnapshotSource.SectionData(worldPos.getY() >> 4, section, null, null));
        return new Snapshot(
                new ChunkPos(worldPos), MIN_Y, GAME_TIME, 0L, FULL,
                true, new EnumMap<>(Heightmap.Type.class), sections, ImmutableList.of(), plainsBiomes());
    }

    /**
     * As {@link #withBlockAt} but also carrying {@code blockEntity} in the snapshot's block-entity list.
     */
    public static ChunkSnapshotSource withBlockEntityAt(BlockPos worldPos,
            IBlockState state, NBTTagCompound blockEntity) {
        return withBlockEntityAt(worldPos, state, blockEntity, true);
    }

    public static ChunkSnapshotSource withMalformedBlockEntityAt(BlockPos worldPos,
            IBlockState state, NBTTagCompound blockEntity) {
        return withBlockEntityAt(worldPos, state, blockEntity, false);
    }

    private static ChunkSnapshotSource withBlockEntityAt(BlockPos worldPos,
            IBlockState state, NBTTagCompound blockEntity, boolean checkShape) {
        TestRegistries.bootstrap();
        ChunkSection section = new ChunkSection((worldPos.getY() >> 4) << 4, true);
        section.set(worldPos.getX() & 15, worldPos.getY() & 15, worldPos.getZ() & 15, state);
        List<ChunkSnapshotSource.SectionData> sections = ImmutableList
                .of(new ChunkSnapshotSource.SectionData(worldPos.getY() >> 4, section, null, null));
        return new Snapshot(
                new ChunkPos(worldPos), MIN_Y, GAME_TIME, 0L, FULL,
                true, new EnumMap<>(Heightmap.Type.class), sections, saved(ImmutableList.of(blockEntity), checkShape),
                plainsBiomes());
    }

    /**
     * As {@link #full} with {@code lightCorrect=true} and captured light layers, including a below-chunk padding
     * section (sky only, null chunk section), the higher-band shape a light engine's padded range produces. Proves the
     * encode slice writes the vanilla section-resident {@code BlockLight}/{@code SkyLight} shape and drops the
     * null-section pad, which has no home in this band's 0..15 block column.
     */
    public static ChunkSnapshotSource fullWithLight() {
        TestRegistries.bootstrap();
        int minSectionY = MIN_Y;

        ChunkSection bottom = new ChunkSection(minSectionY << 4, true);
        bottom.set(0, 0, 0, Blocks.STONE.getDefaultState());
        ChunkSection air = new ChunkSection((minSectionY + 1) << 4, true);

        List<ChunkSnapshotSource.SectionData> sections = new ArrayList<>();
        sections.add(new ChunkSnapshotSource.SectionData(minSectionY - 1, null, null,
                new NibbleArray(lightFill(SKY_LIGHT_FILL))));
        sections.add(new ChunkSnapshotSource.SectionData(minSectionY, bottom,
                new NibbleArray(lightFill(BLOCK_LIGHT_FILL)), new NibbleArray(lightFill(SKY_LIGHT_FILL))));
        sections.add(new ChunkSnapshotSource.SectionData(minSectionY + 1, air, null,
                new NibbleArray(lightFill(SKY_LIGHT_FILL))));

        return new Snapshot(new ChunkPos(0, 0), minSectionY, GAME_TIME, 0L, FULL,
                true, standardHeightmaps(), ImmutableList.copyOf(sections), ImmutableList.of(),
                plainsBiomes());
    }

    /** A 2048-byte nibble array with every cell at {@code level} (both nibbles of each byte). */
    public static byte[] lightFill(byte level) {
        byte[] data = new byte[2048];
        Arrays.fill(data, (byte) ((level & 15) | ((level & 15) << 4)));
        return data;
    }

    private static long[] filled(long value) {
        long[] data = new long[HEIGHTMAP_LONGS];
        Arrays.fill(data, value);
        return data;
    }

    private static int[] plainsBiomes() {
        int plainsId = IRegistry.BIOME.getId(Biomes.PLAINS);
        int[] biomes = new int[16 * 16];
        Arrays.fill(biomes, plainsId);
        return biomes;
    }

    private static final class Snapshot implements ChunkSnapshotSource {
        private final ChunkPos chunkPos;
        private final int minSectionY;
        private final long gameTime;
        private final long inhabitedTime;
        private final ChunkStatus status;
        private final boolean lightCorrect;
        private final Map<Heightmap.Type, long[]> heightmaps;
        private final List<ChunkSnapshotSource.SectionData> sections;
        private final List<NBTTagCompound> blockEntities;
        private final int[] biomes;

        Snapshot(ChunkPos chunkPos, int minSectionY, long gameTime, long inhabitedTime, ChunkStatus status,
                boolean lightCorrect, Map<Heightmap.Type, long[]> heightmaps,
                List<ChunkSnapshotSource.SectionData> sections, List<NBTTagCompound> blockEntities, int[] biomes) {
            this.chunkPos = chunkPos;
            this.minSectionY = minSectionY;
            this.gameTime = gameTime;
            this.inhabitedTime = inhabitedTime;
            this.status = status;
            this.lightCorrect = lightCorrect;
            this.heightmaps = heightmaps;
            this.sections = sections;
            this.blockEntities = blockEntities;
            this.biomes = biomes;
        }

        @Override
        public ChunkPos chunkPos() {
            return chunkPos;
        }

        @Override
        public int minSectionY() {
            return minSectionY;
        }

        @Override
        public long gameTime() {
            return gameTime;
        }

        @Override
        public long inhabitedTime() {
            return inhabitedTime;
        }

        @Override
        public ChunkStatus status() {
            return status;
        }

        @Override
        public boolean lightCorrect() {
            return lightCorrect;
        }

        @Override
        public Map<Heightmap.Type, long[]> heightmaps() {
            return heightmaps;
        }

        @Override
        public List<ChunkSnapshotSource.SectionData> sections() {
            return sections;
        }

        @Override
        public List<NBTTagCompound> blockEntities() {
            return blockEntities;
        }

        @Override
        public int[] biomes() {
            return biomes;
        }
    }
}
