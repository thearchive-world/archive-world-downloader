// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.datafix.DataFixesManager;
import net.minecraft.world.storage.ISaveFormat;
import net.minecraft.world.storage.SaveFormatOld;
import net.minecraft.world.storage.SaveHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import world.thearchive.wdl.adapter.impl.LevelDataWriterImpl;
import world.thearchive.wdl.core.WorldOutputConfig;
import world.thearchive.wdl.testsupport.TestRegistries;

class LevelDatRoundTripTest {
    private final LevelDataWriter writer = new LevelDataWriterImpl();

    @Test
    void levelDatRoundTripsVoidGeneratorSeedAndDataVersion(@TempDir Path directory) throws IOException {
        TestRegistries.bootstrap();
        LevelDataWriter.LevelData built = writer.buildLevelData(WorldOutputConfig.DEFAULTS, null);

        NBTTagCompound dataTag = built.worldData().cloneNBTCompound(null);
        long originalSeed = dataTag.getLong("RandomSeed");
        assertEquals("flat", dataTag.getString("generatorName"), "the void world is a (flat) superflat generator");

        Path levelDat = directory.resolve("level.dat");
        NBTTagCompound root = new NBTTagCompound();
        root.put("Data", dataTag);
        try (OutputStream out = Files.newOutputStream(levelDat)) {
            CompressedStreamTools.writeCompressed(root, out);
        }
        NBTTagCompound back;
        try (InputStream in = Files.newInputStream(levelDat)) {
            back = CompressedStreamTools.readCompressed(in).getCompound("Data");
        }

        assertTrue((back.contains("DataVersion") ? back.getInt("DataVersion") : -1) > 0, "DataVersion survives");
        assertTrue(back.contains("SpawnX"), "spawn survives");
        assertEquals("flat", back.getString("generatorName"), "the flat-void generator survives the round-trip");
        assertEquals(originalSeed, back.getLong("RandomSeed"), "seed survives the round-trip");
    }

    @Test
    void buildsWithoutWorldgenRegistries() {
        TestRegistries.bootstrap();
        assertDoesNotThrow(() -> writer.buildLevelData(WorldOutputConfig.DEFAULTS, null),
                "must derive the void generator, not fail");
    }

    @Test
    void savesLevelDatThroughTheProductionLevelStorage(@TempDir Path saves) throws IOException {
        TestRegistries.bootstrap();
        LevelDataWriter.LevelData built = writer.buildLevelData(WorldOutputConfig.DEFAULTS, null);

        SaveHandler storage = (SaveHandler) storageSource(saves).getSaveLoader("wdltest", null);
        writer.save(storage, built, null);

        Path levelDat = saves.resolve("wdltest").resolve("level.dat");
        assertTrue(Files.exists(levelDat), "save() must write level.dat via the vanilla SaveHandler envelope");

        NBTTagCompound data = readData(levelDat);
        assertTrue((data.contains("DataVersion") ? data.getInt("DataVersion") : -1) > 0,
                "DataVersion survives the production save");
        assertEquals("flat", data.getString("generatorName"), "the void world is a (flat) superflat generator");
    }

    @Test
    void levelDatCarriesTheGivenWorldName(@TempDir Path saves) throws IOException {
        TestRegistries.bootstrap();
        SaveHandler storage = (SaveHandler) storageSource(saves).getSaveLoader("named", null);
        writer.save(storage, writer.buildLevelData(WorldOutputConfig.DEFAULTS, "My Base"), null);
        assertEquals("My Base", levelName(saves.resolve("named")), "the typed name is written as LevelName");
    }

    @Test
    void levelDatDefaultsTheWorldNameWhenAbsent(@TempDir Path saves) throws IOException {
        TestRegistries.bootstrap();
        SaveHandler storage = (SaveHandler) storageSource(saves).getSaveLoader("unnamed", null);
        writer.save(storage, writer.buildLevelData(WorldOutputConfig.DEFAULTS, null), null);
        assertEquals("Archive World Downloader", levelName(saves.resolve("unnamed")),
                "a null name falls back to the writer default");
    }

    private static ISaveFormat storageSource(Path saves) {
        return new SaveFormatOld(saves, saves.resolve("backups"), DataFixesManager.getDataFixer());
    }

    private static String levelName(Path worldFolder) throws IOException {
        return readData(worldFolder.resolve("level.dat")).getString("LevelName");
    }

    private static NBTTagCompound readData(Path levelDat) throws IOException {
        try (InputStream in = Files.newInputStream(levelDat)) {
            return CompressedStreamTools.readCompressed(in).getCompound("Data");
        }
    }
}
