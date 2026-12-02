// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import world.thearchive.wdl.testsupport.TestRegistries;

class MapDataWriterRoundTripTest {
    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.bootstrap();
    }

    @Test
    void serializeIdCountsIsTheMapMaxIdShape() {
        CompoundTag idCounts = MapDataWriter.serializeIdCounts(50);

        assertEquals(50, (idCounts.contains("map") ? idCounts.getInt("map") : -1),
                "idcounts inner data is {map: maxId}");
    }

    @Test
    void writeWrapsDataVersionGzipsAndRoundTrips(@TempDir Path directory) throws IOException {
        Path dataDirectory = directory.resolve("data"); // does not exist yet: write() must create it
        CompoundTag inner = new CompoundTag();
        inner.putString("hello", "world");
        inner.putInt("xCenter", 0);

        MapDataWriter.write(dataDirectory, "map_3", inner);

        Path file = dataDirectory.resolve("map_3.dat");
        assertTrue(Files.exists(file), "write() creates the data/ directory and the <key>.dat file");

        CompoundTag envelope;
        try (InputStream in = Files.newInputStream(file)) {
            envelope = NbtIo.readCompressed(in);
        }
        assertTrue((envelope.contains("DataVersion") ? envelope.getInt("DataVersion") : -1) > 0,
                "the {data, DataVersion} envelope carries the current data version");
        CompoundTag back = envelope.getCompound("data");
        assertEquals("world", back.getString("hello"), "the inner data tag round-trips under data/");
        assertEquals(0, (back.contains("xCenter") ? back.getInt("xCenter") : -1));
    }

    @Test
    void idCountsRoundTripsUnderTheDataEnvelope(@TempDir Path directory) throws IOException {
        Path dataDirectory = directory.resolve("data");

        MapDataWriter.writeIdCounts(dataDirectory, MapDataWriter.serializeIdCounts(7));

        CompoundTag envelope;
        try (InputStream in = Files.newInputStream(dataDirectory.resolve("idcounts.dat"))) {
            envelope = NbtIo.readCompressed(in);
        }
        assertEquals(7, envelope.getCompound("data").contains("map") ? envelope.getCompound("data").getInt("map") : -1,
                "data/idcounts.dat is {data:{map:7}, DataVersion}");
    }

    @Test
    void anIdCountsWriteThatFailsAtTheStagedFileLeavesTheFloorOnDisk(@TempDir Path directory) throws IOException {
        Path dataDirectory = directory.resolve("data");
        MapDataWriter.writeIdCounts(dataDirectory, MapDataWriter.serializeIdCounts(500));
        // A directory where the staged sibling belongs: only the staged route fails here, so this is what
        // separates it from a direct write.
        Files.createDirectory(dataDirectory.resolve("idcounts.dat.tmp"));

        assertThrows(IOException.class,
                () -> MapDataWriter.writeIdCounts(dataDirectory, MapDataWriter.serializeIdCounts(900)));

        assertEquals(500, MapDataWriter.readIdCounts(dataDirectory),
                "a write that failed at the staged file never touched the floor already on disk");
    }

    @Test
    void aRewriteBlockedAtItsStagedFileThrowsAndKeepsTheFirstPicture(@TempDir Path directory) throws IOException {
        Path dataDirectory = directory.resolve("data");
        CompoundTag first = new CompoundTag();
        first.putString("picture", "first");
        MapDataWriter.write(dataDirectory, "map_7", first);
        Files.createDirectory(dataDirectory.resolve("map_7.dat.tmp"));
        CompoundTag second = new CompoundTag();
        second.putString("picture", "second");

        assertThrows(IOException.class, () -> MapDataWriter.write(dataDirectory, "map_7", second));

        CompoundTag envelope;
        try (InputStream in = Files.newInputStream(dataDirectory.resolve("map_7.dat"))) {
            envelope = NbtIo.readCompressed(in);
        }
        assertEquals("first", envelope.getCompound("data").getString("picture"),
                "a rewrite that failed at the staged file never touched the picture already on disk");
    }

    @Test
    void readIdCountsReturnsTheWrittenMaxIdOrMinusOneWhenAbsent(@TempDir Path directory) throws IOException {
        Path dataDirectory = directory.resolve("data");
        assertEquals(-1, MapDataWriter.readIdCounts(dataDirectory), "absent idcounts reads as -1");

        MapDataWriter.writeIdCounts(dataDirectory, MapDataWriter.serializeIdCounts(500));

        assertEquals(500, MapDataWriter.readIdCounts(dataDirectory), "reads the map high-water back");
    }
}
