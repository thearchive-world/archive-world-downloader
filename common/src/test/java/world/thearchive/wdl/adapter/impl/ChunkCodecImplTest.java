// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.ChunkCodec;
import world.thearchive.wdl.adapter.ChunkSnapshotSource;
import world.thearchive.wdl.testsupport.TestRegistries;

class ChunkCodecImplTest {
    private final ChunkCodec codec = new ChunkCodecImpl();

    private static ChunkSnapshotSource emptyOverworldChunk() {
        return new TestSnapshot(new ChunkPos(0, 0), 0L, 0L, ChunkStatus.FULL, false, List.of(), List.of());
    }

    @Test
    void overworldChunkCarriesSynthesizedBlendingData() {
        RegistryAccess registries = TestRegistries.frozen();

        CompoundTag tag = codec.encode(emptyOverworldChunk(), registries, true, Level.OVERWORLD);

        CompoundTag blending = tag.getCompoundOrEmpty("blending_data");
        assertEquals(-4, blending.getIntOr("min_section", Integer.MIN_VALUE), "the fix's -64 block floor as a section");
        assertEquals(20, blending.getIntOr("max_section", Integer.MIN_VALUE),
                "the fix's 320 block ceiling as a section");
        assertFalse(blending.keySet().contains("heights"), "heights are left empty for MC to fill lazily");
        assertEquals(Set.of("WORLD_SURFACE", "OCEAN_FLOOR", "MOTION_BLOCKING", "MOTION_BLOCKING_NO_LEAVES"),
                tag.getCompoundOrEmpty("Heightmaps").keySet(),
                "a chunk with no block section still carries all four maps");
    }

    @Test
    void aChunkWithoutBlendingStaysBlendingFree() {
        RegistryAccess registries = TestRegistries.frozen();

        CompoundTag tag = codec.encode(emptyOverworldChunk(), registries, false, Level.OVERWORLD);

        assertTrue(tag.getCompound("blending_data").isEmpty(), "no blending marker, so the output is byte-unchanged");
    }

    private record TestSnapshot(ChunkPos chunkPos, long gameTime, long inhabitedTime, ChunkStatus status,
            boolean lightCorrect, List<SerializableChunkData.SectionData> sections, List<CompoundTag> blockEntities)
            implements ChunkSnapshotSource {}
}
