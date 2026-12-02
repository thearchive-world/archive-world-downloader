// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.DynamicOps;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.clock.ClockState;
import net.minecraft.world.clock.PackedClockStates;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.StateHolder;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import net.minecraft.world.level.chunk.storage.SimpleRegionStorage;
import net.minecraft.world.level.gamerules.GameRules;

import world.thearchive.wdl.core.report.DownloadReportLog;
import world.thearchive.wdl.core.report.DownloadSession;

final class CaptureReadback {
    private static final Pattern REGION_FILE = Pattern.compile("r\\.(-?\\d+)\\.(-?\\d+)\\.mca");

    private CaptureReadback() {}

    static SimpleRegionStorage regionStorage(Path regionDirectory, DataFixTypes type) {
        return new SimpleRegionStorage(new RegionStorageInfo("wdl", Level.OVERWORLD, "chunk"), regionDirectory,
                DataFixers.getDataFixer(), false, type);
    }

    static Path dimensionDir(Path saveRoot, String namespace, String path) {
        return saveRoot.resolve("dimensions").resolve(namespace).resolve(path);
    }

    static Path overworldRegionDir(Path saveRoot) {
        return dimensionDir(saveRoot, "minecraft", "overworld").resolve("region");
    }

    static Optional<CompoundTag> readChunk(Path saveRoot, ChunkPos pos) {
        return readTag(overworldRegionDir(saveRoot), pos, DataFixTypes.CHUNK);
    }

    static Path overworldEntitiesDirectory(Path saveRoot) {
        return dimensionDir(saveRoot, "minecraft", "overworld").resolve("entities");
    }

    static Optional<CompoundTag> readEntityChunk(Path saveRoot, ChunkPos pos) {
        return readTag(overworldEntitiesDirectory(saveRoot), pos, DataFixTypes.ENTITY_CHUNK);
    }

    /**
     * Reads a copy of the region file, never the file itself: the download's writer holds that file open, and a region
     * file writes a padding byte into itself when it closes. A copy taken while the writer writes can be torn, so a
     * caller that polls this has a read failure to retry as well as an empty result.
     */
    static Optional<CompoundTag> readEntityChunkWhileRecording(Path saveRoot, ChunkPos pos) {
        return readCopy(overworldEntitiesDirectory(saveRoot), pos, DataFixTypes.ENTITY_CHUNK);
    }

    /** The region-chunk counterpart of {@link #readEntityChunkWhileRecording}. */
    static Optional<CompoundTag> readChunkWhileRecording(Path saveRoot, ChunkPos pos) {
        return readCopy(overworldRegionDir(saveRoot), pos, DataFixTypes.CHUNK);
    }

    private static Optional<CompoundTag> readCopy(Path regionDirectory, ChunkPos pos, DataFixTypes type) {
        Path regionFile = regionDirectory.resolve("r." + pos.getRegionX() + "." + pos.getRegionZ() + ".mca");
        if (!Files.isRegularFile(regionFile)) {
            return Optional.empty();
        }
        try {
            Path copyDirectory = Files.createTempDirectory("wdl-region");
            Path copy = copyDirectory.resolve(regionFile.getFileName());
            try {
                Files.copy(regionFile, copy);
                return readTag(copyDirectory, pos, type);
            } finally {
                Files.deleteIfExists(copy);
                Files.delete(copyDirectory);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("failed copying " + regionFile, e);
        }
    }

    static List<CompoundTag> overworldEntityChunks(Path saveRoot) {
        Path directory = overworldEntitiesDirectory(saveRoot);
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        List<Path> regionFiles;
        try (Stream<Path> files = Files.list(directory)) {
            regionFiles = files.filter(file -> REGION_FILE.matcher(file.getFileName().toString()).matches())
                    .sorted()
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException("failed listing " + directory, e);
        }
        List<CompoundTag> chunks = new ArrayList<>();
        try (SimpleRegionStorage storage = regionStorage(directory, DataFixTypes.ENTITY_CHUNK)) {
            for (Path regionFile : regionFiles) {
                Matcher name = REGION_FILE.matcher(regionFile.getFileName().toString());
                Check.that(name.matches(), "not a region file name: " + regionFile);
                ChunkPos first = ChunkPos.minFromRegion(Integer.parseInt(name.group(1)),
                        Integer.parseInt(name.group(2)));
                for (int x = 0; x < ChunkPos.REGION_SIZE; x++) {
                    for (int z = 0; z < ChunkPos.REGION_SIZE; z++) {
                        storage.read(new ChunkPos(first.x() + x, first.z() + z)).join().ifPresent(chunks::add);
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("failed reading " + directory, e);
        }
        return chunks;
    }

    static Optional<CompoundTag> readEntityChunkIn(Path saveRoot, String namespace, String path, ChunkPos pos) {
        return readTag(dimensionDir(saveRoot, namespace, path).resolve("entities"), pos, DataFixTypes.ENTITY_CHUNK);
    }

    private static Optional<CompoundTag> readTag(Path regionDirectory, ChunkPos pos, DataFixTypes type) {
        try (SimpleRegionStorage storage = regionStorage(regionDirectory, type)) {
            return storage.read(pos).join();
        } catch (IOException e) {
            throw new RuntimeException("failed reading " + regionDirectory + " at " + pos, e);
        }
    }

    /**
     * A palette entry is the bare block id for a default state and a compound carrying the id for any other state.
     */
    static List<String> paletteBlockNames(CompoundTag chunkTag) {
        List<String> names = new ArrayList<>();
        chunkTag.getListOrEmpty("sections").compoundStream()
                .forEach(section -> section.getCompound("block_states")
                        .ifPresent(blockStates -> blockStates.getList("palette").ifPresent(palette -> palette.stream()
                                .forEach(entry -> entry.asString()
                                        .or(() -> entry.asCompound()
                                                .flatMap(compound -> compound.getString(StateHolder.ID_TAG)))
                                        .ifPresent(names::add)))));
        return names;
    }

    static Optional<byte[]> sectionLightLayer(CompoundTag chunkTag, int sectionY, String layerKey) {
        return chunkTag.getListOrEmpty("sections").compoundStream()
                .filter(section -> section.getByteOr("Y", Byte.MIN_VALUE) == sectionY)
                .findFirst()
                .flatMap(section -> section.getByteArray(layerKey));
    }

    static List<CompoundTag> entities(CompoundTag entityChunkTag) {
        return entityChunkTag.getListOrEmpty("Entities").compoundStream().toList();
    }

    static Optional<CompoundTag> blockEntityAt(CompoundTag chunkTag, BlockPos pos) {
        return chunkTag.getListOrEmpty("block_entities").compoundStream()
                .filter(blockEntity -> blockEntity.getIntOr("x", Integer.MIN_VALUE) == pos.getX()
                        && blockEntity.getIntOr("y", Integer.MIN_VALUE) == pos.getY()
                        && blockEntity.getIntOr("z", Integer.MIN_VALUE) == pos.getZ())
                .findFirst();
    }

    static Optional<UUID> entityUuid(CompoundTag entityTag) {
        return UUIDUtil.CODEC.parse(NbtOps.INSTANCE, entityTag.get("UUID")).result();
    }

    static List<String> itemIds(CompoundTag containerTag) {
        return containerTag.getListOrEmpty("Items").compoundStream()
                .map(item -> item.getString("id").orElse("?"))
                .toList();
    }

    static CompoundTag levelData(Path saveRoot) {
        try {
            CompoundTag root = NbtIo.readCompressed(saveRoot.resolve("level.dat"), NbtAccounter.unlimitedHeap());
            return root.getCompoundOrEmpty("Data");
        } catch (IOException e) {
            throw new RuntimeException("failed reading level.dat under " + saveRoot, e);
        }
    }

    static boolean hasPlayerRecord(Path saveRoot) {
        Path dataDirectory = saveRoot.resolve("players").resolve("data");
        if (!Files.isDirectory(dataDirectory)) {
            return false;
        }
        try (Stream<Path> files = Files.list(dataDirectory)) {
            return files.anyMatch(file -> file.getFileName().toString().endsWith(".dat"));
        } catch (IOException e) {
            throw new RuntimeException("failed reading players/data under " + saveRoot, e);
        }
    }

    static DownloadSession completionRecord(Path saveRoot) {
        List<DownloadSession> downloads;
        try {
            downloads = DownloadReportLog.readDownloads(saveRoot);
        } catch (IOException e) {
            throw new RuntimeException("failed reading the download record under " + saveRoot, e);
        }
        Check.that(!downloads.isEmpty(), "the disconnect flush wrote no download record at all under " + saveRoot);
        DownloadSession recorded = downloads.get(downloads.size() - 1);
        Check.that(recorded.isComplete(),
                "the disconnect flush left its record interrupted rather than completed, so the save reached no "
                        + "terminal state");
        return recorded;
    }

    /**
     * The captured local player's tag at {@code <save>/players/data/<uuid>.dat} (the raw tag, no {@code Data} wrap).
     */
    static CompoundTag capturedPlayer(Path saveRoot) {
        Path dataDirectory = saveRoot.resolve("players").resolve("data");
        try (Stream<Path> files = Files.list(dataDirectory)) {
            Path player = files.filter(file -> file.getFileName().toString().endsWith(".dat")).findFirst()
                    .orElseThrow(() -> new AssertionError("no players/data/<uuid>.dat was written under " + saveRoot));
            return NbtIo.readCompressed(player, NbtAccounter.unlimitedHeap());
        } catch (IOException e) {
            throw new RuntimeException("failed reading players/data under " + saveRoot, e);
        }
    }

    static long overworldDayTime(Path saveRoot, RegistryAccess registries) {
        DynamicOps<Tag> ops = registries.createSerializationContext(NbtOps.INSTANCE);
        PackedClockStates clocks = PackedClockStates.CODEC.parse(ops, savedDataInner(saveRoot, "world_clocks"))
                .getOrThrow();
        Holder<WorldClock> overworld = registries.lookupOrThrow(Registries.WORLD_CLOCK)
                .getOrThrow(WorldClocks.OVERWORLD);
        ClockState state = clocks.clocks().get(overworld);
        if (state == null) {
            throw new AssertionError("the overworld clock is absent from world_clocks.dat under " + saveRoot);
        }
        return state.totalTicks();
    }

    static GameRules gameRules(Path saveRoot) {
        return GameRules.codec(FeatureFlags.DEFAULT_FLAGS)
                .parse(NbtOps.INSTANCE, savedDataInner(saveRoot, "game_rules")).getOrThrow();
    }

    static CompoundTag savedDataInner(Path saveRoot, String name) {
        return readDataInner(saveRoot.resolve("data").resolve("minecraft").resolve(name + ".dat"));
    }

    static List<Path> mapDataFiles(Path saveRoot) {
        Path mapsDirectory = saveRoot.resolve("data").resolve("minecraft").resolve("maps");
        if (!Files.isDirectory(mapsDirectory)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(mapsDirectory)) {
            return files.filter(file -> {
                String name = file.getFileName().toString();
                return name.endsWith(".dat") && !name.equals("last_id.dat");
            }).sorted().toList();
        } catch (IOException e) {
            throw new RuntimeException("failed listing data/minecraft/maps/ under " + saveRoot, e);
        }
    }

    static List<Integer> mapDataIds(Path saveRoot) {
        List<Integer> ids = new ArrayList<>();
        for (Path file : mapDataFiles(saveRoot)) {
            String name = file.getFileName().toString();
            ids.add(Integer.parseInt(name.substring(0, name.length() - ".dat".length())));
        }
        return ids;
    }

    static CompoundTag readDataInner(Path dataFile) {
        try {
            return NbtIo.readCompressed(dataFile, NbtAccounter.unlimitedHeap()).getCompoundOrEmpty("data");
        } catch (IOException e) {
            throw new RuntimeException("failed reading data file " + dataFile, e);
        }
    }

    static boolean isWellFormedMapImage(CompoundTag mapDataInner) {
        return mapDataInner.getByteArray("colors").map(colors -> colors.length == 16384).orElse(false);
    }

    static long distinctNonZeroColors(CompoundTag mapDataInner) {
        return mapDataInner.getByteArray("colors").map(colors -> {
            Set<Byte> distinct = new HashSet<>();
            for (byte color : colors) {
                if (color != 0) {
                    distinct.add(color);
                }
            }
            return (long) distinct.size();
        }).orElse(0L);
    }

    static OptionalInt idCountsMax(Path saveRoot) {
        Path file = saveRoot.resolve("data").resolve("minecraft").resolve("maps").resolve("last_id.dat");
        if (!Files.isRegularFile(file)) {
            return OptionalInt.empty();
        }
        int map = readDataInner(file).getIntOr("map", Integer.MIN_VALUE);
        return map == Integer.MIN_VALUE ? OptionalInt.empty() : OptionalInt.of(map);
    }

    static JsonObject advancementsJson(Path saveRoot, UUID uuid) {
        return readJson(saveRoot.resolve("players").resolve("advancements").resolve(uuid + ".json"));
    }

    static JsonObject statsJson(Path saveRoot, UUID uuid) {
        return readJson(saveRoot.resolve("players").resolve("stats").resolve(uuid + ".json"));
    }

    static List<String> progressFileNames(Path saveRoot, String directory) {
        Path folder = saveRoot.resolve("players").resolve(directory);
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(folder)) {
            return files.map(file -> file.getFileName().toString()).sorted().toList();
        } catch (IOException e) {
            throw new RuntimeException("failed listing players/" + directory + "/ under " + saveRoot, e);
        }
    }

    static byte[] progressFileBytes(Path saveRoot, String directory, UUID uuid) {
        Path file = saveRoot.resolve("players").resolve(directory).resolve(uuid + ".json");
        try {
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new RuntimeException("failed reading " + file, e);
        }
    }

    private static JsonObject readJson(Path file) {
        try {
            return JsonParser.parseString(new String(Files.readAllBytes(file), StandardCharsets.UTF_8))
                    .getAsJsonObject();
        } catch (IOException e) {
            throw new RuntimeException("failed reading JSON " + file, e);
        }
    }
}
