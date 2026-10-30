// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import world.thearchive.wdl.adapter.impl.LevelDataWriterImpl;
import world.thearchive.wdl.core.WorldOutputConfig;
import world.thearchive.wdl.testsupport.EntityFixtures;
import world.thearchive.wdl.testsupport.TestRegistries;

class LevelDatPlayerRoundTripTest {
    private final LevelDataWriter writer = new LevelDataWriterImpl();

    // A client saveWithoutId always carries its UUID.
    private static final UUID PLAYER_UUID = UUID.fromString("11111111-2222-3333-4444-555555555555");

    private static CompoundTag capturedPlayerTag() {
        CompoundTag tag = new CompoundTag();
        tag.putString("wdlMarker", "captured-player");
        tag.store("UUID", UUIDUtil.CODEC, PLAYER_UUID);
        tag.put("Inventory", new ListTag());
        return tag;
    }

    private CompoundTag saveAndReadBack(Path saves, String name, @Nullable CapturedPlayer player)
            throws IOException {
        RegistryAccess.Frozen registries = TestRegistries.frozen();
        LevelDataWriter.LevelData built = writer.buildLevelData(registries, WorldOutputConfig.DEFAULTS, null);
        LevelStorageSource source = LevelStorageSource.createDefault(saves);
        try (LevelStorageSource.LevelStorageAccess access = source.createAccess(name)) {
            writer.save(access, built, player);
        }
        Path levelDat = saves.resolve(name).resolve("level.dat");
        return NbtIo.readCompressed(levelDat, NbtAccounter.unlimitedHeap()).getCompoundOrEmpty("Data");
    }

    private static CompoundTag playerData(Path saves, String name) throws IOException {
        Path file = saves.resolve(name).resolve("players").resolve("data").resolve(PLAYER_UUID + ".dat");
        return NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
    }

    @Test
    void savesWithCapturedPlayerWritePlayerGameTypeSpawnAndDifficulty(@TempDir Path saves) throws IOException {
        CapturedPlayer captured = new CapturedPlayer(capturedPlayerTag(), new BlockPos(120, 72, -340), 90.0F, 12.0F,
                Level.NETHER, GameType.CREATIVE, Difficulty.HARD);

        CompoundTag data = saveAndReadBack(saves, "withplayer", captured);

        assertEquals(PLAYER_UUID, data.read("singleplayer_uuid", UUIDUtil.CODEC).orElse(null),
                "level.dat stamps the captured player's singleplayer_uuid");
        assertEquals("captured-player", playerData(saves, "withplayer").getStringOr("wdlMarker", ""),
                "players/data/<uuid>.dat is exactly the captured tag");
        assertEquals(GameType.CREATIVE.getId(), data.getIntOr("GameType", -99), "GameType flips to creative");
        LevelSettings.DifficultySettings difficulty = data
                .read("difficulty_settings", LevelSettings.DifficultySettings.CODEC).orElseThrow();
        assertEquals(Difficulty.HARD, difficulty.difficulty(), "captured difficulty");

        GlobalPos spawn = data.read("spawn", LevelData.RespawnData.CODEC).orElseThrow().globalPos();
        assertEquals(Level.NETHER, spawn.dimension(), "the world spawn carries the capture dimension");
        assertEquals(new BlockPos(120, 72, -340), spawn.pos(), "the world spawn is the capture position");
        assertTrue(data.getBooleanOr("initialized", false),
                "level.dat is marked initialized so vanilla keeps this spawn on first open");
    }

    @Test
    void savesWithSurvivalOptOutWriteTheCapturedMode(@TempDir Path saves) throws IOException {
        CapturedPlayer captured = new CapturedPlayer(capturedPlayerTag(), BlockPos.ZERO, 0.0F, 0.0F,
                Level.OVERWORLD, GameType.SURVIVAL, Difficulty.NORMAL);

        CompoundTag data = saveAndReadBack(saves, "survival", captured);

        assertEquals(GameType.SURVIVAL.getId(), data.getIntOr("GameType", -99),
                "the survival opt-out writes the captured (survival) mode, not creative");
    }

    @Test
    void savesWithNullCapturedPlayerMatchTodaysVoidOutput(@TempDir Path saves) throws IOException {
        CompoundTag data = saveAndReadBack(saves, "noplayer", null);

        assertFalse(data.contains("Player"), "level.dat carries no Player compound");
        assertEquals(GameType.SURVIVAL.getId(), data.getIntOr("GameType", -99),
                "the void world stays the default survival");
        assertTrue(data.contains("spawn"), "the default spawn is still written");
        assertTrue(data.getBooleanOr("initialized", false), "the void world is marked initialized too");
    }

    @Test
    void aNullCapturedPlayerKeepsTheExistingSingleplayerStamp(@TempDir Path saves) throws IOException {
        CapturedPlayer captured = new CapturedPlayer(capturedPlayerTag(), new BlockPos(120, 72, -340), 90.0F, 12.0F,
                Level.OVERWORLD, GameType.CREATIVE, Difficulty.HARD);
        CompoundTag first = saveAndReadBack(saves, "resumed", captured);
        assertTrue(first.contains("singleplayer_uuid"), "the captured finish stamps the folder");

        // A disconnect-flushed finish over the same folder: no live player to read.
        CompoundTag second = saveAndReadBack(saves, "resumed", null);

        assertEquals(first.read("singleplayer_uuid", UUIDUtil.CODEC).orElse(null),
                second.read("singleplayer_uuid", UUIDUtil.CODEC).orElse(null),
                "a finish with no player of its own must carry the stamp already in the folder: it is the only "
                        + "handle on the player file still sitting there, so dropping it strands that record and "
                        + "every later resume silently stops carrying its ender chest and parked mount forward");
        assertNotNull(writer.readPriorPlayer(saves.resolve("resumed").resolve("level.dat")),
                "and the prior player still resolves through it, which is what the carry-forwards read");
    }

    @Test
    void savesCapturedPlayerRootVehicleInTheShapeLoadAndSpawnParentVehicleReads(@TempDir Path saves)
            throws IOException {
        CompoundTag playerTag = capturedPlayerTag();
        UUID boat = UUID.fromString("0fedcba9-8765-4321-fedc-ba9876543210");
        CompoundTag boatTag = EntityFixtures.entityTag("minecraft:chest_boat");
        PlayerTag.setRootVehicle(playerTag, boat, boatTag);
        CapturedPlayer captured = new CapturedPlayer(playerTag, BlockPos.ZERO, 0.0F, 0.0F,
                Level.OVERWORLD, GameType.CREATIVE, Difficulty.NORMAL);

        saveAndReadBack(saves, "rootvehicle", captured);

        CompoundTag rootVehicle = playerData(saves, "rootvehicle").getCompoundOrEmpty("RootVehicle");
        assertEquals("minecraft:chest_boat", rootVehicle.getCompoundOrEmpty("Entity").getStringOr("id", ""),
                "the Entity child keeps its id, or loadEntityRecursive silently skips it (no re-seat)");
        assertEquals(boat, rootVehicle.read("Attach", UUIDUtil.CODEC).orElse(null),
                "Attach round-trips through UUIDUtil.CODEC as the direct vehicle UUID the re-seat matches");
    }

    @Test
    void savesTheSalvagedMountRecordUnderThePlayersUuid(@TempDir Path saves) throws IOException {
        UUID boat = UUID.fromString("0fedcba9-8765-4321-fedc-ba9876543210");
        CompoundTag salvaged = PlayerTag.salvagedMount(null, PLAYER_UUID, Level.OVERWORLD, BlockPos.ZERO, 0.0F, 0.0F,
                boat, EntityFixtures.entityTag("minecraft:chest_boat"));
        CapturedPlayer captured = new CapturedPlayer(salvaged, BlockPos.ZERO, 0.0F, 0.0F, Level.OVERWORLD,
                GameType.SURVIVAL, Difficulty.NORMAL);

        CompoundTag data = saveAndReadBack(saves, "salvaged", captured);

        assertEquals(PLAYER_UUID, data.read("singleplayer_uuid", UUIDUtil.CODEC).orElse(null),
                "the save files the salvaged record by its UUID, so without one it throws before level.dat");
        assertEquals(boat, playerData(saves, "salvaged").getCompoundOrEmpty("RootVehicle")
                .read("Attach", UUIDUtil.CODEC).orElse(null), "and the player file carries the salvaged mount");
    }
}
