// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelStorage;
import net.minecraft.world.level.storage.class_99;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import world.thearchive.wdl.adapter.impl.LevelDataWriterImpl;
import world.thearchive.wdl.core.WorldOutputConfig;
import world.thearchive.wdl.testsupport.EntityFixtures;
import world.thearchive.wdl.testsupport.ItemFixtures;
import world.thearchive.wdl.testsupport.TestRegistries;

class LevelDatPlayerRoundTripTest {
    private static final UUID MOUNT = UUID.fromString("0fedcba9-8765-4321-fedc-ba9876543210");

    private final LevelDataWriter writer = new LevelDataWriterImpl();

    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.bootstrap();
    }

    private static CompoundTag capturedPlayerTag() {
        CompoundTag tag = new CompoundTag();
        tag.putString("wdlMarker", "captured-player");
        tag.put("Inventory", new ListTag());
        return tag;
    }

    private CompoundTag saveAndReadBack(Path saves, String name, @Nullable CapturedPlayer player)
            throws IOException {
        TestRegistries.bootstrap();
        LevelDataWriter.LevelData built = writer.buildLevelData(WorldOutputConfig.DEFAULTS, null);
        LevelStorage storage = (LevelStorage) new class_99(saves, saves.resolve("backups"), DataFixers.getDataFixer())
                .selectLevel(name, null);
        writer.save(storage, built, player);
        Path levelDat = saves.resolve(name).resolve("level.dat");
        try (InputStream in = Files.newInputStream(levelDat)) {
            return NbtIo.readCompressed(in).getCompound("Data");
        }
    }

    @Test
    void savesWithCapturedPlayerWritePlayerGameTypeSpawnAndDifficulty(@TempDir Path saves) throws IOException {
        CapturedPlayer captured = new CapturedPlayer(capturedPlayerTag(), new BlockPos(120, 72, -340), 90.0F, 12.0F,
                DimensionType.NETHER, GameType.CREATIVE, Difficulty.HARD);

        CompoundTag data = saveAndReadBack(saves, "withplayer", captured);

        assertTrue(data.contains("Player"), "the captured player is routed into the Player slot");
        assertEquals("captured-player", data.getCompound("Player").getString("wdlMarker"),
                "the Player slot holds the captured tag");
        assertEquals(GameType.CREATIVE.getId(), (data.contains("GameType") ? data.getInt("GameType") : -99),
                "GameType flips to creative");
        assertEquals((byte) Difficulty.HARD.getId(),
                (data.contains("Difficulty") ? data.getByte("Difficulty") : (byte) -1), "captured difficulty");

        BlockPos spawn = new BlockPos(data.getInt("SpawnX"), data.getInt("SpawnY"), data.getInt("SpawnZ"));
        assertEquals(new BlockPos(120, 72, -340), spawn, "the world spawn is the capture position");
        assertTrue(data.getBoolean("initialized"),
                "level.dat is marked initialized so vanilla keeps this spawn on first open");
    }

    @Test
    void savesWithSurvivalOptOutWriteTheCapturedMode(@TempDir Path saves) throws IOException {
        CapturedPlayer captured = new CapturedPlayer(capturedPlayerTag(), BlockPos.ZERO, 0.0F, 0.0F,
                DimensionType.field_18954, GameType.SURVIVAL, Difficulty.NORMAL);

        CompoundTag data = saveAndReadBack(saves, "survival", captured);

        assertEquals(GameType.SURVIVAL.getId(), (data.contains("GameType") ? data.getInt("GameType") : -99),
                "the survival opt-out writes the captured (survival) mode, not creative");
    }

    @Test
    void savesWithNullCapturedPlayerMatchTodaysVoidOutput(@TempDir Path saves) throws IOException {
        CompoundTag data = saveAndReadBack(saves, "noplayer", null);

        assertFalse(data.contains("Player"), "no captured player -> no Player slot");
        assertEquals(GameType.SURVIVAL.getId(), (data.contains("GameType") ? data.getInt("GameType") : -99),
                "the void world stays the default survival");
        assertTrue(data.contains("SpawnX"), "the default spawn is still written");
        assertTrue(data.getBoolean("initialized"), "the void world is marked initialized too");
    }

    @Test
    void aNullCapturedPlayerLeavesAnExistingLevelDatAlone(@TempDir Path saves) throws IOException {
        CapturedPlayer captured = new CapturedPlayer(capturedPlayerTag(), new BlockPos(120, 72, -340), 90.0F, 12.0F,
                DimensionType.NETHER, GameType.CREATIVE, Difficulty.HARD);
        saveAndReadBack(saves, "resumed", captured);

        CompoundTag data = saveAndReadBack(saves, "resumed", null);

        assertEquals("captured-player", data.getCompound("Player").getString("wdlMarker"),
                "a finish with no player of its own must not overwrite the player record already in the folder");
        assertEquals(GameType.CREATIVE.getId(), (data.contains("GameType") ? data.getInt("GameType") : -99),
                "nor the rest of the prior level.dat it has nothing better to replace");
    }

    @Test
    void savesCapturedPlayerRootVehicleInTheShapeLoadAndSpawnParentVehicleReads(@TempDir Path saves)
            throws IOException {
        CompoundTag playerTag = capturedPlayerTag();
        UUID boat = UUID.fromString("0fedcba9-8765-4321-fedc-ba9876543210");
        CompoundTag boatTag = EntityFixtures.entityTag("minecraft:chest_boat");
        PlayerTag.setRootVehicle(playerTag, boat, boatTag);
        CapturedPlayer captured = new CapturedPlayer(playerTag, BlockPos.ZERO, 0.0F, 0.0F,
                DimensionType.field_18954, GameType.CREATIVE, Difficulty.NORMAL);

        CompoundTag data = saveAndReadBack(saves, "rootvehicle", captured);

        CompoundTag rootVehicle = data.getCompound("Player").getCompound("RootVehicle");
        assertEquals("minecraft:chest_boat", rootVehicle.getCompound("Entity").getString("id"),
                "the Entity child keeps its id, or loadEntityRecursive silently skips it (no re-seat)");
        assertEquals(boat,
                rootVehicle.getUUID("Attach"),
                "Attach round-trips through CompoundTag.getUUID as the direct vehicle UUID the re-seat matches");
    }

    private static CompoundTag recordWithPlayerUuid() {
        CompoundTag tag = capturedPlayerTag();
        tag.putLong("UUIDMost", 1L);
        tag.putLong("UUIDLeast", 2L);
        return tag;
    }

    private static CompoundTag recordWithPlayerUuidAndMount() {
        CompoundTag tag = recordWithPlayerUuid();
        tag.put("Inventory", ItemFixtures.items("minecraft:diamond"));
        tag.put("EnderItems", ItemFixtures.items("minecraft:emerald"));
        PlayerTag.setRootVehicle(tag, MOUNT, EntityFixtures.entityAt("minecraft:chest_boat", MOUNT, 0.5, 64.0, 0.5));
        return tag;
    }

    private static CapturedPlayer capturedFrom(CompoundTag tag) {
        return new CapturedPlayer(tag, BlockPos.ZERO, 0.0F, 0.0F, DimensionType.field_18954, GameType.CREATIVE,
                Difficulty.NORMAL);
    }

    @Test
    void savingLeavesNoPlayerUuidInLevelDat(@TempDir Path saves) throws IOException {
        CompoundTag data = saveAndReadBack(saves, "playeruuid", capturedFrom(recordWithPlayerUuidAndMount()));

        CompoundTag player = data.getCompound("Player");
        assertFalse(player.contains("UUIDMost"), "the player's UUIDMost is not saved in level.dat");
        assertFalse(player.contains("UUIDLeast"), "the player's UUIDLeast is not saved in level.dat");
    }

    @Test
    void savingWithNoInventoryStillRemovesTheUuid(@TempDir Path saves) throws IOException {
        CompoundTag withoutInventory = recordWithPlayerUuid();
        withoutInventory.remove("Inventory");

        CompoundTag data = saveAndReadBack(saves, "noinventory", capturedFrom(withoutInventory));

        CompoundTag player = data.getCompound("Player");
        assertFalse(player.contains("Inventory"), "precondition: this record has no inventory");
        assertFalse(player.contains("UUIDMost"), "the player's UUIDMost is not saved in level.dat");
        assertFalse(player.contains("UUIDLeast"), "the player's UUIDLeast is not saved in level.dat");
    }

    @Test
    void savingKeepsTheItemsAndTheMountsOwnUuid(@TempDir Path saves) throws IOException {
        CompoundTag data = saveAndReadBack(saves, "keepsrest", capturedFrom(recordWithPlayerUuidAndMount()));

        CompoundTag player = data.getCompound("Player");
        assertFalse(player.getList("Inventory", 10).isEmpty(), "the inventory stays");
        assertFalse(player.getList("EnderItems", 10).isEmpty(), "the ender chest stays");
        CompoundTag rootVehicle = player.getCompound("RootVehicle");
        assertEquals(MOUNT, rootVehicle.getUUID("Attach"), "the re-seat's Attach stays");
        CompoundTag mount = rootVehicle.getCompound("Entity");
        assertTrue(mount.contains("UUIDMost"), "the mount keeps its own UUIDMost");
        assertTrue(mount.contains("UUIDLeast"), "the mount keeps its own UUIDLeast");
    }
}
