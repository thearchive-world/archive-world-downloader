// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static world.thearchive.wdl.testsupport.OldPlayerRecords.DATA_VERSION_1_12_2;
import static world.thearchive.wdl.testsupport.OldPlayerRecords.DATA_VERSION_1_21_11;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.util.worldupdate.UpgradeProgress;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import world.thearchive.wdl.testsupport.OldPlayerRecords;

class OldDownloadUpgradeTest {
    private static final UUID ACCOUNT = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID MOUNT = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
    private static final String NIL_FILE = "players/data/00000000-0000-0000-0000-000000000000.dat";

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static Path writeLevel(Path saves, int version, CompoundTag player) throws IOException {
        Path world = saves.resolve("w");
        CompoundTag data = new CompoundTag();
        data.putInt("DataVersion", version);
        data.put("Player", player);
        CompoundTag root = new CompoundTag();
        root.put("Data", data);
        Files.createDirectories(world);
        NbtIo.writeCompressed(root, world.resolve("level.dat"));
        return world;
    }

    private static void upgrade(Path saves) throws IOException {
        try (LevelStorageSource.LevelStorageAccess access = LevelStorageSource.createDefault(saves)
                .createAccess("w")) {
            DataFixers.getFileFixer().fix(access, access.getUnfixedDataTag(false), new UpgradeProgress());
        }
    }

    private static CompoundTag read(Path file) throws IOException {
        return NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
    }

    private static CompoundTag levelData(Path world) throws IOException {
        return read(world.resolve("level.dat")).getCompoundOrEmpty("Data");
    }

    private static int[] stamp(Path world) throws IOException {
        return levelData(world).getIntArray("singleplayer_uuid").orElseThrow(
                () -> new AssertionError("no singleplayer_uuid"));
    }

    private static void assertHoldsInventoryAndMount(CompoundTag record, String mountId) {
        assertEquals(1, record.getListOrEmpty("Inventory").size(), record.toString());
        CompoundTag item = record.getListOrEmpty("Inventory").getCompoundOrEmpty(0);
        assertEquals("minecraft:stone", item.getStringOr("id", ""), record.toString());
        assertEquals(5, item.getIntOr("count", -1), record.toString());
        assertEquals(1, record.getListOrEmpty("EnderItems").size(), record.toString());
        CompoundTag enderItem = record.getListOrEmpty("EnderItems").getCompoundOrEmpty(0);
        assertEquals("minecraft:dirt", enderItem.getStringOr("id", ""), record.toString());
        assertEquals(3, enderItem.getIntOr("count", -1), record.toString());
        CompoundTag vehicle = record.getCompoundOrEmpty("RootVehicle");
        assertArrayEquals(UUIDUtil.uuidToIntArray(MOUNT), vehicle.getIntArray("Attach").orElse(new int[0]),
                record.toString());
        assertEquals(mountId, vehicle.getCompoundOrEmpty("Entity").getStringOr("id", ""), record.toString());
    }

    @Test
    void noUuidRecordIsWrittenToTheNilFile(@TempDir Path saves) throws IOException {
        Path world = writeLevel(saves, DATA_VERSION_1_21_11, OldPlayerRecords.modernPlayer(MOUNT));

        upgrade(saves);

        assertHoldsInventoryAndMount(read(world.resolve(NIL_FILE)), "minecraft:pig");
        assertArrayEquals(new int[4], stamp(world), "the stamp names the nil file");
        assertFalse(levelData(world).contains("Player"), "the record left level.dat");
    }

    @Test
    void uuidRecordWritesNoPlayerFile(@TempDir Path saves) throws IOException {
        CompoundTag player = OldPlayerRecords.modernPlayer(MOUNT);
        player.put("UUID", new IntArrayTag(UUIDUtil.uuidToIntArray(ACCOUNT)));
        Path world = writeLevel(saves, DATA_VERSION_1_21_11, player);

        upgrade(saves);

        assertFalse(Files.exists(world.resolve("players")), "no player file is written");
        assertArrayEquals(UUIDUtil.uuidToIntArray(ACCOUNT), stamp(world), "the stamp is the record's UUID");
        assertFalse(levelData(world).contains("Player"), "the record left level.dat");
    }

    @Test
    void longKeyUuidRecordWritesNoPlayerFile(@TempDir Path saves) throws IOException {
        CompoundTag player = OldPlayerRecords.legacyPlayer(MOUNT);
        player.putLong("UUIDMost", ACCOUNT.getMostSignificantBits());
        player.putLong("UUIDLeast", ACCOUNT.getLeastSignificantBits());
        Path world = writeLevel(saves, DATA_VERSION_1_12_2, player);

        upgrade(saves);

        assertFalse(Files.exists(world.resolve("players")), "no player file is written");
        assertArrayEquals(UUIDUtil.uuidToIntArray(ACCOUNT), stamp(world), "the stamp is the converted UUID");
    }

    @Test
    void noUuidRecordBesidePlayerDataKeepsBothFiles(@TempDir Path saves) throws IOException {
        Path world = writeLevel(saves, DATA_VERSION_1_21_11, OldPlayerRecords.modernPlayer(MOUNT));
        CompoundTag account = new CompoundTag();
        account.putInt("DataVersion", DATA_VERSION_1_21_11);
        account.putString("marker", "account");
        Files.createDirectories(world.resolve("playerdata"));
        NbtIo.writeCompressed(account, world.resolve("playerdata/" + ACCOUNT + ".dat"));

        upgrade(saves);

        assertHoldsInventoryAndMount(read(world.resolve(NIL_FILE)), "minecraft:pig");
        assertEquals("account", read(world.resolve("players/data/" + ACCOUNT + ".dat")).getStringOr("marker", ""),
                "the account's file moved beside the nil file");
        assertFalse(Files.exists(world.resolve("playerdata")), "the old folder is gone");
        assertArrayEquals(new int[4], stamp(world), "the stamp names the nil file");
    }

    @Test
    void noUuidLongKeyRecordKeepsTheMountThroughTheUpgrade(@TempDir Path saves) throws IOException {
        Path world = writeLevel(saves, DATA_VERSION_1_12_2, OldPlayerRecords.legacyPlayer(MOUNT));

        upgrade(saves);

        CompoundTag record = read(world.resolve(NIL_FILE));
        assertHoldsInventoryAndMount(record, "minecraft:donkey");
        CompoundTag vehicle = record.getCompoundOrEmpty("RootVehicle");
        assertFalse(vehicle.contains("AttachMost"), "the long pair is converted");
        assertFalse(vehicle.contains("AttachLeast"), "the long pair is converted");
        CompoundTag mount = vehicle.getCompoundOrEmpty("Entity");
        assertTrue(mount.getBooleanOr("ChestedHorse", false), "the mount still carries its chest");
        assertEquals(1, mount.getListOrEmpty("Items").size(), "the mount's chest keeps its contents: " + record);
        CompoundTag chestItem = mount.getListOrEmpty("Items").getCompoundOrEmpty(0);
        assertEquals("minecraft:stone", chestItem.getStringOr("id", ""), record.toString());
        assertEquals(7, chestItem.getIntOr("count", -1), record.toString());
        assertArrayEquals(new int[4], stamp(world), "the stamp names the nil file");
    }
}
