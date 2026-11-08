// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.testsupport;

import com.google.common.collect.ImmutableList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunkSection;

import world.thearchive.wdl.adapter.ChunkSnapshotSource;

public final class SyntheticChunks {
    /** A standard overworld column: 0..256, so {@code minSectionY == 0}. */
    public static final int MIN_Y = 0;
    public static final int HEIGHT = 256;
    public static final long GAME_TIME = 1234L;

    /** Uniform per-cell light levels for the lit fixture, distinct so a swapped layer is caught. */
    public static final byte BLOCK_LIGHT_FILL = 7;
    public static final byte SKY_LIGHT_FILL = 15;

    private SyntheticChunks() {}

    /**
     * A FULL chunk at (0,0): a single stone block in the bottom section, the rest air, PLAINS biomes.
     * {@code lightCorrect} is caller-controlled so a test can prove {@code isLightOn} tracks the flag rather than being
     * hardcoded.
     */
    public static ChunkSnapshotSource full(RegistryAccess registries, boolean lightCorrect) {
        return fullWithBlockEntities(registries, lightCorrect, ImmutableList.of());
    }

    /**
     * As {@link #full} but with the given block-entity NBT (saved form, each carrying its own {@code id} +
     * {@code x/y/z}).
     */
    public static ChunkSnapshotSource fullWithBlockEntities(RegistryAccess registries, boolean lightCorrect,
            List<CompoundTag> blockEntities) {
        return fullWithBlockEntities(registries, lightCorrect, blockEntities, true);
    }

    /**
     * As {@link #fullWithBlockEntities} without the producer-shape check.
     */
    public static ChunkSnapshotSource fullWithMalformedBlockEntities(RegistryAccess registries,
            boolean lightCorrect, List<CompoundTag> blockEntities) {
        return fullWithBlockEntities(registries, lightCorrect, blockEntities, false);
    }

    private static ChunkSnapshotSource fullWithBlockEntities(RegistryAccess registries, boolean lightCorrect,
            List<CompoundTag> blockEntities, boolean checkShape) {
        int minSectionY = MIN_Y;

        LevelChunkSection bottom = new LevelChunkSection(minSectionY);
        bottom.setBlockState(0, 0, 0, Blocks.STONE.defaultBlockState());
        LevelChunkSection air = new LevelChunkSection(minSectionY + 1);

        List<ChunkSnapshotSource.SectionData> sections = new ArrayList<>();
        sections.add(new ChunkSnapshotSource.SectionData(minSectionY, bottom, null, null));
        sections.add(new ChunkSnapshotSource.SectionData(minSectionY + 1, air, null, null));

        return new Snapshot(
                new ChunkPos(0, 0), GAME_TIME, 0L, ChunkStatus.FULL,
                lightCorrect, sections, saved(blockEntities, checkShape), plainsBiomes(registries));
    }

    /**
     * Every block entity, checked against its producer's shape when {@code checkShape} is set; without the check a
     * snapshot is a way a hand-built block entity reaches production code unchecked.
     */
    private static List<CompoundTag> saved(List<CompoundTag> blockEntities, boolean checkShape) {
        List<CompoundTag> stamped = new ArrayList<>();
        for (CompoundTag blockEntity : blockEntities) {
            CompoundTag copy = blockEntity.copy();
            if (checkShape) {
                FixtureFidelity.assertBlockEntityShape(copy);
            }
            copy.putBoolean(FixtureFidelity.KEEP_PACKED, false);
            stamped.add(copy);
        }
        return ImmutableList.copyOf(stamped);
    }

    /**
     * A snapshot of {@code worldPos}'s chunk carrying {@code state} at {@code worldPos}.
     */
    public static ChunkSnapshotSource withBlockAt(RegistryAccess registries, BlockPos worldPos, BlockState state) {
        LevelChunkSection section = new LevelChunkSection(worldPos.getY() >> 4);
        section.setBlockState(worldPos.getX() & 15, worldPos.getY() & 15, worldPos.getZ() & 15, state);
        List<ChunkSnapshotSource.SectionData> sections = ImmutableList
                .of(new ChunkSnapshotSource.SectionData(worldPos.getY() >> 4, section, null, null));
        return new Snapshot(
                new ChunkPos(worldPos), GAME_TIME, 0L, ChunkStatus.FULL,
                true, sections, ImmutableList.of(), plainsBiomes(registries));
    }

    /**
     * A FULL chunk at (0,0) carrying {@code blocks} at their absolute positions (all in chunk 0,0), with a block
     * section for every section from {@code lowestSectionY} up to the highest position's section, the rest air; the
     * frame a client held is expressed only by which section rows exist.
     */
    public static ChunkSnapshotSource withBlocks(RegistryAccess registries, Map<BlockPos, BlockState> blocks,
            int lowestSectionY) {
        int highestSectionY = lowestSectionY;
        for (BlockPos blockPos : blocks.keySet()) {
            highestSectionY = Math.max(highestSectionY, blockPos.getY() >> 4);
        }
        Map<Integer, LevelChunkSection> bySection = new TreeMap<>();
        for (int sectionY = lowestSectionY; sectionY <= highestSectionY; sectionY++) {
            bySection.put(sectionY, new LevelChunkSection(sectionY));
        }
        blocks.forEach((blockPos, state) -> bySection.get(blockPos.getY() >> 4)
                .setBlockState(blockPos.getX() & 15, blockPos.getY() & 15, blockPos.getZ() & 15, state));
        List<ChunkSnapshotSource.SectionData> sections = new ArrayList<>();
        bySection.forEach((sectionY, section) -> sections
                .add(new ChunkSnapshotSource.SectionData(sectionY, section, null, null)));
        return new Snapshot(new ChunkPos(0, 0), GAME_TIME, 0L, ChunkStatus.FULL, true,
                ImmutableList.copyOf(sections), ImmutableList.of(), plainsBiomes(registries));
    }

    /**
     * As {@link #withBlockAt} but also carrying {@code blockEntity} in the snapshot's block-entity list.
     */
    public static ChunkSnapshotSource withBlockEntityAt(RegistryAccess registries, BlockPos worldPos,
            BlockState state, CompoundTag blockEntity) {
        return withBlockEntityAt(registries, worldPos, state, blockEntity, true);
    }

    public static ChunkSnapshotSource withMalformedBlockEntityAt(RegistryAccess registries, BlockPos worldPos,
            BlockState state, CompoundTag blockEntity) {
        return withBlockEntityAt(registries, worldPos, state, blockEntity, false);
    }

    private static ChunkSnapshotSource withBlockEntityAt(RegistryAccess registries, BlockPos worldPos,
            BlockState state, CompoundTag blockEntity, boolean checkShape) {
        LevelChunkSection section = new LevelChunkSection(worldPos.getY() >> 4);
        section.setBlockState(worldPos.getX() & 15, worldPos.getY() & 15, worldPos.getZ() & 15, state);
        List<ChunkSnapshotSource.SectionData> sections = ImmutableList
                .of(new ChunkSnapshotSource.SectionData(worldPos.getY() >> 4, section, null, null));
        return new Snapshot(
                new ChunkPos(worldPos), GAME_TIME, 0L, ChunkStatus.FULL,
                true, sections, saved(ImmutableList.of(blockEntity), checkShape), plainsBiomes(registries));
    }

    /**
     * As {@link #full} with {@code lightCorrect=true} and captured light layers, including a below-chunk padding
     * section (sky only, null chunk section), the shape the light engine's padded range produces. Proves the encode
     * slice writes the vanilla {@code BlockLight}/{@code SkyLight}/{@code isLightOn} shape and that a null-section
     * entry survives write and parse.
     */
    public static ChunkSnapshotSource fullWithLight(RegistryAccess registries) {
        int minSectionY = MIN_Y;

        LevelChunkSection bottom = new LevelChunkSection(minSectionY);
        bottom.setBlockState(0, 0, 0, Blocks.STONE.defaultBlockState());
        LevelChunkSection air = new LevelChunkSection(minSectionY + 1);

        List<ChunkSnapshotSource.SectionData> sections = new ArrayList<>();
        sections.add(new ChunkSnapshotSource.SectionData(minSectionY - 1, null, null,
                new DataLayer(lightFill(SKY_LIGHT_FILL))));
        sections.add(new ChunkSnapshotSource.SectionData(minSectionY, bottom,
                new DataLayer(lightFill(BLOCK_LIGHT_FILL)), new DataLayer(lightFill(SKY_LIGHT_FILL))));
        sections.add(new ChunkSnapshotSource.SectionData(minSectionY + 1, air, null,
                new DataLayer(lightFill(SKY_LIGHT_FILL))));

        return new Snapshot(new ChunkPos(0, 0), GAME_TIME, 0L, ChunkStatus.FULL,
                true, ImmutableList.copyOf(sections), ImmutableList.of(), plainsBiomes(registries));
    }

    /** A 2048-byte nibble array with every cell at {@code level} (both nibbles of each byte). */
    public static byte[] lightFill(byte level) {
        byte[] data = new byte[2048];
        Arrays.fill(data, (byte) ((level & 15) | ((level & 15) << 4)));
        return data;
    }

    private static int[] plainsBiomes(RegistryAccess registries) {
        Registry<Biome> biomeRegistry = registries.registryOrThrow(Registry.BIOME_REGISTRY);
        int plainsId = biomeRegistry.getId(biomeRegistry.getOrThrow(Biomes.PLAINS));
        int[] biomes = new int[16 * ((HEIGHT + 3) / 4)];
        Arrays.fill(biomes, plainsId);
        return biomes;
    }

    private static final class Snapshot implements ChunkSnapshotSource {
        private final ChunkPos chunkPos;
        private final long gameTime;
        private final long inhabitedTime;
        private final ChunkStatus status;
        private final boolean lightCorrect;
        private final List<ChunkSnapshotSource.SectionData> sections;
        private final List<CompoundTag> blockEntities;
        private final int[] biomes;

        Snapshot(ChunkPos chunkPos, long gameTime, long inhabitedTime, ChunkStatus status, boolean lightCorrect,
                List<ChunkSnapshotSource.SectionData> sections, List<CompoundTag> blockEntities, int[] biomes) {
            this.chunkPos = chunkPos;
            this.gameTime = gameTime;
            this.inhabitedTime = inhabitedTime;
            this.status = status;
            this.lightCorrect = lightCorrect;
            this.sections = sections;
            this.blockEntities = blockEntities;
            this.biomes = biomes;
        }

        @Override
        public ChunkPos chunkPos() {
            return chunkPos;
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
        public List<ChunkSnapshotSource.SectionData> sections() {
            return sections;
        }

        @Override
        public List<CompoundTag> blockEntities() {
            return blockEntities;
        }

        @Override
        public int[] biomes() {
            return biomes;
        }
    }
}
