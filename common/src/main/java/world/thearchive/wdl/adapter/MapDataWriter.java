// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.INBTBase;
import net.minecraft.nbt.NBTTagCompound;

import world.thearchive.wdl.core.AtomicFileWrite;

/**
 * The {@code data/idcounts.dat} file is the map allocator's high-water, and at 1.13.2 it is a different on-disk shape
 * than the map file: a root {@code {map: int}} written UNCOMPRESSED, with no {@code data} wrapper and no
 * {@code DataVersion}, the bytes vanilla's {@code DimensionSavedDataManager} writes and reads.
 */
final class MapDataWriter {
    private static final String ID_COUNTS_KEY = "idcounts";
    private static final String MAP_KEY = "map";

    private static final int DATA_VERSION = 1631;

    private MapDataWriter() {}

    public static NBTTagCompound serializeIdCounts(int maxId) {
        NBTTagCompound idCounts = new NBTTagCompound();
        idCounts.putInt(MAP_KEY, maxId);
        return idCounts;
    }

    /**
     * Wrap {@code dataTag} as {@code {data, DataVersion}} and gzip it to {@code dataDirectory/<key>.dat} through
     * {@link AtomicFileWrite}, so a rewrite leaves the old file or the new one.
     */
    public static void write(Path dataDirectory, String key, INBTBase dataTag) throws IOException {
        ByteArrayOutputStream staged = new ByteArrayOutputStream();
        CompressedStreamTools.writeCompressed(envelope(dataTag), staged);
        AtomicFileWrite.write(dataDirectory.resolve(key + ".dat"), staged.toByteArray());
    }

    /**
     * Write {@code dataTag} to {@code dataDirectory/idcounts.dat}. Losing this file restarts the reopened world's map
     * allocator at id 0, which overwrites archived map data.
     */
    public static void writeIdCounts(Path dataDirectory, INBTBase dataTag) throws IOException {
        ByteArrayOutputStream staged = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(staged);
        CompressedStreamTools.write((NBTTagCompound) dataTag, out);
        out.flush();
        AtomicFileWrite.write(dataDirectory.resolve(ID_COUNTS_KEY + ".dat"), staged.toByteArray());
    }

    private static NBTTagCompound envelope(INBTBase dataTag) {
        NBTTagCompound envelope = new NBTTagCompound();
        envelope.put("data", dataTag);
        envelope.putInt("DataVersion", DATA_VERSION);
        return envelope;
    }

    public static int readIdCounts(Path dataDirectory) throws IOException {
        Path file = dataDirectory.resolve(ID_COUNTS_KEY + ".dat");
        if (!Files.exists(file)) {
            return -1;
        }
        NBTTagCompound root;
        try (InputStream input = Files.newInputStream(file)) {
            root = CompressedStreamTools.read(new DataInputStream(input));
        }
        return root.contains(MAP_KEY) ? root.getInt(MAP_KEY) : -1;
    }
}
