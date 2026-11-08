// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.serialization.Codec;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.util.Mth;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerRO;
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
        RegistryAccess.Frozen registries = TestRegistries.frozen();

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
        RegistryAccess.Frozen registries = TestRegistries.frozen();

        CompoundTag lit = codec.encode(SyntheticChunks.full(registries, true), registries, false, Level.OVERWORLD);
        CompoundTag dark = codec.encode(SyntheticChunks.full(registries, false), registries, false, Level.OVERWORLD);

        assertTrue(lit.getBoolean("isLightOn"), "lightCorrect chunk -> isLightOn=true");
        assertFalse(dark.getBoolean("isLightOn"), "non-lightCorrect chunk -> isLightOn omitted");
    }

    @Test
    void capturedLightRoundTripsInVanillaShape(@TempDir Path directory) {
        RegistryAccess.Frozen registries = TestRegistries.frozen();
        LevelHeightAccessor heightAccessor = SyntheticChunks.heightAccessor();
        int minSectionY = heightAccessor.getMinSection();

        CompoundTag tag = codec.encode(SyntheticChunks.fullWithLight(registries), registries, false, Level.OVERWORLD);
        CompoundTag back = RegionRoundTrip.writeThenRead(directory, new ChunkPos(0, 0), tag);

        assertTrue(back.getBoolean("isLightOn"), "lit snapshot -> isLightOn=true");

        CompoundTag bottom = sectionAt(back, minSectionY);
        assertArrayEquals(SyntheticChunks.lightFill(SyntheticChunks.BLOCK_LIGHT_FILL),
                bottom.getByteArray("BlockLight"), "bottom section block light survives");
        assertArrayEquals(SyntheticChunks.lightFill(SyntheticChunks.SKY_LIGHT_FILL),
                bottom.getByteArray("SkyLight"), "bottom section sky light survives");

        CompoundTag padding = sectionAt(back, minSectionY - 1);
        assertArrayEquals(SyntheticChunks.lightFill(SyntheticChunks.SKY_LIGHT_FILL),
                padding.getByteArray("SkyLight"), "below-chunk padding sky light survives");
        assertFalse(padding.contains("block_states"), "padding section carries no block states");

        assertSectionsDecode(back, registries);
    }

    @Test
    void heightmapsAreComputedInTheSaveFrameNotTheClients() {
        RegistryAccess.Frozen registries = TestRegistries.frozen();
        ChunkSnapshotSource clientFrame = withLightOnlyRows(SyntheticChunks.withBlocks(registries,
                Map.of(new BlockPos(3, 70, 5), Blocks.STONE.defaultBlockState()), 0), -1, 16);

        CompoundTag tag = codec.encode(clientFrame, registries, false, Level.OVERWORLD);

        assertEquals(71, heightAt(tag, "WORLD_SURFACE", 3, 5, SyntheticChunks.MIN_Y), "the surface above the stone");
        assertEquals(SyntheticChunks.MIN_Y, heightAt(tag, "WORLD_SURFACE", 0, 0, SyntheticChunks.MIN_Y),
                "an all-air column is the bottom of the frame");
    }

    @Test
    void everyFullHeightmapIsWrittenAtTheStorageLength() {
        RegistryAccess.Frozen registries = TestRegistries.frozen();

        CompoundTag tag = codec.encode(SyntheticChunks.full(registries, true), registries, false, Level.OVERWORLD);

        CompoundTag heightmaps = tag.getCompound("Heightmaps");
        assertEquals(Set.of("WORLD_SURFACE", "OCEAN_FLOOR", "MOTION_BLOCKING", "MOTION_BLOCKING_NO_LEAVES"),
                heightmaps.getAllKeys(), "the four FULL types, no worldgen type");
        int longs = new SimpleBitStorage(Mth.ceillog2(SyntheticChunks.HEIGHT + 1), 256).getRaw().length;
        for (String key : heightmaps.getAllKeys()) {
            assertEquals(longs, heightmaps.getLongArray(key).length, key);
        }
    }

    @Test
    void eachHeightmapUsesItsOwnSurfaceRule() {
        RegistryAccess.Frozen registries = TestRegistries.frozen();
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
        RegistryAccess.Frozen registries = TestRegistries.frozen();

        CompoundTag fromServerFrame = codec.encode(SyntheticChunks.withBlocks(registries, predicateLayout(), -4),
                registries, false, Level.OVERWORLD);
        CompoundTag fromClientFrame = codec.encode(SyntheticChunks.withBlocks(registries, predicateLayout(), 0),
                registries, false, Level.OVERWORLD);

        assertEquals(fromServerFrame.getCompound("Heightmaps"), fromClientFrame.getCompound("Heightmaps"),
                "the same blocks give the same maps whatever rows the client had");
        assertEquals(-4, (fromServerFrame.contains("yPos") ? fromServerFrame.getInt("yPos") : Integer.MIN_VALUE),
                "yPos names the save's frame");
        assertEquals(-4, (fromClientFrame.contains("yPos") ? fromClientFrame.getInt("yPos") : Integer.MIN_VALUE),
                "yPos names the save's frame");
    }

    @Test
    void theNetherIsComputedInItsOwnFrame() {
        RegistryAccess.Frozen registries = TestRegistries.frozen();
        ChunkSnapshotSource layout = SyntheticChunks.withBlocks(registries,
                Map.of(new BlockPos(3, 70, 5), Blocks.STONE.defaultBlockState()), 0);

        CompoundTag tag = codec.encode(layout, registries, false, Level.NETHER);

        assertEquals(71, heightAt(tag, "WORLD_SURFACE", 3, 5, 0), "a 0..255 frame adds nothing");
        assertEquals(0, (tag.contains("yPos") ? tag.getInt("yPos") : Integer.MIN_VALUE), "the nether's lowest section");
    }

    @Test
    void sectionsBelowTheFrameAreNotWalked() {
        RegistryAccess.Frozen registries = TestRegistries.frozen();
        ChunkSnapshotSource layout = SyntheticChunks.withBlocks(registries, Map.of(
                new BlockPos(3, 70, 5), Blocks.STONE.defaultBlockState(),
                new BlockPos(0, -10, 0), Blocks.STONE.defaultBlockState()), -1);

        CompoundTag tag = codec.encode(layout, registries, false, Level.NETHER);

        assertEquals(71, heightAt(tag, "WORLD_SURFACE", 3, 5, 0), "the frame's own sections are walked");
        assertEquals(0, heightAt(tag, "WORLD_SURFACE", 0, 0, 0), "section -1 is below the nether's frame");
    }

    @Test
    void sectionsAboveTheFrameAreWrittenButNotWalked() {
        RegistryAccess.Frozen registries = TestRegistries.frozen();
        ChunkSnapshotSource layout = SyntheticChunks.withBlocks(registries, Map.of(
                new BlockPos(0, 300, 0), Blocks.STONE.defaultBlockState(),
                new BlockPos(1, 319, 1), Blocks.STONE.defaultBlockState(),
                new BlockPos(2, 320, 2), Blocks.STONE.defaultBlockState(),
                new BlockPos(0, 336, 0), Blocks.STONE.defaultBlockState()), 0);

        CompoundTag tag = codec.encode(layout, registries, false, Level.OVERWORLD);

        assertEquals(301, heightAt(tag, "WORLD_SURFACE", 0, 0, SyntheticChunks.MIN_Y),
                "section 18 is inside the frame, section 21 is not");
        assertEquals(320, heightAt(tag, "WORLD_SURFACE", 1, 1, SyntheticChunks.MIN_Y),
                "section 19 is the frame's top row");
        assertEquals(SyntheticChunks.MIN_Y, heightAt(tag, "WORLD_SURFACE", 2, 2, SyntheticChunks.MIN_Y),
                "section 20 is above the frame");
        sectionAt(tag, 21);
    }

    /** The snapshot plus a light-only row (no block copy) at each section Y, as the capture writes them. */
    private static ChunkSnapshotSource withLightOnlyRows(ChunkSnapshotSource snapshot, int... sectionYs) {
        List<ChunkSnapshotSource.SectionData> sections = new ArrayList<>(snapshot.sections());
        for (int sectionY : sectionYs) {
            sections.add(new ChunkSnapshotSource.SectionData(sectionY, null,
                    new DataLayer(SyntheticChunks.lightFill((byte) 15)),
                    new DataLayer(SyntheticChunks.lightFill((byte) 15))));
        }
        return new LightRowSnapshot(snapshot.chunkPos(), snapshot.gameTime(), snapshot.inhabitedTime(),
                snapshot.status(), snapshot.lightCorrect(), List.copyOf(sections), snapshot.blockEntities());
    }

    /** Leaves over stone, water over stone, short grass over stone, one column each. */
    private static Map<BlockPos, BlockState> predicateLayout() {
        return Map.of(
                new BlockPos(0, 80, 0), Blocks.OAK_LEAVES.defaultBlockState(),
                new BlockPos(0, 70, 0), Blocks.STONE.defaultBlockState(),
                new BlockPos(1, 62, 1), Blocks.WATER.defaultBlockState(),
                new BlockPos(1, 60, 1), Blocks.STONE.defaultBlockState(),
                new BlockPos(2, 64, 2), Blocks.GRASS.defaultBlockState(),
                new BlockPos(2, 63, 2), Blocks.STONE.defaultBlockState());
    }

    /**
     * The written map's height at a column, decoded the way vanilla reads it: the stored entry plus the frame's min Y.
     */
    private static int heightAt(CompoundTag chunkTag, String map, int x, int z, int minY) {
        CompoundTag heightmaps = chunkTag.getCompound("Heightmaps");
        if (!heightmaps.contains(map, Tag.TAG_LONG_ARRAY)) {
            throw new AssertionError("no written heightmap " + map);
        }
        long[] data = heightmaps.getLongArray(map);
        return new SimpleBitStorage(9, 256, data).get(x + z * 16) + minY;
    }

    private static CompoundTag sectionAt(CompoundTag chunkTag, int sectionY) {
        return chunkTag.getList("sections", Tag.TAG_COMPOUND).stream().map(t -> (CompoundTag) t)
                .filter(section -> (section.contains("Y") ? section.getByte("Y") : Byte.MIN_VALUE) == sectionY)
                .findFirst()
                .orElseThrow(() -> new AssertionError("no written section at Y=" + sectionY));
    }

    /**
     * Below 1.21.2 the full {@code ChunkSerializer.read} needs a {@code ServerLevel} the headless test has none of, so
     * the section containers are decoded directly instead.
     */
    private static void assertSectionsDecode(CompoundTag chunkTag, RegistryAccess registries) {
        Registry<Biome> biomeRegistry = registries.registryOrThrow(Registries.BIOME);
        Codec<PalettedContainer<BlockState>> blockStateCodec = PalettedContainer.codecRW(
                Block.BLOCK_STATE_REGISTRY, BlockState.CODEC, PalettedContainer.Strategy.SECTION_STATES,
                Blocks.AIR.defaultBlockState());
        Codec<PalettedContainerRO<Holder<Biome>>> biomeCodec = PalettedContainer.codecRO(
                biomeRegistry.asHolderIdMap(), biomeRegistry.holderByNameCodec(),
                PalettedContainer.Strategy.SECTION_BIOMES, biomeRegistry.getHolderOrThrow(Biomes.PLAINS));
        for (Tag sectionTag : chunkTag.getList("sections", Tag.TAG_COMPOUND)) {
            CompoundTag section = (CompoundTag) sectionTag;
            if (section.contains("block_states")) {
                assertTrue(blockStateCodec.parse(NbtOps.INSTANCE, section.get("block_states")).result().isPresent(),
                        "block_states must decode");
                assertTrue(biomeCodec.parse(NbtOps.INSTANCE, section.get("biomes")).result().isPresent(),
                        "biomes must decode");
            }
        }
    }

    private record LightRowSnapshot(ChunkPos chunkPos, long gameTime, long inhabitedTime, ChunkStatus status,
            boolean lightCorrect, List<ChunkSnapshotSource.SectionData> sections, List<CompoundTag> blockEntities)
            implements ChunkSnapshotSource {}
}
