// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import it.unimi.dsi.fastutil.shorts.ShortList;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagLongArray;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.registry.IRegistry;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.ChunkStatus;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;
import net.minecraft.world.gen.Heightmap;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.adapter.ChunkCodec;
import world.thearchive.wdl.adapter.ChunkSnapshotSource;

public final class ChunkCodecImpl implements ChunkCodec {
    private static final ShortList[] NO_POST_PROCESSING = new ShortList[0];

    // The 1.13.2 chunk NBT version. Vanilla's AnvilChunkLoader stamps this literal, and it is what a 1.13.2 client
    // reads back as the chunk DataVersion.
    private static final int CHUNK_DATA_VERSION = 1631;

    private static final int SECTION_LAYER_BYTES = 2048;

    private static final int MIN_BLOCK_SECTION = 0;
    private static final int MAX_BLOCK_SECTION = 15;

    /**
     * Snapshot a live client chunk on the main thread (block-state section copies, per-chunk biomes, cloned
     * heightmaps), detached so none of them crosses live to the async IO worker.
     *
     * <p>Light is read off each section's own layers: the block layer is always present, and the sky layer only in a
     * dimension that has sky light. A copy is taken so nothing live crosses to the writer thread.
     *
     * <p>Below 1.15 a block entity's items serialize through vanilla {@code ItemStack.write}, which puts the live
     * stack's own {@code tag} compound into its output, so each block-entity tag is detached before the snapshot
     * carries it: the snapshot is encoded on the writer thread, and the client keeps nothing it could reach.
     */
    @Override
    public ChunkSnapshotSource capture(Chunk chunk) {
        World level = chunk.getWorld();
        ChunkPos pos = chunk.getPos();
        boolean hasSkyLight = level.getDimension().hasSkyLight();

        ChunkSection[] sections = chunk.getSections();
        int minSectionY = 0;
        List<ChunkSnapshotSource.SectionData> sectionData = new ArrayList<>(sections.length);
        for (int sectionY = 0; sectionY < sections.length; sectionY++) {
            // A null slot is an all-air, untransmitted section.
            ChunkSection live = sections[sectionY];
            if (live == null) {
                continue;
            }
            NibbleArray blockLight = copyLayer(live.getBlockLight());
            NibbleArray skyLight = hasSkyLight ? copyLayer(live.getSkyLight()) : null;
            sectionData.add(new ChunkSnapshotSource.SectionData(sectionY,
                    copySection(sectionY, hasSkyLight, live), blockLight, skyLight));
        }

        Map<Heightmap.Type, long[]> heightmaps = new EnumMap<>(Heightmap.Type.class);
        for (Heightmap.Type type : chunk.getHeightmaps()) {
            heightmaps.put(type, chunk.getHeightmap(type).getDataArray().clone());
        }

        List<NBTTagCompound> blockEntities = new ArrayList<>();
        for (BlockPos blockEntityPos : chunk.getTileEntitiesPos()) {
            NBTTagCompound tag = blockEntityNbtForSaving(chunk, blockEntityPos);
            if (tag != null) {
                blockEntities.add(tag.copy());
            }
        }

        int[] biomes = columnBiomes(chunk);

        return new CapturedChunkSnapshot(pos, minSectionY, level.getGameTime(),
                chunk.getInhabitedTime(), chunk.getStatus(), true,
                heightmaps, sectionData, blockEntities, biomes);
    }

    @Override
    public NBTTagCompound encode(ChunkSnapshotSource snapshot, boolean synthesizeBlending) {
        ChunkPos pos = snapshot.chunkPos();
        NBTTagCompound tag = new NBTTagCompound();
        tag.putInt("DataVersion", CHUNK_DATA_VERSION);
        NBTTagCompound levelTag = new NBTTagCompound();
        tag.put("Level", levelTag);
        levelTag.putInt("xPos", pos.x);
        levelTag.putInt("zPos", pos.z);
        levelTag.putLong("LastUpdate", snapshot.gameTime());
        levelTag.putLong("InhabitedTime", snapshot.inhabitedTime());
        levelTag.putString("Status", snapshot.status().getName());

        NBTTagList sectionsTag = new NBTTagList();
        for (ChunkSnapshotSource.SectionData section : snapshot.sections()) {
            ChunkSection chunkSection = section.chunkSection();
            if (chunkSection == null || section.y() < MIN_BLOCK_SECTION || section.y() > MAX_BLOCK_SECTION) {
                continue;
            }
            NBTTagCompound sectionTag = new NBTTagCompound();
            sectionTag.putByte("Y", (byte) section.y());
            chunkSection.getData().writeChunkPalette(sectionTag, "Palette", "BlockStates");
            // Every non-empty section at this band carries both light arrays: the loader reads the block layer, and the
            // sky layer in a dimension with sky light, straight into a NibbleArray, which throws unless the byte array
            // is exactly 2048 long, so an omitted or empty layer would crash the chunk on load.
            sectionTag.putByteArray("BlockLight", layerBytes(section.blockLight()));
            sectionTag.putByteArray("SkyLight", layerBytes(section.skyLight()));
            sectionsTag.add(sectionTag);
        }
        levelTag.put("Sections", sectionsTag);
        levelTag.putIntArray("Biomes", snapshot.biomes());

        NBTTagList blockEntitiesTag = new NBTTagList();
        blockEntitiesTag.addAll(snapshot.blockEntities());
        levelTag.put("TileEntities", blockEntitiesTag);

        levelTag.put("TileTicks", new NBTTagList());
        levelTag.put("LiquidTicks", new NBTTagList());
        levelTag.put("PostProcessing", AnvilChunkLoader.listArrayToTag(NO_POST_PROCESSING));

        NBTTagCompound heightmapsTag = new NBTTagCompound();
        snapshot.heightmaps().forEach((type, data) -> {
            if (type.getUsage() == Heightmap.Usage.LIVE_WORLD) {
                heightmapsTag.put(type.getId(), new NBTTagLongArray(data));
            }
        });
        levelTag.put("Heightmaps", heightmapsTag);

        levelTag.put("Structures", emptyStructureData());
        return tag;
    }

    private static ChunkSection copySection(int sectionY, boolean hasSkyLight, ChunkSection section) {
        ChunkSection copy = new ChunkSection(sectionY << 4, hasSkyLight);
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    copy.set(x, y, z, section.get(x, y, z));
                }
            }
        }
        return copy;
    }

    private static int[] columnBiomes(Chunk chunk) {
        Biome[] biomes = chunk.getBiomes();
        int[] ids = new int[biomes.length];
        for (int i = 0; i < biomes.length; i++) {
            ids[i] = IRegistry.BIOME.getId(biomes[i]);
        }
        return ids;
    }

    private static @Nullable NBTTagCompound blockEntityNbtForSaving(Chunk chunk, BlockPos pos) {
        TileEntity blockEntity = chunk.getTileEntity(pos);
        if (blockEntity != null) {
            NBTTagCompound tag = new NBTTagCompound();
            blockEntity.write(tag);
            tag.putBoolean("keepPacked", false);
            return tag;
        }
        NBTTagCompound pending = chunk.getDeferredTileEntity(pos);
        if (pending == null) {
            return null;
        }
        NBTTagCompound tag = pending.copy();
        tag.putBoolean("keepPacked", true);
        return tag;
    }

    private static NibbleArray copyLayer(NibbleArray layer) {
        return new NibbleArray(layer.getData().clone());
    }

    private static byte[] layerBytes(@Nullable NibbleArray layer) {
        return layer != null ? layer.getData() : new byte[SECTION_LAYER_BYTES];
    }

    private static NBTTagCompound emptyStructureData() {
        NBTTagCompound structures = new NBTTagCompound();
        structures.put("Starts", new NBTTagCompound());
        structures.put("References", new NBTTagCompound());
        return structures;
    }

    private static final class CapturedChunkSnapshot implements ChunkSnapshotSource {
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

        CapturedChunkSnapshot(ChunkPos chunkPos, int minSectionY, long gameTime, long inhabitedTime,
                ChunkStatus status, boolean lightCorrect, Map<Heightmap.Type, long[]> heightmaps,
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
