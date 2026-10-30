// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import net.minecraft.entity.passive.HorseType;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagDouble;
import net.minecraft.nbt.NBTTagFloat;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.DimensionType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.impl.ContainerSinkImpl;
import world.thearchive.wdl.adapter.impl.ItemListNbt;
import world.thearchive.wdl.testsupport.EntityFixtures;
import world.thearchive.wdl.testsupport.ItemFixtures;
import world.thearchive.wdl.testsupport.TestRegistries;

class PlayerTagTest {
    private static final int CHEST_SLOT_START = 2;

    private final ContainerSink sink = new ContainerSinkImpl();

    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.bootstrap();
    }

    private static NBTTagCompound playerTag() {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setTag("Inventory", new NBTTagList());
        tag.setInteger("SelectedItemSlot", 4);
        tag.setTag("EnderItems", new NBTTagList());
        tag.setShort("Air", (short) 300);
        return tag;
    }

    @Test
    void stripKnobInventoryOffRemovesInventoryAndSelectedSlot() {
        NBTTagCompound tag = playerTag();
        PlayerTag.applyStripKnobs(tag, false, true);
        assertFalse(tag.hasKey("Inventory"), "Inventory dropped, which at this band carries armor and offhand too");
        assertFalse(tag.hasKey("SelectedItemSlot"), "SelectedItemSlot dropped with it");
        assertTrue(tag.hasKey("EnderItems"), "ender items kept when only the inventory knob is off");
        assertTrue(tag.hasKey("Air"), "an unrelated Entity field survives");
    }

    @Test
    void stripKnobEnderChestOffRemovesEnderItemsOnly() {
        NBTTagCompound tag = playerTag();
        PlayerTag.applyStripKnobs(tag, true, false);
        assertFalse(tag.hasKey("EnderItems"), "EnderItems dropped");
        assertTrue(tag.hasKey("Inventory"), "inventory kept when only the ender knob is off");
        assertTrue(tag.hasKey("SelectedItemSlot"));
    }

    @Test
    void stripKnobsAllOnKeepEverything() {
        NBTTagCompound tag = playerTag();
        PlayerTag.applyStripKnobs(tag, true, true);
        assertTrue(tag.hasKey("Inventory"));
        assertTrue(tag.hasKey("SelectedItemSlot"));
        assertTrue(tag.hasKey("EnderItems"));
    }

    @Test
    void stripDeathLocationIsNoOpAtThisBand() {
        NBTTagCompound tag = playerTag();

        PlayerTag.stripDeathLocation(tag);

        assertFalse(tag.hasKey("LastDeathLocation"));
        assertFalse(tag.hasKey("current_explosion_impact_pos"));
        assertTrue(tag.hasKey("Air"), "the strip leaves the rest of the tag intact");
    }

    @Test
    void stripDeathLocationRemovesBothKeysWhenTheyArePresent() {
        // Neither key is ever present in a player tag at this band, so the no-op case passes just as well with both
        // removeTag calls deleted. Planting them pins what the strip promises rather than what the band contains.
        NBTTagCompound tag = playerTag();
        tag.setTag("LastDeathLocation", new NBTTagCompound());
        tag.setTag("current_explosion_impact_pos", new NBTTagList());

        PlayerTag.stripDeathLocation(tag);

        assertFalse(tag.hasKey("LastDeathLocation"));
        assertFalse(tag.hasKey("current_explosion_impact_pos"));
        assertTrue(tag.hasKey("Air"), "the strip removes only the two location keys");
    }

    @Test
    void stripRespawnPointRemovesTheFlatSpawnKeys() {
        NBTTagCompound tag = playerTag();
        tag.setInteger("SpawnX", 120); // the client's copy of the server's world spawn, never a bed
        tag.setInteger("SpawnY", 72);
        tag.setInteger("SpawnZ", -340);
        tag.setBoolean("SpawnForced", true);

        PlayerTag.stripRespawnPoint(tag);

        assertFalse(tag.hasKey("SpawnX"), "the position is removed");
        assertFalse(tag.hasKey("SpawnY"));
        assertFalse(tag.hasKey("SpawnZ"));
        assertFalse(tag.hasKey("SpawnForced"), "the forced flag goes with the position");
        assertTrue(tag.hasKey("Air"), "the strip leaves the rest of the tag intact");
    }

    @Test
    void stripRespawnPointRemovesThePerDimensionSpawnList() {
        NBTTagCompound tag = playerTag();
        tag.setTag("Spawns", new NBTTagList());

        PlayerTag.stripRespawnPoint(tag);

        assertFalse(tag.hasKey("Spawns"), "the per-dimension list is removed");
    }

    @Test
    void stripRespawnPointOnTagWithoutSpawnKeysChangesNothing() {
        NBTTagCompound tag = playerTag();
        NBTTagCompound before = tag.copy();

        PlayerTag.stripRespawnPoint(tag);

        assertEquals(before, tag, "no spawn keys, nothing removed");
    }

    @Test
    void setDimensionWritesCanonicalVanillaIdForCanonicalKey() {
        NBTTagCompound tag = playerTag();
        PlayerTag.setDimension(tag, DimensionType.NETHER);
        assertEquals(DimensionType.NETHER.getId(), tag.getInteger("Dimension"));
    }

    @Test
    void dimensionOfReadsBackWhatSetDimensionWrote() {
        NBTTagCompound tag = playerTag();
        PlayerTag.setDimension(tag, DimensionType.NETHER);
        assertEquals(DimensionType.NETHER, PlayerTag.dimensionOf(tag));
    }

    @Test
    void dimensionOfRefusesAnyDimensionThisCaptureNeverWrote() {
        // A resume reads this off a prior level.dat, so a tag from anywhere else must not resolve to a folder
        // by accident: the overworld is what an unroutable id would collapse onto if this fell back.
        NBTTagCompound tag = playerTag();
        assertNull(PlayerTag.dimensionOf(tag), "a player tag with no Dimension key names no dimension");
        tag.setInteger("Dimension", 99);
        assertNull(PlayerTag.dimensionOf(tag), "nor does one naming a dimension the capture never routes to");
    }

    @Test
    void setPositionWritesTheCaptureAnchorInTheShapesVanillaReadsBack() {
        // Vanilla reads Pos as three doubles and Rotation as two floats in yaw-then-pitch order, and a list of another
        // element type loads silently as zeros, so the saved player would land somewhere the capture never anchored
        // with no error anywhere.
        NBTTagCompound tag = playerTag();

        PlayerTag.setPosition(tag, new BlockPos(12, 70, -34), 90.0f, -15.0f);

        NBTTagList pos = tag.getTagList("Pos", 6);
        assertEquals(3, pos.tagCount(), "the anchor is written as three doubles");
        assertEquals(12.0, pos.getDoubleAt(0));
        assertEquals(70.0, pos.getDoubleAt(1));
        assertEquals(-34.0, pos.getDoubleAt(2));
        NBTTagList rotation = tag.getTagList("Rotation", 5);
        assertEquals(2, rotation.tagCount(), "the rotation is written as two floats");
        assertEquals(90.0f, rotation.getFloatAt(0), "yaw first");
        assertEquals(-15.0f, rotation.getFloatAt(1), "then pitch");
    }

    @Test
    void setEnderItemsRemapsTheCapturedItemsListIntoEnderItems() {
        NBTTagCompound tag = playerTag(); // EnderItems starts as the empty list writeToNBT wrote
        ItemStack[] ender = new ItemStack[27];
        ender[5] = new ItemStack(Items.ENDER_PEARL, 9);
        NBTTagCompound holder = sink.captureItems(ender);

        PlayerTag.setEnderItems(tag, holder);

        assertTrue(tag.getTag("EnderItems") instanceof NBTTagList, "EnderItems is now the captured list");
        NBTTagCompound probe = new NBTTagCompound();
        probe.setTag("Items", tag.getTagList("EnderItems", 10));
        ItemStack[] back = new ItemStack[27];
        ItemListNbt.loadAllItems(probe, back);
        assertEquals(Items.ENDER_PEARL, back[5].getItem(), "the captured ender item lands at its EnderItems slot");
        assertEquals(9, back[5].stackSize);
    }

    @Test
    void setRootVehicleWritesTheVanillaAttachAndEntityShape() {
        NBTTagCompound tag = playerTag();
        UUID directVehicle = UUID.fromString("0fedcba9-8765-4321-fedc-ba9876543210");
        NBTTagCompound vehicleTag = EntityFixtures.entityTag("EntityHorse");

        PlayerTag.setRootVehicle(tag, directVehicle, vehicleTag);

        NBTTagCompound rootVehicle = tag.getCompoundTag("RootVehicle");
        assertEquals(directVehicle,
                rootVehicle.getUniqueId("Attach"),
                "Attach is the direct vehicle UUID the pre-1.16 AttachMost/AttachLeast form serializes");
        assertEquals("EntityHorse", rootVehicle.getCompoundTag("Entity").getString("id"),
                "the vehicle NBT nests under Entity, the shape loadAndSpawnParentVehicle spawns from");
        assertTrue(tag.hasKey("Air"), "the rest of the player tag is untouched");
    }

    private static NBTTagCompound priorPlayerWithRootVehicle() {
        NBTTagCompound prior = new NBTTagCompound();
        NBTTagCompound rootVehicle = new NBTTagCompound();
        rootVehicle.setTag("Entity", EntityFixtures.entityTag("EntityHorse"));
        prior.setTag("RootVehicle", rootVehicle);
        return prior;
    }

    @Test
    void restorePriorMountContentsIgnoresAnUnseatedResume() {
        NBTTagCompound prior = priorPlayerWithRootVehicle();
        NBTTagCompound fresh = playerTag();

        boolean restored = PlayerTag.restorePriorMountContents(prior, fresh);

        assertFalse(restored,
                "an un-seated resume restores nothing: a dismounted mount is a normal world entity, not player-state");
        assertFalse(fresh.hasKey("RootVehicle"), "the Player slot is left without a mount, so no same-UUID collision");
    }

    @Test
    void restorePriorMountContentsNeedsBothEntityCompounds() {
        NBTTagCompound prior = priorPlayerWithRootVehicle();
        NBTTagCompound fresh = playerTag();
        fresh.setTag("RootVehicle", new NBTTagCompound());

        boolean restored = PlayerTag.restorePriorMountContents(prior, fresh);

        assertFalse(restored, "with no fresh Entity compound there is nothing to match or fold into");
        assertFalse(fresh.getCompoundTag("RootVehicle").hasKey("Entity"),
                "nothing is grafted onto the entity-less RootVehicle");
    }

    @Test
    void restorePriorMountContentsYieldsToTheFreshMount() {
        NBTTagCompound prior = priorPlayerWithRootVehicle();
        NBTTagCompound fresh = playerTag();
        NBTTagCompound freshEntity = EntityFixtures.entityTag("Boat");
        PlayerTag.setRootVehicle(fresh, UUID.fromString("11111111-2222-3333-4444-555555555555"), freshEntity);

        boolean carried = PlayerTag.restorePriorMountContents(prior, fresh);

        assertFalse(carried, "the fresh mount is authoritative, nothing carries back");
        assertEquals("Boat",
                fresh.getCompoundTag("RootVehicle").getCompoundTag("Entity").getString("id"),
                "the fresh mount wins");
    }

    @Test
    void restorePriorMountContentsCarriesNothingWhenThePriorHasNone() {
        NBTTagCompound prior = new NBTTagCompound();
        NBTTagCompound fresh = playerTag();

        assertFalse(PlayerTag.restorePriorMountContents(prior, fresh), "no prior mount, nothing to carry");
        assertFalse(fresh.hasKey("RootVehicle"));
    }

    /**
     * {@code EntityHorse} is the one id the whole horse family shares and {@code Type} tells a donkey from a horse,
     * {@code Items} is read only where {@code ChestedHorse} is set, and the chest's stacks sit at slots from two, past
     * the saddle and armor slots.
     */
    private static NBTTagCompound mountRootVehicle(UUID mountUuid, String... itemIds) {
        NBTTagCompound rootVehicle = new NBTTagCompound();
        NBTTagCompound entity = EntityFixtures.entity("EntityHorse", mountUuid);
        entity.setInteger("Type", HorseType.DONKEY.getOrdinal());
        entity.setBoolean("ChestedHorse", true);
        int[] slots = new int[itemIds.length];
        for (int i = 0; i < slots.length; i++) {
            slots[i] = CHEST_SLOT_START + i;
        }
        entity.setTag("Items", ItemFixtures.itemsAtSlots(slots, itemIds));
        rootVehicle.setTag("Entity", entity);
        return rootVehicle;
    }

    private static NBTTagCompound playerSeatedIn(NBTTagCompound rootVehicle) {
        NBTTagCompound player = playerTag();
        player.setTag("RootVehicle", rootVehicle);
        return player;
    }

    private static NBTTagList mountItems(NBTTagCompound player) {
        return player.getCompoundTag("RootVehicle").getCompoundTag("Entity").getTagList("Items", 10);
    }

    @Test
    void restorePriorMountContentsWhenResumingSeatedInTheSameMount() {
        UUID mount = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        NBTTagCompound prior = playerSeatedIn(mountRootVehicle(mount, "minecraft:diamond", "minecraft:gold_ingot"));
        NBTTagCompound fresh = playerSeatedIn(mountRootVehicle(mount)); // seated, mount not reopened

        boolean carried = PlayerTag.restorePriorMountContents(prior, fresh);

        assertTrue(carried, "the prior download's contents restore onto the same seated mount");
        assertEquals(2, mountItems(fresh).tagCount(), "the empty seated capture is refilled from the prior download");
        assertEquals(mount, fresh.getCompoundTag("RootVehicle").getCompoundTag("Entity").getUniqueId("UUID"),
                "the fresh mount identity is untouched");
    }

    @Test
    void restorePriorMountContentsYieldsToTheReopenedSeatedMount() {
        UUID mount = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        NBTTagCompound prior = playerSeatedIn(mountRootVehicle(mount, "minecraft:diamond", "minecraft:gold_ingot"));
        NBTTagCompound fresh = playerSeatedIn(mountRootVehicle(mount, "minecraft:emerald"));

        boolean carried = PlayerTag.restorePriorMountContents(prior, fresh);

        assertFalse(carried, "a reopened seated mount is authoritative, nothing restores");
        assertEquals(1, mountItems(fresh).tagCount(), "the freshly captured contents win");
    }

    @Test
    void restorePriorMountContentsNeverGraftsAcrossTheMountSwitch() {
        NBTTagCompound prior = playerSeatedIn(mountRootVehicle(
                UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"), "minecraft:diamond"));
        NBTTagCompound fresh = playerSeatedIn(mountRootVehicle(
                UUID.fromString("11111111-2222-3333-4444-555555555555")));

        boolean carried = PlayerTag.restorePriorMountContents(prior, fresh);

        assertFalse(carried, "a cross-resume mount switch never grafts one mount's contents onto another");
        assertTrue(mountItems(fresh).hasNoTags(), "the different fresh mount is left empty");
    }

    @Test
    void restorePriorMountContentsRestoresNothingWhenThePriorMountHeldNothing() {
        UUID mount = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        NBTTagCompound prior = playerSeatedIn(mountRootVehicle(mount));
        NBTTagCompound fresh = playerSeatedIn(mountRootVehicle(mount));

        assertFalse(PlayerTag.restorePriorMountContents(prior, fresh), "an empty prior mount is not a recovery");
        assertTrue(mountItems(fresh).hasNoTags(), "the fresh seated mount stays empty");
    }

    /**
     * The same mount {@link #mountRootVehicle} builds, nested under a carrier that pushed itself under it. The record
     * vanilla stores is the tree from its root, so a mount in that state is not the root of its own record and the two
     * fixtures differ in nothing else.
     */
    private static NBTTagCompound nestedMountRootVehicle(UUID carrierUuid, UUID mountUuid, String... itemIds) {
        NBTTagCompound rootVehicle = new NBTTagCompound();
        NBTTagCompound mount = mountRootVehicle(mountUuid, itemIds).getCompoundTag("Entity");
        rootVehicle.setTag("Entity",
                EntityFixtures.entityCarrying(EntityFixtures.entity("MinecartRideable", carrierUuid), mount));
        return rootVehicle;
    }

    private static NBTTagList nestedMountItems(NBTTagCompound player) {
        return player.getCompoundTag("RootVehicle").getCompoundTag("Entity")
                .getTagList("Passengers", 10).getCompoundTagAt(0).getTagList("Items", 10);
    }

    @Test
    void restorePriorMountContentsCarriesOntoTheSameMountNestedUnderTheFreshRoot() {
        UUID mount = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        NBTTagCompound prior = playerSeatedIn(mountRootVehicle(mount, "minecraft:diamond", "minecraft:gold_ingot"));
        NBTTagCompound fresh = playerSeatedIn(nestedMountRootVehicle(
                UUID.fromString("6b1d5f2c-9a30-4e11-b8c7-5d0e3a71f402"), mount));

        boolean carried = PlayerTag.restorePriorMountContents(prior, fresh);

        assertTrue(carried, "the same mount is the same mount whether or not something has pushed itself under it");
        assertEquals(2, nestedMountItems(fresh).tagCount(),
                "so the prior download's loot restores onto the node that owns it, not onto the fresh root");
    }

    @Test
    void restorePriorMountContentsNeverGraftsWhenNoNodeMatchesAnywhereInTheTree() {
        NBTTagCompound prior = playerSeatedIn(nestedMountRootVehicle(
                UUID.fromString("6b1d5f2c-9a30-4e11-b8c7-5d0e3a71f402"),
                UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"), "minecraft:diamond"));
        NBTTagCompound fresh = playerSeatedIn(nestedMountRootVehicle(
                UUID.fromString("22222222-3333-4444-5555-666666666666"),
                UUID.fromString("11111111-2222-3333-4444-555555555555")));

        boolean carried = PlayerTag.restorePriorMountContents(prior, fresh);

        assertFalse(carried, "a genuine mount switch matches no node on either side, so nothing grafts");
        assertTrue(nestedMountItems(fresh).hasNoTags(), "the different fresh mount is left empty");
    }

    private static NBTTagList itemList(String... ids) {
        return ItemFixtures.items(ids);
    }

    private static NBTTagCompound priorPlayer(NBTTagList enderItems) {
        NBTTagCompound player = new NBTTagCompound();
        player.setTag("EnderItems", enderItems);
        return player;
    }

    @Test
    void theSalvagedMountRecordIsBuiltOnTheEarlierRecordAndCarriesTheDataVersion() {
        NBTTagCompound prior = playerTag();
        prior.setTag("Inventory", ItemFixtures.items("minecraft:diamond"));
        prior.setTag("EnderItems", ItemFixtures.items("minecraft:emerald"));

        NBTTagCompound salvaged = PlayerTag.salvagedMount(prior, PlayerTag.PLAYER_DATA_VERSION, DimensionType.OVERWORLD,
                new BlockPos(0, 64, 0), 0.0F, 0.0F, UUID.randomUUID(), EntityFixtures.entityTag("MinecartRideable"));

        assertEquals(prior.getTag("Inventory"), salvaged.getTag("Inventory"), "the earlier inventory is kept");
        assertEquals(prior.getTag("EnderItems"), salvaged.getTag("EnderItems"), "and the earlier ender chest");
        assertTrue(salvaged.hasKey("RootVehicle"), "with the mount ridden now");
        assertFalse(prior.hasKey("RootVehicle"), "the earlier record itself is left untouched");
        assertEquals(PlayerTag.PLAYER_DATA_VERSION, salvaged.getInteger("DataVersion"),
                "a whole record carries this version's data version, so the salvaged one does too");
    }

    @Test
    void theSalvagedMountRecordOverwritesTheEarlierRecordsPlace() {
        NBTTagCompound prior = playerTag();
        PlayerTag.setDimension(prior, DimensionType.NETHER);
        PlayerTag.setPosition(prior, new BlockPos(-200, 40, 310), 180.0F, 30.0F);
        NBTTagList position = new NBTTagList();
        position.appendTag(new NBTTagDouble(12.0D));
        position.appendTag(new NBTTagDouble(70.0D));
        position.appendTag(new NBTTagDouble(-34.0D));
        NBTTagList rotation = new NBTTagList();
        rotation.appendTag(new NBTTagFloat(90.0F));
        rotation.appendTag(new NBTTagFloat(-15.0F));

        NBTTagCompound salvaged = PlayerTag.salvagedMount(prior, PlayerTag.PLAYER_DATA_VERSION, DimensionType.THE_END,
                new BlockPos(12, 70, -34), 90.0F, -15.0F, UUID.randomUUID(),
                EntityFixtures.entityTag("MinecartRideable"));

        assertEquals(DimensionType.THE_END, PlayerTag.dimensionOf(salvaged),
                "the record is in this capture's dimension, not the earlier record's");
        assertEquals(position, salvaged.getTag("Pos"), "at the position it was handed");
        assertEquals(rotation, salvaged.getTag("Rotation"), "with the yaw and pitch it was handed");
    }

    @Test
    void aPriorEnderChestCarriesForwardWhenTheFreshOneIsEmpty() {
        NBTTagCompound prior = priorPlayer(itemList("minecraft:diamond", "minecraft:gold_ingot"));
        NBTTagCompound fresh = playerTag(); // EnderItems is the empty list writeToNBT wrote (not re-opened)

        boolean carried = PlayerTag.carryForwardEnderItems(prior, fresh);

        assertTrue(carried, "the prior ender chest carried forward on the resume");
        assertEquals(2, fresh.getTagList("EnderItems", 10).tagCount(), "the prior contents survive the resume");
    }

    @Test
    void aFreshEnderChestIsKeptOverThePrior() {
        NBTTagCompound prior = priorPlayer(itemList("minecraft:dirt"));
        NBTTagCompound fresh = priorPlayer(itemList("minecraft:diamond", "minecraft:emerald"));

        boolean carried = PlayerTag.carryForwardEnderItems(prior, fresh);

        assertFalse(carried, "the re-captured ender chest is authoritative, nothing carried back");
        assertEquals(2, fresh.getTagList("EnderItems", 10).tagCount(), "the fresh contents win");
    }

    @Test
    void anEmptyPriorEnderChestCarriesNothing() {
        NBTTagCompound prior = priorPlayer(new NBTTagList());
        NBTTagCompound fresh = playerTag();

        assertFalse(PlayerTag.carryForwardEnderItems(prior, fresh), "an empty prior is not a recovery");
    }

    @Test
    void aPriorWithNoEnderItemsKeyCarriesNothing() {
        NBTTagCompound prior = new NBTTagCompound();
        NBTTagCompound fresh = playerTag();

        assertFalse(PlayerTag.carryForwardEnderItems(prior, fresh));
    }
}
