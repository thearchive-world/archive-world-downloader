// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import it.unimi.dsi.fastutil.shorts.ShortList;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import net.minecraft.world.level.dimension.DimensionDefaults;
import net.minecraft.world.level.levelgen.blending.BlendingData;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.adapter.ChunkCodec;
import world.thearchive.wdl.adapter.ChunkSnapshotSource;

public final class ChunkCodecImpl implements ChunkCodec {
    private static final ChunkAccess.PackedTicks NO_TICKS = new ChunkAccess.PackedTicks(List.of(), List.of());

    private static final ShortList[] NO_POST_PROCESSING = new ShortList[0];

    private record Frame(int minY, int height) {}

    private static Frame frame(ResourceKey<Level> targetDimension) {
        if (Level.OVERWORLD.equals(targetDimension)) {
            return new Frame(DimensionDefaults.OVERWORLD_MIN_Y, DimensionDefaults.OVERWORLD_LEVEL_HEIGHT);
        }
        if (Level.NETHER.equals(targetDimension)) {
            return new Frame(DimensionDefaults.NETHER_MIN_Y, DimensionDefaults.NETHER_LEVEL_HEIGHT);
        }
        if (Level.END.equals(targetDimension)) {
            return new Frame(DimensionDefaults.END_MIN_Y, DimensionDefaults.END_LEVEL_HEIGHT);
        }
        throw new IllegalArgumentException("not a vanilla dimension: " + targetDimension);
    }

    // The blending_data MC's BlendingDataFix would inject for the overworld: the section bounds marking this chunk as
    // old generation so a freshly generated neighbor blends against it instead of forming a boundary wall.
    private static BlendingData.Packed blendingMarker(Frame frame) {
        return new BlendingData.Packed(SectionPos.blockToSectionCoord(frame.minY()),
                SectionPos.blockToSectionCoord(frame.minY() + frame.height()), Optional.empty());
    }

    /**
     * Snapshot a live client chunk on the main thread (block-state/biome section copies), detached so none of them
     * crosses live to the async IO worker.
     *
     * <p>A chunk qualifies only when the engine reports its initial server light applied ({@code lightOnInColumn});
     * otherwise the snapshot carries no light and reports {@code lightCorrect=false}, and vanilla relights that chunk
     * on load. Pending light work is drained first: a block edit updates the section palette immediately while its
     * relight waits, so an undrained read could freeze pre-edit light under {@code isLightOn=true}.
     */
    @Override
    public ChunkSnapshotSource capture(LevelChunk chunk, RegistryAccess registries) {
        Level level = chunk.getLevel();
        ChunkPos pos = chunk.getPos();

        LevelLightEngine lightEngine = level.getChunkSource().getLightEngine();
        if (lightEngine.hasLightWork()) {
            lightEngine.runLightUpdates();
        }
        boolean lightCorrect = lightEngine.lightOnInColumn(SectionPos.getZeroNode(pos.x, pos.z));

        LevelChunkSection[] sections = chunk.getSections();
        List<SerializableChunkData.SectionData> sectionData = new ArrayList<>(sections.length + 2);
        for (int sectionY = lightEngine.getMinLightSection(); sectionY < lightEngine.getMaxLightSection(); sectionY++) {
            int index = chunk.getSectionIndexFromSectionY(sectionY);
            boolean inChunk = index >= 0 && index < sections.length;
            DataLayer blockLight = null;
            DataLayer skyLight = null;
            if (lightCorrect) {
                blockLight = copyNonEmpty(lightEngine.getLayerListener(LightLayer.BLOCK)
                        .getDataLayerData(SectionPos.of(pos, sectionY)));
                skyLight = copyNonEmpty(lightEngine.getLayerListener(LightLayer.SKY)
                        .getDataLayerData(SectionPos.of(pos, sectionY)));
            }
            if (inChunk || blockLight != null || skyLight != null) {
                sectionData.add(new SerializableChunkData.SectionData(sectionY,
                        inChunk ? sections[index].copy() : null, blockLight, skyLight));
            }
        }

        List<CompoundTag> blockEntities = new ArrayList<>();
        for (BlockPos blockEntityPos : chunk.getBlockEntitiesPos()) {
            CompoundTag tag = chunk.getBlockEntityNbtForSaving(blockEntityPos, registries);
            if (tag != null) {
                blockEntities.add(tag);
            }
        }

        return new CapturedChunkSnapshot(pos, level.getGameTime(),
                chunk.getInhabitedTime(), chunk.getPersistedStatus(), lightCorrect,
                sectionData, blockEntities);
    }

    @Override
    public CompoundTag encode(ChunkSnapshotSource snapshot, RegistryAccess registries, boolean synthesizeBlending,
            ResourceKey<Level> targetDimension) {
        Registry<Biome> biomeRegistry = registries.lookupOrThrow(Registries.BIOME);
        Frame frame = frame(targetDimension);

        @SuppressWarnings("deprecation")
        SerializableChunkData data = new SerializableChunkData(
                biomeRegistry,
                snapshot.chunkPos(),
                SectionPos.blockToSectionCoord(frame.minY()),
                snapshot.gameTime(),
                snapshot.inhabitedTime(),
                snapshot.status(),
                synthesizeBlending ? blendingMarker(frame) : null,
                null,
                UpgradeData.EMPTY,
                null,
                ChunkHeightmaps.compute(snapshot.sections(), frame.minY(), frame.height(),
                        snapshot.status().heightmapsAfter()),
                NO_TICKS,
                NO_POST_PROCESSING,
                snapshot.lightCorrect(),
                snapshot.sections(),
                List.of(),
                snapshot.blockEntities(),
                emptyStructureData());
        return data.write();
    }

    private static @Nullable DataLayer copyNonEmpty(@Nullable DataLayer layer) {
        return layer != null && !layer.isEmpty() ? layer.copy() : null;
    }

    private static CompoundTag emptyStructureData() {
        CompoundTag structures = new CompoundTag();
        structures.put("starts", new CompoundTag());
        structures.put("References", new CompoundTag());
        return structures;
    }

    private record CapturedChunkSnapshot(
            ChunkPos chunkPos,
            long gameTime,
            long inhabitedTime,
            ChunkStatus status,
            boolean lightCorrect,
            List<SerializableChunkData.SectionData> sections,
            List<CompoundTag> blockEntities) implements ChunkSnapshotSource {}
}
