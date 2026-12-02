// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import net.minecraft.world.level.chunk.storage.SimpleRegionStorage;

import world.thearchive.wdl.core.report.DownloadReportLog;
import world.thearchive.wdl.core.report.DownloadSession;

final class CaptureReadback {
    private static final Pattern REGION_FILE = Pattern.compile("r\\.(-?\\d+)\\.(-?\\d+)\\.mca");

    private CaptureReadback() {}

    static SimpleRegionStorage regionStorage(Path regionDirectory, DataFixTypes type) {
        return new SimpleRegionStorage(new RegionStorageInfo("wdl", Level.OVERWORLD, "chunk"), regionDirectory,
                DataFixers.getDataFixer(), false, type);
    }

    static Optional<CompoundTag> readChunk(Path saveRoot, ChunkPos pos) {
        return readTag(saveRoot.resolve("region"), pos, DataFixTypes.CHUNK);
    }

    static Path overworldEntitiesDirectory(Path saveRoot) {
        return saveRoot.resolve("entities");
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
        return readCopy(saveRoot.resolve("region"), pos, DataFixTypes.CHUNK);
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
                        storage.read(new ChunkPos(first.x + x, first.z + z)).join().ifPresent(chunks::add);
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("failed reading " + directory, e);
        }
        return chunks;
    }

    static Optional<CompoundTag> readEntityChunkIn(Path saveRoot, String dimensionDirectory, ChunkPos pos) {
        return readTag(saveRoot.resolve(dimensionDirectory).resolve("entities"), pos, DataFixTypes.ENTITY_CHUNK);
    }

    private static Optional<CompoundTag> readTag(Path regionDirectory, ChunkPos pos, DataFixTypes type) {
        try (SimpleRegionStorage storage = regionStorage(regionDirectory, type)) {
            return storage.read(pos).join();
        } catch (IOException e) {
            throw new RuntimeException("failed reading " + regionDirectory + " at " + pos, e);
        }
    }

    static List<String> paletteBlockNames(CompoundTag chunkTag) {
        List<String> names = new ArrayList<>();
        chunkTag.getList("sections", Tag.TAG_COMPOUND).stream().map(t -> (CompoundTag) t)
                .forEach(section -> section.getCompound("block_states").getList("palette", Tag.TAG_COMPOUND)
                        .stream().map(t -> (CompoundTag) t).forEach(entry -> {
                            if (entry.contains("Name", Tag.TAG_STRING)) {
                                names.add(entry.getString("Name"));
                            }
                        }));
        return names;
    }

    static Optional<byte[]> sectionLightLayer(CompoundTag chunkTag, int sectionY, String layerKey) {
        return chunkTag.getList("sections", Tag.TAG_COMPOUND).stream().map(t -> (CompoundTag) t)
                .filter(section -> (section.contains("Y") ? section.getByte("Y") : Byte.MIN_VALUE) == sectionY)
                .findFirst()
                .map(section -> section.getByteArray(layerKey))
                .filter(layer -> layer.length > 0);
    }

    static List<CompoundTag> entities(CompoundTag entityChunkTag) {
        return entityChunkTag.getList("Entities", Tag.TAG_COMPOUND).stream().map(t -> (CompoundTag) t).toList();
    }

    static Optional<CompoundTag> blockEntityAt(CompoundTag chunkTag, BlockPos pos) {
        return chunkTag.getList("block_entities", Tag.TAG_COMPOUND).stream().map(t -> (CompoundTag) t)
                .filter(blockEntity -> (blockEntity.contains("x") ? blockEntity.getInt("x") : Integer.MIN_VALUE) == pos
                        .getX()
                        && (blockEntity.contains("y") ? blockEntity.getInt("y") : Integer.MIN_VALUE) == pos.getY()
                        && (blockEntity.contains("z") ? blockEntity.getInt("z") : Integer.MIN_VALUE) == pos.getZ())
                .findFirst();
    }

    static Optional<UUID> entityUuid(CompoundTag entityTag) {
        return UUIDUtil.CODEC.parse(NbtOps.INSTANCE, entityTag.get("UUID")).result();
    }

    static List<String> itemIds(CompoundTag containerTag) {
        return containerTag.getList("Items", Tag.TAG_COMPOUND).stream().map(t -> (CompoundTag) t)
                .map(item -> (item.contains("id") ? item.getString("id") : "?"))
                .toList();
    }

    static CompoundTag levelData(Path saveRoot) {
        try {
            CompoundTag root = NbtIo.readCompressed(saveRoot.resolve("level.dat"), NbtAccounter.unlimitedHeap());
            return root.getCompound("Data");
        } catch (IOException e) {
            throw new RuntimeException("failed reading level.dat under " + saveRoot, e);
        }
    }

    static boolean hasPlayerRecord(Path saveRoot) {
        return !CaptureReadback.levelData(saveRoot).getCompound("Player").isEmpty();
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

    static List<Path> mapDataFiles(Path saveRoot) {
        Path dataDirectory = saveRoot.resolve("data");
        if (!Files.isDirectory(dataDirectory)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(dataDirectory)) {
            return files.filter(file -> {
                String name = file.getFileName().toString();
                return name.startsWith("map_") && name.endsWith(".dat");
            }).sorted().toList();
        } catch (IOException e) {
            throw new RuntimeException("failed listing data/ under " + saveRoot, e);
        }
    }

    static List<Integer> mapDataIds(Path saveRoot) {
        List<Integer> ids = new ArrayList<>();
        for (Path file : mapDataFiles(saveRoot)) {
            String name = file.getFileName().toString();
            ids.add(Integer.parseInt(name.substring("map_".length(), name.length() - ".dat".length())));
        }
        return ids;
    }

    static CompoundTag readDataInner(Path dataFile) {
        try {
            return NbtIo.readCompressed(dataFile, NbtAccounter.unlimitedHeap()).getCompound("data");
        } catch (IOException e) {
            throw new RuntimeException("failed reading data file " + dataFile, e);
        }
    }

    static boolean isWellFormedMapImage(CompoundTag mapDataInner) {
        return mapDataInner.getByteArray("colors").length == 16384;
    }

    static long distinctNonZeroColors(CompoundTag mapDataInner) {
        byte[] colors = mapDataInner.getByteArray("colors");
        Set<Byte> distinct = new HashSet<>();
        for (byte color : colors) {
            if (color != 0) {
                distinct.add(color);
            }
        }
        return (long) distinct.size();
    }

    static OptionalInt idCountsMax(Path saveRoot) {
        Path file = saveRoot.resolve("data").resolve("idcounts.dat");
        if (!Files.isRegularFile(file)) {
            return OptionalInt.empty();
        }
        CompoundTag inner = readDataInner(file);
        int map = inner.contains("map") ? inner.getInt("map") : Integer.MIN_VALUE;
        return map == Integer.MIN_VALUE ? OptionalInt.empty() : OptionalInt.of(map);
    }

    static JsonObject advancementsJson(Path saveRoot, UUID uuid) {
        return readJson(saveRoot.resolve("advancements").resolve(uuid + ".json"));
    }

    static JsonObject statsJson(Path saveRoot, UUID uuid) {
        return readJson(saveRoot.resolve("stats").resolve(uuid + ".json"));
    }

    static List<String> progressFileNames(Path saveRoot, String directory) {
        Path folder = saveRoot.resolve(directory);
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(folder)) {
            return files.map(file -> file.getFileName().toString()).sorted().toList();
        } catch (IOException e) {
            throw new RuntimeException("failed listing " + directory + "/ under " + saveRoot, e);
        }
    }

    static byte[] progressFileBytes(Path saveRoot, String directory, UUID uuid) {
        Path file = saveRoot.resolve(directory).resolve(uuid + ".json");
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
