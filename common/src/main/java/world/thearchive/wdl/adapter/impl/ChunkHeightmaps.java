// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Computes a chunk's heightmaps from its saved sections in the save's frame, the way vanilla primes them on load, so
 * they never depend on the client's own heightmaps or height range. Vanilla's own predicates on the bands where they
 * are code; on 26.4 the block sets of {@link VanillaBlockTags}.
 */
final class ChunkHeightmaps {
    private static final int COLUMNS = 16 * 16;

    private ChunkHeightmaps() {}

    private record Tracker(Heightmap.Types type, Predicate<BlockState> predicate, SimpleBitStorage storage) {}

    static Map<Heightmap.Types, long[]> compute(List<SerializableChunkData.SectionData> sections, int minY,
            int height, Set<Heightmap.Types> types) {
        int minSectionY = SectionPos.blockToSectionCoord(minY);
        LevelChunkSection[] indexed = new LevelChunkSection[height >> 4];
        int top = Integer.MIN_VALUE;
        for (SerializableChunkData.SectionData section : sections) {
            LevelChunkSection copy = section.chunkSection();
            int index = section.y() - minSectionY;
            if (copy == null || index < 0 || index >= indexed.length || copy.hasOnlyAir()) {
                continue;
            }
            indexed[index] = copy;
            top = Math.max(top, SectionPos.sectionToBlockCoord(section.y()) + 15);
        }

        int bits = Mth.ceillog2(height + 1);
        List<Tracker> trackers = new ArrayList<>(types.size());
        for (Heightmap.Types type : types) {
            trackers.add(new Tracker(type, predicate(type), new SimpleBitStorage(bits, COLUMNS)));
        }

        if (top != Integer.MIN_VALUE) {
            List<Tracker> pending = new ArrayList<>(trackers.size());
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    pending.clear();
                    pending.addAll(trackers);
                    for (int y = top; y >= minY && !pending.isEmpty(); y--) {
                        LevelChunkSection section = indexed[(y - minY) >> 4];
                        if (section == null) {
                            continue;
                        }
                        BlockState state = section.getBlockState(x, y & 15, z);
                        if (state.isAir()) {
                            continue;
                        }
                        Iterator<Tracker> remaining = pending.iterator();
                        while (remaining.hasNext()) {
                            Tracker tracker = remaining.next();
                            if (tracker.predicate().test(state)) {
                                tracker.storage().set(x + z * 16, y + 1 - minY);
                                remaining.remove();
                            }
                        }
                    }
                }
            }
        }

        Map<Heightmap.Types, long[]> result = new EnumMap<>(Heightmap.Types.class);
        for (Tracker tracker : trackers) {
            result.put(tracker.type(), tracker.storage().getRaw());
        }
        return result;
    }

    private static Predicate<BlockState> predicate(Heightmap.Types type) {
        // A translating connection can leave the client's heightmap tags empty; these sets are the jar's own data.
        VanillaBlockTags tags = VanillaBlockTags.get();
        return switch (type) {
            case WORLD_SURFACE_WG, WORLD_SURFACE -> state -> !state.isAir();
            case OCEAN_FLOOR_WG, OCEAN_FLOOR -> state -> tags.motionBlocking().contains(state.getBlock());
            case MOTION_BLOCKING -> state -> tags.motionBlocking().contains(state.getBlock())
                    || !state.getFluidState().isEmpty();
            case MOTION_BLOCKING_NO_LEAVES -> state -> tags.motionBlockingNoLeaves().contains(state.getBlock())
                    || !state.getFluidState().isEmpty();
        };
    }
}
