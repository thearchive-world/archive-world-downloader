// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.util.BitStorage;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import world.thearchive.wdl.adapter.impl.ChunkCodecImpl;
import world.thearchive.wdl.testsupport.RegionRoundTrip;
import world.thearchive.wdl.testsupport.SyntheticChunks;
import world.thearchive.wdl.testsupport.TestRegistries;

class ChunkRoundTripTest {
    private final ChunkCodec codec = new ChunkCodecImpl();

    @Test
    void chunkRoundTripsSelfConsistently(@TempDir Path directory) {
        RegistryAccess registries = TestRegistries.frozen();

        CompoundTag tag = codec.encode(SyntheticChunks.full(registries, true), registries, false, Level.OVERWORLD);
        CompoundTag back = RegionRoundTrip.writeThenRead(directory, new ChunkPos(0, 0), tag);

        assertTrue((tag.contains("DataVersion") ? tag.getInt("DataVersion") : -1) > 0,
                "codec must stamp a DataVersion");
        assertEquals((tag.contains("DataVersion") ? tag.getInt("DataVersion") : -1),
                (back.contains("DataVersion") ? back.getInt("DataVersion") : -2));

        assertSectionsDecode(back, registries);
    }

    @Test
    void isLightOnTracksCapturedLightNotHardcoded() {
        RegistryAccess registries = TestRegistries.frozen();

        CompoundTag lit = codec.encode(SyntheticChunks.full(registries, true), registries, false, Level.OVERWORLD);
        CompoundTag dark = codec.encode(SyntheticChunks.full(registries, false), registries, false, Level.OVERWORLD);

        assertTrue(lit.getCompound("Level").getBoolean("isLightOn"), "lightCorrect chunk -> isLightOn=true");
        assertFalse(dark.getCompound("Level").getBoolean("isLightOn"), "non-lightCorrect chunk -> isLightOn omitted");
    }

    @Test
    void capturedLightRoundTripsInVanillaShape(@TempDir Path directory) {
        RegistryAccess registries = TestRegistries.frozen();
        int minSectionY = SyntheticChunks.MIN_Y;

        CompoundTag tag = codec.encode(SyntheticChunks.fullWithLight(registries), registries, false, Level.OVERWORLD);
        CompoundTag back = RegionRoundTrip.writeThenRead(directory, new ChunkPos(0, 0), tag);

        assertTrue(back.getCompound("Level").getBoolean("isLightOn"), "lit snapshot -> isLightOn=true");

        CompoundTag bottom = sectionAt(back, minSectionY);
        assertArrayEquals(SyntheticChunks.lightFill(SyntheticChunks.BLOCK_LIGHT_FILL),
                bottom.getByteArray("BlockLight"), "bottom section block light survives");
        assertArrayEquals(SyntheticChunks.lightFill(SyntheticChunks.SKY_LIGHT_FILL),
                bottom.getByteArray("SkyLight"), "bottom section sky light survives");

        CompoundTag padding = sectionAt(back, minSectionY - 1);
        assertArrayEquals(SyntheticChunks.lightFill(SyntheticChunks.SKY_LIGHT_FILL),
                padding.getByteArray("SkyLight"), "below-chunk padding sky light survives");
        assertFalse(padding.contains("BlockStates"), "padding section carries no block states");

        assertSectionsDecode(back, registries);
    }

    @Test
    void heightmapsAreComputedInTheSaveFrameNotTheClients() {
        RegistryAccess registries = TestRegistries.frozen();

        CompoundTag tag = codec.encode(belowFrameLayout(registries), registries, false, Level.OVERWORLD);

        assertEquals(71, heightAt(tag, "WORLD_SURFACE", 3, 5, SyntheticChunks.MIN_Y), "the surface above the stone");
        assertEquals(SyntheticChunks.MIN_Y, heightAt(tag, "WORLD_SURFACE", 0, 0, SyntheticChunks.MIN_Y),
                "an all-air column is the bottom of the frame");
    }

    @Test
    void everyFullHeightmapIsWrittenAtTheStorageLength() {
        RegistryAccess registries = TestRegistries.frozen();

        CompoundTag tag = codec.encode(SyntheticChunks.full(registries, true), registries, false, Level.OVERWORLD);

        CompoundTag heightmaps = tag.getCompound("Level").getCompound("Heightmaps");
        assertEquals(ImmutableSet.of("WORLD_SURFACE", "OCEAN_FLOOR", "MOTION_BLOCKING", "MOTION_BLOCKING_NO_LEAVES"),
                heightmaps.getAllKeys(), "the four FULL types, no worldgen type");
        int longs = new BitStorage(Mth.ceillog2(SyntheticChunks.HEIGHT + 1), 256).getRaw().length;
        for (String key : heightmaps.getAllKeys()) {
            assertEquals(longs, heightmaps.getLongArray(key).length, key);
        }
    }

    @Test
    void eachHeightmapUsesItsOwnSurfaceRule() {
        RegistryAccess registries = TestRegistries.frozen();
        CompoundTag tag = codec.encode(SyntheticChunks.withBlocks(registries, predicateLayout(), -4), registries,
                false, Level.OVERWORLD);
        int minY = SyntheticChunks.MIN_Y;

        assertEquals(81, heightAt(tag, "WORLD_SURFACE", 0, 0, minY), "leaves are not air");
        assertEquals(81, heightAt(tag, "MOTION_BLOCKING", 0, 0, minY), "leaves block motion");
        assertEquals(71, heightAt(tag, "MOTION_BLOCKING_NO_LEAVES", 0, 0, minY), "the stone under the leaves");
        assertEquals(81, heightAt(tag, "OCEAN_FLOOR", 0, 0, minY), "leaves block motion for the floor too");

        assertEquals(63, heightAt(tag, "WORLD_SURFACE", 1, 1, minY), "water is not air");
        assertEquals(63, heightAt(tag, "MOTION_BLOCKING", 1, 1, minY), "a fluid blocks motion");
        assertEquals(63, heightAt(tag, "MOTION_BLOCKING_NO_LEAVES", 1, 1, minY), "a fluid blocks motion");
        assertEquals(61, heightAt(tag, "OCEAN_FLOOR", 1, 1, minY), "the floor is under the water");

        assertEquals(65, heightAt(tag, "WORLD_SURFACE", 2, 2, minY), "grass is not air");
        assertEquals(64, heightAt(tag, "MOTION_BLOCKING", 2, 2, minY), "grass blocks nothing");
        assertEquals(64, heightAt(tag, "MOTION_BLOCKING_NO_LEAVES", 2, 2, minY), "grass blocks nothing");
        assertEquals(64, heightAt(tag, "OCEAN_FLOOR", 2, 2, minY), "grass blocks nothing");
    }

    @Test
    void theClientsFrameLeavesNoTraceInTheOutput() {
        RegistryAccess registries = TestRegistries.frozen();

        CompoundTag fromBelowTheFrame = codec.encode(SyntheticChunks.withBlocks(registries, predicateLayout(), -4),
                registries, false, Level.OVERWORLD);
        CompoundTag fromSaveFrame = codec.encode(SyntheticChunks.withBlocks(registries, predicateLayout(), 0),
                registries, false, Level.OVERWORLD);

        assertEquals(fromSaveFrame.getCompound("Level").getCompound("Heightmaps"),
                fromBelowTheFrame.getCompound("Level").getCompound("Heightmaps"),
                "the same blocks give the same maps whatever rows the client had");
    }

    @Test
    void theNetherIsComputedInItsOwnFrame() {
        RegistryAccess registries = TestRegistries.frozen();

        CompoundTag tag = codec.encode(belowFrameLayout(registries), registries, false, Level.NETHER);

        assertEquals(71, heightAt(tag, "WORLD_SURFACE", 3, 5, 0), "a 0..255 frame adds nothing");
        assertEquals(0, heightAt(tag, "WORLD_SURFACE", 0, 0, 0), "an all-air column is the bottom of the frame");
    }

    @Test
    void theEndIsComputedInItsOwnFrame() {
        RegistryAccess registries = TestRegistries.frozen();

        CompoundTag tag = codec.encode(belowFrameLayout(registries), registries, false, Level.END);

        assertEquals(71, heightAt(tag, "WORLD_SURFACE", 3, 5, 0), "a 0..255 frame adds nothing");
        assertEquals(0, heightAt(tag, "WORLD_SURFACE", 0, 0, 0), "an all-air column is the bottom of the frame");
    }

    @Test
    void sectionsBelowTheFrameAreNotWalked() {
        RegistryAccess registries = TestRegistries.frozen();
        ChunkSnapshotSource layout = SyntheticChunks.withBlocks(registries, ImmutableMap.of(
                new BlockPos(3, 70, 5), Blocks.STONE.defaultBlockState(),
                new BlockPos(0, -10, 0), Blocks.STONE.defaultBlockState()), -1);

        CompoundTag tag = codec.encode(layout, registries, false, Level.NETHER);

        assertEquals(71, heightAt(tag, "WORLD_SURFACE", 3, 5, 0), "the frame's own sections are walked");
        assertEquals(0, heightAt(tag, "WORLD_SURFACE", 0, 0, 0), "section -1 is below the nether's frame");
    }

    @Test
    void sectionsAboveTheFrameAreNotWalkedAndKeepNoBlocks() {
        RegistryAccess registries = TestRegistries.frozen();
        ChunkSnapshotSource layout = SyntheticChunks.withBlocks(registries, ImmutableMap.of(
                new BlockPos(0, 200, 0), Blocks.STONE.defaultBlockState(),
                new BlockPos(1, 255, 1), Blocks.STONE.defaultBlockState(),
                new BlockPos(2, 256, 2), Blocks.STONE.defaultBlockState(),
                new BlockPos(0, 256, 0), Blocks.STONE.defaultBlockState()), 0);

        CompoundTag tag = codec.encode(layout, registries, false, Level.OVERWORLD);

        assertEquals(201, heightAt(tag, "WORLD_SURFACE", 0, 0, SyntheticChunks.MIN_Y),
                "section 12 is inside the frame, section 16 is not");
        assertEquals(256, heightAt(tag, "WORLD_SURFACE", 1, 1, SyntheticChunks.MIN_Y),
                "section 15 is the frame's top row");
        assertEquals(SyntheticChunks.MIN_Y, heightAt(tag, "WORLD_SURFACE", 2, 2, SyntheticChunks.MIN_Y),
                "section 16 is above the frame");
        assertFalse(tag.getCompound("Level").getList("Sections", 10).stream()
                .map(t -> (CompoundTag) t)
                .anyMatch(section -> section.getByte("Y") == 16 && section.contains("BlockStates")),
                "no block data is written above the frame");
    }

    @Test
    void aChunkWithNoBlockSectionCarriesFourAllZeroMaps() {
        RegistryAccess registries = TestRegistries.frozen();
        ChunkSnapshotSource voidChunk = withSections(SyntheticChunks.full(registries, true), ImmutableList.of());

        CompoundTag heightmaps = codec.encode(voidChunk, registries, false, Level.OVERWORLD).getCompound("Level")
                .getCompound("Heightmaps");

        assertEquals(ImmutableSet.of("WORLD_SURFACE", "OCEAN_FLOOR", "MOTION_BLOCKING", "MOTION_BLOCKING_NO_LEAVES"),
                heightmaps.getAllKeys(), "a chunk with no block section still carries all four maps");
        long[] allZero = new long[new BitStorage(Mth.ceillog2(SyntheticChunks.HEIGHT + 1), 256).getRaw().length];
        for (String key : heightmaps.getAllKeys()) {
            assertArrayEquals(allZero, heightmaps.getLongArray(key), key);
        }
    }

    /**
     * Stone at (3, 70, 5) in block sections -4 through 4, starting below the save's frame, plus two light-only rows
     * inside it.
     */
    private static ChunkSnapshotSource belowFrameLayout(RegistryAccess registries) {
        return withLightOnlyRows(SyntheticChunks.withBlocks(registries,
                ImmutableMap.of(new BlockPos(3, 70, 5), Blocks.STONE.defaultBlockState()), -4), 5, 15);
    }

    /** The snapshot plus a light-only row (no block copy) at each section Y, as the capture writes them. */
    private static ChunkSnapshotSource withLightOnlyRows(ChunkSnapshotSource snapshot, int... sectionYs) {
        List<ChunkSnapshotSource.SectionData> sections = new ArrayList<>(snapshot.sections());
        for (int sectionY : sectionYs) {
            sections.add(new ChunkSnapshotSource.SectionData(sectionY, null,
                    new DataLayer(SyntheticChunks.lightFill((byte) 15)),
                    new DataLayer(SyntheticChunks.lightFill((byte) 15))));
        }
        return withSections(snapshot, sections);
    }

    private static ChunkSnapshotSource withSections(ChunkSnapshotSource snapshot,
            List<ChunkSnapshotSource.SectionData> sections) {
        return new RowsSnapshot(snapshot.chunkPos(), snapshot.gameTime(), snapshot.inhabitedTime(),
                snapshot.status(), snapshot.lightCorrect(), ImmutableList.copyOf(sections), snapshot.blockEntities(),
                snapshot.biomes());
    }

    /** Leaves over stone, water over stone, short grass over stone, one column each. */
    private static Map<BlockPos, BlockState> predicateLayout() {
        return ImmutableMap.<BlockPos, BlockState>builder()
                .put(new BlockPos(0, 80, 0), Blocks.OAK_LEAVES.defaultBlockState())
                .put(new BlockPos(0, 70, 0), Blocks.STONE.defaultBlockState())
                .put(new BlockPos(1, 62, 1), Blocks.WATER.defaultBlockState())
                .put(new BlockPos(1, 60, 1), Blocks.STONE.defaultBlockState())
                .put(new BlockPos(2, 64, 2), Blocks.GRASS.defaultBlockState())
                .put(new BlockPos(2, 63, 2), Blocks.STONE.defaultBlockState())
                .build();
    }

    /**
     * The written map's height at a column, decoded the way vanilla reads it: the stored entry plus the frame's min Y.
     */
    private static int heightAt(CompoundTag chunkTag, String map, int x, int z, int minY) {
        CompoundTag heightmaps = chunkTag.getCompound("Level").getCompound("Heightmaps");
        if (!heightmaps.contains(map, 12)) {
            throw new AssertionError("no written heightmap " + map);
        }
        long[] data = heightmaps.getLongArray(map);
        return new BitStorage(9, 256, data).get(x + z * 16) + minY;
    }

    private static CompoundTag sectionAt(CompoundTag chunkTag, int sectionY) {
        return chunkTag.getCompound("Level").getList("Sections", 10).stream().map(t -> (CompoundTag) t)
                .filter(section -> (section.contains("Y") ? section.getByte("Y") : Byte.MIN_VALUE) == sectionY)
                .findFirst()
                .orElseThrow(() -> new AssertionError("no written section at Y=" + sectionY));
    }

    /**
     * Below 1.21.2 the full {@code ChunkSerializer.read} needs a {@code ServerLevel} the headless test has none of, so
     * the section containers are decoded directly instead.
     */
    private static void assertSectionsDecode(CompoundTag chunkTag, RegistryAccess registries) {
        Registry<Biome> biomeRegistry = registries.registryOrThrow(Registry.BIOME_REGISTRY);
        CompoundTag level = chunkTag.getCompound("Level");
        for (Tag sectionTag : level.getList("Sections", 10)) {
            CompoundTag section = (CompoundTag) sectionTag;
            if (section.contains("BlockStates", 12)) {
                new LevelChunkSection(section.getByte("Y")).getStates()
                        .read(section.getList("Palette", 10), section.getLongArray("BlockStates"));
            }
        }
        int[] biomeIds = level.getIntArray("Biomes");
        assertEquals(16 * ((SyntheticChunks.HEIGHT + 3) / 4), biomeIds.length, "biomes cover the whole column");
        for (int id : biomeIds) {
            assertNotNull(biomeRegistry.byId(id), "every written biome id resolves to a registered biome");
        }
    }

    private static final class RowsSnapshot implements ChunkSnapshotSource {
        private final ChunkPos chunkPos;
        private final long gameTime;
        private final long inhabitedTime;
        private final ChunkStatus status;
        private final boolean lightCorrect;
        private final List<ChunkSnapshotSource.SectionData> sections;
        private final List<CompoundTag> blockEntities;
        private final int[] biomes;

        RowsSnapshot(ChunkPos chunkPos, long gameTime, long inhabitedTime, ChunkStatus status, boolean lightCorrect,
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
