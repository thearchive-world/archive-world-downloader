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
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.DimensionType;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.chunk.storage.AnvilSaveConverter;
import net.minecraft.world.storage.ISaveHandler;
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

    private static NBTTagCompound capturedPlayerTag() {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("wdlMarker", "captured-player");
        tag.setTag("Inventory", new NBTTagList());
        return tag;
    }

    private NBTTagCompound saveAndReadBack(Path saves, String name, @Nullable CapturedPlayer player)
            throws IOException {
        TestRegistries.bootstrap();
        LevelDataWriter.LevelData built = writer.buildLevelData(WorldOutputConfig.DEFAULTS, null);
        ISaveHandler storage = new AnvilSaveConverter(saves.toFile(), null).getSaveLoader(name, true);
        writer.save(storage, built, player);
        Path levelDat = saves.resolve(name).resolve("level.dat");
        try (InputStream in = Files.newInputStream(levelDat)) {
            return CompressedStreamTools.readCompressed(in).getCompoundTag("Data");
        }
    }

    @Test
    void savesWithCapturedPlayerWritePlayerGameTypeSpawnAndDifficulty(@TempDir Path saves) throws IOException {
        CapturedPlayer captured = new CapturedPlayer(capturedPlayerTag(), new BlockPos(120, 72, -340), 90.0F, 12.0F,
                DimensionType.NETHER, GameType.CREATIVE, EnumDifficulty.HARD);

        NBTTagCompound data = saveAndReadBack(saves, "withplayer", captured);

        assertTrue(data.hasKey("Player"), "the captured player is routed into the Player slot");
        assertEquals("captured-player", data.getCompoundTag("Player").getString("wdlMarker"),
                "the Player slot holds the captured tag");
        assertEquals(GameType.CREATIVE.getID(), (data.hasKey("GameType") ? data.getInteger("GameType") : -99),
                "GameType flips to creative");
        assertEquals((byte) EnumDifficulty.HARD.getDifficultyId(),
                (data.hasKey("Difficulty") ? data.getByte("Difficulty") : (byte) -1), "captured difficulty");

        BlockPos spawn = new BlockPos(data.getInteger("SpawnX"), data.getInteger("SpawnY"), data.getInteger("SpawnZ"));
        assertEquals(new BlockPos(120, 72, -340), spawn, "the world spawn is the capture position");
        assertTrue(data.getBoolean("initialized"),
                "level.dat is marked initialized so vanilla keeps this spawn on first open");
    }

    @Test
    void savesWithSurvivalOptOutWriteTheCapturedMode(@TempDir Path saves) throws IOException {
        CapturedPlayer captured = new CapturedPlayer(capturedPlayerTag(), BlockPos.ORIGIN, 0.0F, 0.0F,
                DimensionType.OVERWORLD, GameType.SURVIVAL, EnumDifficulty.NORMAL);

        NBTTagCompound data = saveAndReadBack(saves, "survival", captured);

        assertEquals(GameType.SURVIVAL.getID(), (data.hasKey("GameType") ? data.getInteger("GameType") : -99),
                "the survival opt-out writes the captured (survival) mode, not creative");
    }

    @Test
    void savesWithNullCapturedPlayerMatchTodaysVoidOutput(@TempDir Path saves) throws IOException {
        NBTTagCompound data = saveAndReadBack(saves, "noplayer", null);

        assertFalse(data.hasKey("Player"), "no captured player -> no Player slot");
        assertEquals(GameType.SURVIVAL.getID(), (data.hasKey("GameType") ? data.getInteger("GameType") : -99),
                "the void world stays the default survival");
        assertTrue(data.hasKey("SpawnX"), "the default spawn is still written");
        assertTrue(data.getBoolean("initialized"), "the void world is marked initialized too");
    }

    @Test
    void aNullCapturedPlayerLeavesAnExistingLevelDatAlone(@TempDir Path saves) throws IOException {
        CapturedPlayer captured = new CapturedPlayer(capturedPlayerTag(), new BlockPos(120, 72, -340), 90.0F, 12.0F,
                DimensionType.NETHER, GameType.CREATIVE, EnumDifficulty.HARD);
        saveAndReadBack(saves, "resumed", captured);

        NBTTagCompound data = saveAndReadBack(saves, "resumed", null);

        assertEquals("captured-player", data.getCompoundTag("Player").getString("wdlMarker"),
                "a finish with no player of its own must not overwrite the player record already in the folder");
        assertEquals(GameType.CREATIVE.getID(), (data.hasKey("GameType") ? data.getInteger("GameType") : -99),
                "nor the rest of the prior level.dat it has nothing better to replace");
    }

    @Test
    void savesCapturedPlayerRootVehicleInTheShapeLoadAndSpawnParentVehicleReads(@TempDir Path saves)
            throws IOException {
        NBTTagCompound playerTag = capturedPlayerTag();
        UUID boat = UUID.fromString("0fedcba9-8765-4321-fedc-ba9876543210");
        NBTTagCompound boatTag = EntityFixtures.entityTag("minecraft:chest_boat");
        PlayerTag.setRootVehicle(playerTag, boat, boatTag);
        CapturedPlayer captured = new CapturedPlayer(playerTag, BlockPos.ORIGIN, 0.0F, 0.0F,
                DimensionType.OVERWORLD, GameType.CREATIVE, EnumDifficulty.NORMAL);

        NBTTagCompound data = saveAndReadBack(saves, "rootvehicle", captured);

        NBTTagCompound rootVehicle = data.getCompoundTag("Player").getCompoundTag("RootVehicle");
        assertEquals("minecraft:chest_boat", rootVehicle.getCompoundTag("Entity").getString("id"),
                "the Entity child keeps its id, or loadEntityRecursive silently skips it (no re-seat)");
        assertEquals(boat,
                rootVehicle.getUniqueId("Attach"),
                "Attach round-trips through NBTTagCompound.getUniqueId as the direct vehicle UUID the re-seat matches");
    }

    private static NBTTagCompound recordWithPlayerUuid() {
        NBTTagCompound tag = capturedPlayerTag();
        tag.setLong("UUIDMost", 1L);
        tag.setLong("UUIDLeast", 2L);
        return tag;
    }

    private static NBTTagCompound recordWithPlayerUuidAndMount() {
        NBTTagCompound tag = recordWithPlayerUuid();
        tag.setTag("Inventory", ItemFixtures.items("minecraft:diamond"));
        tag.setTag("EnderItems", ItemFixtures.items("minecraft:emerald"));
        PlayerTag.setRootVehicle(tag, MOUNT, EntityFixtures.entityAt("minecraft:chest_boat", MOUNT, 0.5, 64.0, 0.5));
        return tag;
    }

    private static CapturedPlayer capturedFrom(NBTTagCompound tag) {
        return new CapturedPlayer(tag, BlockPos.ORIGIN, 0.0F, 0.0F, DimensionType.OVERWORLD, GameType.CREATIVE,
                EnumDifficulty.NORMAL);
    }

    @Test
    void savingLeavesNoPlayerUuidInLevelDat(@TempDir Path saves) throws IOException {
        NBTTagCompound data = saveAndReadBack(saves, "playeruuid", capturedFrom(recordWithPlayerUuidAndMount()));

        NBTTagCompound player = data.getCompoundTag("Player");
        assertFalse(player.hasKey("UUIDMost"), "the player's UUIDMost is not saved in level.dat");
        assertFalse(player.hasKey("UUIDLeast"), "the player's UUIDLeast is not saved in level.dat");
    }

    @Test
    void savingWithNoInventoryStillRemovesTheUuid(@TempDir Path saves) throws IOException {
        NBTTagCompound withoutInventory = recordWithPlayerUuid();
        withoutInventory.removeTag("Inventory");

        NBTTagCompound data = saveAndReadBack(saves, "noinventory", capturedFrom(withoutInventory));

        NBTTagCompound player = data.getCompoundTag("Player");
        assertFalse(player.hasKey("Inventory"), "precondition: this record has no inventory");
        assertFalse(player.hasKey("UUIDMost"), "the player's UUIDMost is not saved in level.dat");
        assertFalse(player.hasKey("UUIDLeast"), "the player's UUIDLeast is not saved in level.dat");
    }

    @Test
    void savingKeepsTheItemsAndTheMountsOwnUuid(@TempDir Path saves) throws IOException {
        NBTTagCompound data = saveAndReadBack(saves, "keepsrest", capturedFrom(recordWithPlayerUuidAndMount()));

        NBTTagCompound player = data.getCompoundTag("Player");
        assertFalse(player.getTagList("Inventory", 10).hasNoTags(), "the inventory stays");
        assertFalse(player.getTagList("EnderItems", 10).hasNoTags(), "the ender chest stays");
        NBTTagCompound rootVehicle = player.getCompoundTag("RootVehicle");
        assertEquals(MOUNT, rootVehicle.getUniqueId("Attach"), "the re-seat's Attach stays");
        NBTTagCompound mount = rootVehicle.getCompoundTag("Entity");
        assertTrue(mount.hasKey("UUIDMost"), "the mount keeps its own UUIDMost");
        assertTrue(mount.hasKey("UUIDLeast"), "the mount keeps its own UUIDLeast");
    }

    @Test
    void savingSalvagedRecordOnPriorWithUuidLeavesNone(@TempDir Path saves) throws IOException {
        NBTTagCompound salvaged = PlayerTag.salvagedMount(recordWithPlayerUuidAndMount(), 1234, DimensionType.OVERWORLD,
                BlockPos.ORIGIN, 0.0F, 0.0F, MOUNT,
                EntityFixtures.entityAt("minecraft:chest_boat", MOUNT, 0.5, 64.0, 0.5));
        assertTrue(salvaged.hasKey("UUIDMost"), "the salvage copies the prior's UUIDMost");
        assertTrue(salvaged.hasKey("UUIDLeast"), "the salvage copies the prior's UUIDLeast");

        NBTTagCompound data = saveAndReadBack(saves, "salvaged", capturedFrom(salvaged));

        NBTTagCompound player = data.getCompoundTag("Player");
        assertFalse(player.hasKey("UUIDMost"), "the player's UUIDMost is not saved in level.dat");
        assertFalse(player.hasKey("UUIDLeast"), "the player's UUIDLeast is not saved in level.dat");
    }
}
