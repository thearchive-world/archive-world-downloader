// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.storage.LevelStorageSource;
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
        TestRegistries.frozen();
    }

    private static CompoundTag capturedPlayerTag() {
        CompoundTag tag = new CompoundTag();
        tag.putString("wdlMarker", "captured-player");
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

    @Test
    void savesWithCapturedPlayerWritePlayerGameTypeSpawnAndDifficulty(@TempDir Path saves) throws IOException {
        CapturedPlayer captured = new CapturedPlayer(capturedPlayerTag(), new BlockPos(120, 72, -340), 90.0F, 12.0F,
                Level.NETHER, GameType.CREATIVE, Difficulty.HARD);

        CompoundTag data = saveAndReadBack(saves, "withplayer", captured);

        assertTrue(data.contains("Player"), "the captured player is routed into the Player slot");
        assertEquals("captured-player", data.getCompoundOrEmpty("Player").getStringOr("wdlMarker", ""),
                "the Player slot holds the captured tag");
        assertEquals(GameType.CREATIVE.getId(), data.getIntOr("GameType", -99), "GameType flips to creative");
        assertEquals((byte) Difficulty.HARD.getId(), data.getByteOr("Difficulty", (byte) -1), "captured difficulty");

        GlobalPos spawn = data.read("spawn", LevelData.RespawnData.CODEC).orElseThrow().globalPos();
        assertEquals(Level.NETHER, spawn.dimension(), "the world spawn carries the capture dimension");
        assertEquals(new BlockPos(120, 72, -340), spawn.pos(), "the world spawn is the capture position");
        assertTrue(data.getBooleanOr("initialized", false),
                "level.dat is marked initialized so vanilla keeps this spawn on first open");
    }

    @Test
    void savesWithOutOfRangeCapturedYawPersistValidSpawnYaw(@TempDir Path saves) throws IOException {
        CapturedPlayer captured = new CapturedPlayer(capturedPlayerTag(), BlockPos.ZERO, 271.2334F, 12.0F,
                Level.OVERWORLD, GameType.SURVIVAL, Difficulty.NORMAL);

        CompoundTag data = saveAndReadBack(saves, "outofrangeyaw", captured);

        float yaw = data.read("spawn", LevelData.RespawnData.CODEC).orElseThrow().yaw();
        assertTrue(yaw >= -180.0F && yaw < 180.0F, "the persisted spawn yaw is wrapped into the codec's valid range");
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

        assertFalse(data.contains("Player"), "no captured player -> no Player slot");
        assertEquals(GameType.SURVIVAL.getId(), data.getIntOr("GameType", -99),
                "the void world stays the default survival");
        assertTrue(data.contains("spawn"), "the default spawn is still written");
        assertTrue(data.getBooleanOr("initialized", false), "the void world is marked initialized too");
    }

    @Test
    void aNullCapturedPlayerLeavesAnExistingLevelDatAlone(@TempDir Path saves) throws IOException {
        CapturedPlayer captured = new CapturedPlayer(capturedPlayerTag(), new BlockPos(120, 72, -340), 90.0F, 12.0F,
                Level.NETHER, GameType.CREATIVE, Difficulty.HARD);
        saveAndReadBack(saves, "resumed", captured);

        CompoundTag data = saveAndReadBack(saves, "resumed", null);

        assertEquals("captured-player", data.getCompoundOrEmpty("Player").getStringOr("wdlMarker", ""),
                "a finish with no player of its own must not overwrite the player record already in the folder");
        assertEquals(GameType.CREATIVE.getId(), data.getIntOr("GameType", -99),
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
                Level.OVERWORLD, GameType.CREATIVE, Difficulty.NORMAL);

        CompoundTag data = saveAndReadBack(saves, "rootvehicle", captured);

        CompoundTag rootVehicle = data.getCompoundOrEmpty("Player").getCompoundOrEmpty("RootVehicle");
        assertEquals("minecraft:chest_boat", rootVehicle.getCompoundOrEmpty("Entity").getStringOr("id", ""),
                "the Entity child keeps its id, or loadEntityRecursive silently skips it (no re-seat)");
        assertEquals(boat, rootVehicle.read("Attach", UUIDUtil.CODEC).orElse(null),
                "Attach round-trips through UUIDUtil.CODEC as the direct vehicle UUID the re-seat matches");
    }

    private static CompoundTag recordWithPlayerUuid() {
        CompoundTag tag = capturedPlayerTag();
        tag.putIntArray("UUID", new int[] { 1, 2, 3, 4 });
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
        return new CapturedPlayer(tag, BlockPos.ZERO, 0.0F, 0.0F, Level.OVERWORLD, GameType.CREATIVE,
                Difficulty.NORMAL);
    }

    @Test
    void savingLeavesNoPlayerUuidInLevelDat(@TempDir Path saves) throws IOException {
        CompoundTag data = saveAndReadBack(saves, "playeruuid", capturedFrom(recordWithPlayerUuidAndMount()));

        CompoundTag player = data.getCompoundOrEmpty("Player");
        assertFalse(player.contains("UUID"), "the player's UUID is not saved in level.dat");
    }

    @Test
    void savingWithNoInventoryStillRemovesTheUuid(@TempDir Path saves) throws IOException {
        CompoundTag withoutInventory = recordWithPlayerUuid();
        withoutInventory.remove("Inventory");

        CompoundTag data = saveAndReadBack(saves, "noinventory", capturedFrom(withoutInventory));

        CompoundTag player = data.getCompoundOrEmpty("Player");
        assertFalse(player.contains("Inventory"), "precondition: this record has no inventory");
        assertFalse(player.contains("UUID"), "the player's UUID is not saved in level.dat");
    }

    @Test
    void savingKeepsTheItemsAndTheMountsOwnUuid(@TempDir Path saves) throws IOException {
        CompoundTag data = saveAndReadBack(saves, "keepsrest", capturedFrom(recordWithPlayerUuidAndMount()));

        CompoundTag player = data.getCompoundOrEmpty("Player");
        assertFalse(player.getListOrEmpty("Inventory").isEmpty(), "the inventory stays");
        assertFalse(player.getListOrEmpty("EnderItems").isEmpty(), "the ender chest stays");
        CompoundTag rootVehicle = player.getCompoundOrEmpty("RootVehicle");
        assertEquals(MOUNT, rootVehicle.read("Attach", UUIDUtil.CODEC).orElse(null), "the re-seat's Attach stays");
        CompoundTag mount = rootVehicle.getCompoundOrEmpty("Entity");
        assertTrue(mount.contains("UUID"), "the mount keeps its own UUID");
    }

    @Test
    void savingSalvagedRecordOnPriorWithUuidLeavesNone(@TempDir Path saves) throws IOException {
        CompoundTag salvaged = PlayerTag.salvagedMount(recordWithPlayerUuidAndMount(), 1234, Level.OVERWORLD,
                BlockPos.ZERO, 0.0F, 0.0F, MOUNT,
                EntityFixtures.entityAt("minecraft:chest_boat", MOUNT, 0.5, 64.0, 0.5));
        assertTrue(salvaged.contains("UUID"), "the salvage copies the prior's UUID");

        CompoundTag data = saveAndReadBack(saves, "salvaged", capturedFrom(salvaged));

        CompoundTag player = data.getCompoundOrEmpty("Player");
        assertFalse(player.contains("UUID"), "the player's UUID is not saved in level.dat");
    }
}
