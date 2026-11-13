// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import world.thearchive.wdl.core.RecoveredCoverage;

/**
 * {@link #record} and {@link #recordEntities} take tags the writer read through its own storage, so no second storage
 * opens (the single-owner hazard).
 *
 * <p>The shared ender inventory is a single global fact set once at resume init by {@link #markEnderRecovered} when a
 * prior download already saved it, and folded into every published snapshot and the empty default so an ender chest
 * reads no-rim on a resume that carries the inventory forward, without the player reopening one.
 *
 * <p>Block coverage is per dimension, keyed by the dimension the writer is carrying forward: two containers at the same
 * coordinate in different dimensions must not cross-mark (the cross-dimension collision). Threading: both
 * {@link #record} and {@link #recordEntities} run only on the writer thread and own the accumulators (the per-dimension
 * block maps and the flat entity set); each publishes a fresh immutable {@link RecoveredCoverage} snapshot into the
 * concurrent {@code coverage} map as one reference put, which the main thread reads through
 * {@link #coverage(ResourceKey)}.
 */
final class RecoveredScan {
    private static final String CHISELED_BOOKSHELF_ID = "minecraft:chiseled_bookshelf";
    private static final int BOOKSHELF_SLOTS = 6;

    private final Map<ResourceKey<Level>, Long2ObjectOpenHashMap<String>> recoveredByDimension = new HashMap<>();
    private final Map<ResourceKey<Level>, Long2IntOpenHashMap> bookshelfSlotsByDimension = new HashMap<>();
    private final Set<UUID> recoveredEntities = new HashSet<>();
    private final Map<ResourceKey<Level>, RecoveredCoverage> coverage = new ConcurrentHashMap<>();

    private volatile boolean enderRecovered;

    void record(ResourceKey<Level> dimension, CompoundTag onDiskChunkTag) {
        if (!(onDiskChunkTag.getCompound("Level").get("TileEntities") instanceof ListTag)) {
            return;
        }
        ListTag blockEntities = (ListTag) onDiskChunkTag.getCompound("Level").get("TileEntities");
        Long2ObjectOpenHashMap<String> recovered = recoveredByDimension.computeIfAbsent(dimension,
                key -> new Long2ObjectOpenHashMap<>());
        Long2IntOpenHashMap bookshelves = bookshelfSlotsByDimension.computeIfAbsent(dimension,
                key -> new Long2IntOpenHashMap());
        boolean grew = false;
        for (int i = 0; i < blockEntities.size(); i++) {
            CompoundTag blockEntity = blockEntities.get(i) instanceof CompoundTag
                    ? (CompoundTag) blockEntities.get(i)
                    : null;
            if (blockEntity == null || !hasCoordinates(blockEntity)) {
                continue;
            }
            long pos = BlockPos.asLong(blockEntity.getInt("x"), blockEntity.getInt("y"),
                    blockEntity.getInt("z"));
            String id = blockEntity.getString("id");
            if (CHISELED_BOOKSHELF_ID.equals(id)) {
                int mask = bookshelfSavedSlotMask(blockEntity);
                if (mask != 0 && bookshelves.put(pos, mask) != mask) {
                    grew = true;
                }
            } else if (ChunkMerge.hasCapturedContent(blockEntity) || ChunkMerge.isSeenEmptyChest(blockEntity)) {
                grew |= !id.equals(recovered.put(pos, id));
            }
        }
        if (grew) {
            publish(dimension);
        }
    }

    void recordEntities(ResourceKey<Level> dimension, CompoundTag onDiskChunkTag) {
        if (!(onDiskChunkTag.getCompound("Level").get("Entities") instanceof ListTag)) {
            return;
        }
        ListTag entities = (ListTag) onDiskChunkTag.getCompound("Level").get("Entities");
        boolean grew = false;
        for (int i = 0; i < entities.size(); i++) {
            if (!(entities.get(i) instanceof CompoundTag)) {
                continue;
            }
            CompoundTag entity = (CompoundTag) entities.get(i);
            for (Map.Entry<UUID, CompoundTag> node : EntityTreeWalk.byUuid(entity).entrySet()) {
                if (EntityMerge.hasCapturedContent(node.getValue())) {
                    grew |= recoveredEntities.add(node.getKey());
                }
            }
        }
        if (grew) {
            publish(dimension);
        }
    }

    private void publish(ResourceKey<Level> dimension) {
        Long2ObjectOpenHashMap<String> recovered = recoveredByDimension.get(dimension);
        Long2IntOpenHashMap bookshelves = bookshelfSlotsByDimension.get(dimension);
        coverage.put(dimension, new RecoveredCoverage(
                recovered == null ? new LongOpenHashSet() : new LongOpenHashSet(recovered.keySet()),
                bookshelves == null ? new Long2IntOpenHashMap() : new Long2IntOpenHashMap(bookshelves),
                new HashSet<>(recoveredEntities),
                enderRecovered,
                recovered == null ? new Long2ObjectOpenHashMap<>() : new Long2ObjectOpenHashMap<>(recovered)));
    }

    private static int bookshelfSavedSlotMask(CompoundTag blockEntity) {
        if (!(blockEntity.get("Items") instanceof ListTag)) {
            return 0;
        }
        ListTag items = (ListTag) blockEntity.get("Items");
        int mask = 0;
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i) instanceof CompoundTag) {
                CompoundTag entry = (CompoundTag) items.get(i);
                int slot = (entry.contains("Slot") ? entry.getByte("Slot") : (byte) 0xFF) & 0xFF;
                if (slot < BOOKSHELF_SLOTS) {
                    mask |= 1 << slot;
                }
            }
        }
        return mask;
    }

    void markEnderRecovered() {
        enderRecovered = true;
    }

    RecoveredCoverage coverage(ResourceKey<Level> dimension) {
        return coverage.getOrDefault(dimension,
                enderRecovered ? RecoveredCoverage.ENDER_ONLY : RecoveredCoverage.EMPTY);
    }

    private static boolean hasCoordinates(CompoundTag blockEntity) {
        return blockEntity.get("x") instanceof IntTag && blockEntity.get("y") instanceof IntTag
                && blockEntity.get("z") instanceof IntTag;
    }
}
