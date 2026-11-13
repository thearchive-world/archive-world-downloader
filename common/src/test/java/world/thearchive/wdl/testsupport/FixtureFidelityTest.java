// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.testsupport;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

class FixtureFidelityTest {
    private static final UUID VEHICLE = new UUID(0x1111_1111_1111_1111L, 0x2222_2222_2222_2222L);
    private static final String OMITTED_ITEMS = "Items: the producer writes";

    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.frozen();
    }

    private static CompoundTag handBuiltEntry(String itemId, boolean withSlot, boolean withCount) {
        CompoundTag entry = new CompoundTag();
        if (withSlot) {
            entry.putByte("Slot", (byte) 1);
        }
        entry.putString("id", itemId);
        if (withCount) {
            // Vanilla's own ItemStack#save writes "Count" as a byte; a count under any other key or shape means the
            // deliberately-omitted key below stops being the fixture's only divergence.
            entry.putByte("Count", (byte) 1);
        }
        return entry;
    }

    private static CompoundTag holderOf(CompoundTag... entries) {
        ListTag items = new ListTag();
        for (CompoundTag entry : entries) {
            items.add(entry);
        }
        CompoundTag holder = new CompoundTag();
        holder.put("Items", items);
        return holder;
    }

    private static String reject(Executable subject) {
        AssertionError error = assertThrows(AssertionError.class, subject);
        String message = error.getMessage();
        assertTrue(message != null && message.startsWith("Fixture fidelity:"),
                "the rejection must name itself as a fidelity failure, not read as an unrelated crash: " + message);
        return message;
    }

    @Test
    void anItemEntryWithoutSlotIsRejected() {
        String message = reject(() -> FixtureFidelity
                .assertItemsHolderShape(holderOf(handBuiltEntry("minecraft:diamond", false, true))));
        assertTrue(message.contains("Slot"), "the divergence must name the omitted key: " + message);
    }

    @Test
    void twoItemEntriesWithoutSlotCollapseOntoOneAndAreRejected() {
        String message = reject(() -> FixtureFidelity.assertItemsHolderShape(
                holderOf(handBuiltEntry("minecraft:diamond", false, true),
                        handBuiltEntry("minecraft:emerald", false, true))));
        assertTrue(message.contains("element(s)"), "the divergence must name the lost entry: " + message);
    }

    @Test
    void anItemEntryWithoutCountIsRejected() {
        // Unlike a missing Slot (which still round-trips as a valid entry at slot 0, so the divergence names
        // "Slot" directly), a missing Count decodes to 0 via ItemStack.of, which ItemStack#isEmpty treats as
        // empty; ContainerHelper.saveAllItems then skips it entirely, so the producer's list comes back one
        // element short rather than missing a single named key.
        String message = reject(() -> FixtureFidelity
                .assertItemsHolderShape(holderOf(handBuiltEntry("minecraft:diamond", true, false))));
        assertTrue(message.contains("element(s)"), "the divergence must name the lost entry: " + message);
    }

    @Test
    void aProducerBuiltItemsHolderIsAccepted() {
        assertDoesNotThrow(() -> FixtureFidelity
                .assertItemsHolderShape(ItemFixtures.itemsHolder("minecraft:diamond", "minecraft:emerald")));
    }

    @Test
    void aBlockEntityTagCarryingOnlyItsMetadataIsRejected() {
        CompoundTag handBuilt = new CompoundTag();
        handBuilt.putString("id", "minecraft:furnace");
        handBuilt.putInt("x", 10);
        handBuilt.putInt("y", 70);
        handBuilt.putInt("z", 20);

        String message = reject(() -> FixtureFidelity.assertBlockEntityShape(handBuilt));
        assertTrue(message.contains(OMITTED_ITEMS),
                "an absent Items on a container that is not a chest must be named as a divergence: " + message);
    }

    @Test
    void aChestSavedWithoutItsItemListIsAccepted() {
        for (String chestId : FixtureFidelity.chestIds()) {
            assertDoesNotThrow(() -> FixtureFidelity
                    .assertBlockEntityShape(BlockEntityFixtures.seenEmptyChest(chestId, 10, 70, 20)), chestId);
        }
    }

    @Test
    void anotherContainerWithoutItsItemListIsStillRejected() {
        CompoundTag furnace = BlockEntityFixtures.blockEntity("minecraft:furnace", 10, 70, 20);
        furnace.remove("Items");

        String message = reject(() -> FixtureFidelity.assertBlockEntityShape(furnace));
        assertTrue(message.contains(OMITTED_ITEMS), "the divergence must name the omitted key: " + message);
    }

    @Test
    void aBlockEntityTagMissingAnAlwaysWrittenStateKeyIsRejected() {
        CompoundTag brewingStand = BlockEntityFixtures.blockEntity("minecraft:brewing_stand", 6, 64, 6);
        brewingStand.remove("BrewTime");

        String message = reject(() -> FixtureFidelity.assertBlockEntityShape(brewingStand));
        assertTrue(message.contains("BrewTime"), "the divergence must name the omitted key: " + message);
    }

    @Test
    void aBlockEntityTagCarryingAnInventedKeyIsRejected() {
        CompoundTag jukebox = BlockEntityFixtures.blockEntity("minecraft:jukebox", 1, 64, 1);
        jukebox.putString("wdlProbeField", "keep-me");

        String message = reject(() -> FixtureFidelity.assertBlockEntityShape(jukebox));
        assertTrue(message.contains("wdlProbeField"), "the divergence must name the invented key: " + message);
    }

    @Test
    void aProducerBuiltBlockEntityIsAccepted() {
        assertDoesNotThrow(() -> FixtureFidelity
                .assertBlockEntityShape(BlockEntityFixtures.blockEntity("minecraft:chest", 10, 70, 20)));
        assertDoesNotThrow(() -> FixtureFidelity
                .assertBlockEntityShape(BlockEntityFixtures.namedBlockEntity("minecraft:chest", 1, 2, 3, "named")));
    }

    @Test
    void aChestWithoutItsItemListLoadsInVanillaAsAnEmptyChest() {
        try (LogCapture loaderLog = LogCapture.attach(BlockEntity.class.getName())) {
            for (String chestId : FixtureFidelity.chestIds()) {
                BlockEntity fresh = FixtureFidelity.newBlockEntity(chestId, 10, 70, 20);
                BlockEntity loaded = BlockEntity.loadStatic(fresh.getBlockPos(), fresh.getBlockState(),
                        BlockEntityFixtures.seenEmptyChest(chestId, 10, 70, 20));

                ChestBlockEntity chest = assertInstanceOf(ChestBlockEntity.class, loaded,
                        "vanilla must load a " + chestId + " saved without its Items as a chest");
                assertEquals(fresh.getType(), chest.getType(), "the load must keep the chest's own type");
                for (int slot = 0; slot < chest.getContainerSize(); slot++) {
                    assertTrue(chest.getItem(slot).isEmpty(), chestId + " slot " + slot + " must load empty");
                }
                assertEquals(0, loaderLog.count(), () -> "vanilla's loader logged while loading the " + chestId
                        + " saved without its Items: " + loaderLog.rendered(0));
            }

            String hostId = FixtureFidelity.chestIds().get(0);
            BlockEntity host = FixtureFidelity.newBlockEntity(hostId, 10, 70, 20);
            CompoundTag unregistered = BlockEntityFixtures.seenEmptyChest(hostId, 10, 70, 20);
            unregistered.putString("id", "wdl_test:unregistered");
            BlockEntity.loadStatic(host.getBlockPos(), host.getBlockState(), unregistered);
            assertTrue(loaderLog.count() > 0, "the capture must see the loader's log for an unregistered type");
        }
    }

    @Test
    void theChunkChokePointRejectsHandBuiltBlockEntities() {
        CompoundTag handBuilt = new CompoundTag();
        handBuilt.putString("id", "minecraft:furnace");
        handBuilt.putInt("x", 1);
        handBuilt.putInt("y", 64);
        handBuilt.putInt("z", 1);

        reject(() -> BlockEntityFixtures.chunkTagWith(handBuilt));
    }

    @Test
    void theEntityChokePointRejectsHandBuiltItemsHolders() {
        CompoundTag vehicle = new CompoundTag();
        vehicle.putString("id", "minecraft:chest_minecart");
        vehicle.put("Items",
                holderOf(handBuiltEntry("minecraft:diamond", false, true)).getList("Items", Tag.TAG_COMPOUND));

        reject(() -> EntityFixtures.entityChunkTagWith(vehicle));
    }

    @Test
    void theChunkChokePointStampsTheKeyThatOnlyTheChunkLayerWrites() {
        CompoundTag chunkTag = BlockEntityFixtures
                .chunkTagWith(BlockEntityFixtures.blockEntity("minecraft:chest", 1, 64, 1));
        CompoundTag blockEntity = BlockEntityFixtures.findByPos(chunkTag, 1, 64, 1);
        assertEquals(false,
                blockEntity.contains(FixtureFidelity.KEEP_PACKED) ? blockEntity.getBoolean(FixtureFidelity.KEEP_PACKED)
                        : true);
    }

    @Test
    void aProducerBuiltContainerVehicleIsAccepted() {
        assertDoesNotThrow(() -> EntityFixtures.entityChunkTagWith(
                EntityFixtures.containerVehicle("minecraft:chest_minecart", VEHICLE, "minecraft:diamond")));
    }
}
