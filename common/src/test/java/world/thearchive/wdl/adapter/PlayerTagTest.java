// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import net.minecraft.init.Items;
import net.minecraft.inventory.ItemStackHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.NonNullList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.dimension.DimensionType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.impl.ContainerSinkImpl;
import world.thearchive.wdl.testsupport.EntityFixtures;
import world.thearchive.wdl.testsupport.ItemFixtures;
import world.thearchive.wdl.testsupport.TestRegistries;

class PlayerTagTest {
    private final ContainerSink sink = new ContainerSinkImpl();

    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.bootstrap();
    }

    private static NBTTagCompound playerTag() {
        NBTTagCompound tag = new NBTTagCompound();
        tag.put("Inventory", new NBTTagList());
        tag.putInt("SelectedItemSlot", 4);
        NBTTagCompound equipment = new NBTTagCompound();
        equipment.put("offhand", new NBTTagCompound());
        tag.put("equipment", equipment); // offhand and armor live here, not in Inventory, since 1.21.5
        tag.put("EnderItems", new NBTTagList());
        tag.putShort("Air", (short) 300);
        return tag;
    }

    @Test
    void stripKnobInventoryOffRemovesInventorySelectedSlotAndEquipment() {
        NBTTagCompound tag = playerTag();
        PlayerTag.applyStripKnobs(tag, false, true);
        assertFalse(tag.contains("Inventory"), "Inventory dropped");
        assertFalse(tag.contains("SelectedItemSlot"), "SelectedItemSlot dropped with it");
        assertFalse(tag.contains("equipment"), "offhand and armor dropped with the inventory they belong to");
        assertTrue(tag.contains("EnderItems"), "ender items kept when only the inventory knob is off");
        assertTrue(tag.contains("Air"), "an unrelated Entity field survives");
    }

    @Test
    void stripKnobEnderChestOffRemovesEnderItemsOnly() {
        NBTTagCompound tag = playerTag();
        PlayerTag.applyStripKnobs(tag, true, false);
        assertFalse(tag.contains("EnderItems"), "EnderItems dropped");
        assertTrue(tag.contains("Inventory"), "inventory kept when only the ender knob is off");
        assertTrue(tag.contains("SelectedItemSlot"));
        assertTrue(tag.contains("equipment"), "equipment kept");
    }

    @Test
    void stripKnobsAllOnKeepEverything() {
        NBTTagCompound tag = playerTag();
        PlayerTag.applyStripKnobs(tag, true, true);
        assertTrue(tag.contains("Inventory"));
        assertTrue(tag.contains("SelectedItemSlot"));
        assertTrue(tag.contains("equipment"));
        assertTrue(tag.contains("EnderItems"));
    }

    @Test
    void stripDeathLocationRemovesBothCoordinateFieldsAndNoToggleRestoresThem() {
        NBTTagCompound tag = playerTag();
        tag.put("LastDeathLocation", new NBTTagCompound());
        tag.put("current_explosion_impact_pos", new NBTTagList());

        PlayerTag.stripDeathLocation(tag);

        assertFalse(tag.contains("LastDeathLocation"), "LastDeathLocation is removed");
        assertFalse(tag.contains("current_explosion_impact_pos"), "current_explosion_impact_pos too");

        PlayerTag.applyStripKnobs(tag, true, true);
        assertFalse(tag.contains("LastDeathLocation"), "no config combination restores LastDeathLocation");
        assertFalse(tag.contains("current_explosion_impact_pos"), "nor current_explosion_impact_pos");
        assertTrue(tag.contains("Air"), "the strip leaves the rest of the tag intact");
    }

    @Test
    void stripRespawnPointRemovesTheFlatSpawnKeys() {
        NBTTagCompound tag = playerTag();
        tag.putInt("SpawnX", 120); // the client's copy of the server's world spawn, never a bed
        tag.putInt("SpawnY", 72);
        tag.putInt("SpawnZ", -340);
        tag.putBoolean("SpawnForced", true);

        PlayerTag.stripRespawnPoint(tag);

        assertFalse(tag.contains("SpawnX"), "the position is removed");
        assertFalse(tag.contains("SpawnY"));
        assertFalse(tag.contains("SpawnZ"));
        assertFalse(tag.contains("SpawnForced"), "the forced flag goes with the position");
        assertTrue(tag.contains("Air"), "the strip leaves the rest of the tag intact");
    }

    @Test
    void stripRespawnPointRemovesThePerDimensionSpawnList() {
        NBTTagCompound tag = playerTag();
        tag.put("Spawns", new NBTTagList());

        PlayerTag.stripRespawnPoint(tag);

        assertFalse(tag.contains("Spawns"), "the per-dimension list is removed");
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
        assertEquals(DimensionType.NETHER.getId(), tag.getInt("Dimension"));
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
        tag.putString("Dimension", "examplepack:skylands");
        assertNull(PlayerTag.dimensionOf(tag), "nor does one naming a dimension the capture never routes to");
    }

    @Test
    void setPositionWritesTheCaptureAnchorInTheShapesVanillaReadsBack() {
        // Vanilla reads Pos as three doubles and Rotation as two floats in yaw-then-pitch order, and a list of another
        // element type loads silently as zeros, so the saved player would land somewhere the capture never anchored
        // with no error anywhere.
        NBTTagCompound tag = playerTag();

        PlayerTag.setPosition(tag, new BlockPos(12, 70, -34), 90.0f, -15.0f);

        NBTTagList pos = tag.getList("Pos", 6);
        assertEquals(3, pos.size(), "the anchor is written as three doubles");
        assertEquals(12.0, pos.getDouble(0));
        assertEquals(70.0, pos.getDouble(1));
        assertEquals(-34.0, pos.getDouble(2));
        NBTTagList rotation = tag.getList("Rotation", 5);
        assertEquals(2, rotation.size(), "the rotation is written as two floats");
        assertEquals(90.0f, rotation.getFloat(0), "yaw first");
        assertEquals(-15.0f, rotation.getFloat(1), "then pitch");
    }

    @Test
    void setEnderItemsRemapsTheCapturedItemsListIntoEnderItems() {
        NBTTagCompound tag = playerTag(); // EnderItems starts as the empty list writeWithoutTypeId wrote
        NonNullList<ItemStack> ender = NonNullList.withSize(27, ItemStack.EMPTY);
        ender.set(5, new ItemStack(Items.ENDER_PEARL, 9));
        NBTTagCompound holder = sink.captureItems(ender);

        PlayerTag.setEnderItems(tag, holder);

        assertTrue(tag.get("EnderItems") instanceof NBTTagList, "EnderItems is now the captured list");
        NBTTagCompound probe = new NBTTagCompound();
        probe.put("Items", tag.getList("EnderItems", 10));
        NonNullList<ItemStack> back = NonNullList.withSize(27, ItemStack.EMPTY);
        ItemStackHelper.loadAllItems(probe, back);
        assertEquals(Items.ENDER_PEARL, back.get(5).getItem(), "the captured ender item lands at its EnderItems slot");
        assertEquals(9, back.get(5).getCount());
    }

    @Test
    void setRootVehicleWritesTheVanillaAttachAndEntityShape() {
        NBTTagCompound tag = playerTag();
        UUID directVehicle = UUID.fromString("0fedcba9-8765-4321-fedc-ba9876543210");
        NBTTagCompound vehicleTag = EntityFixtures.entityTag("minecraft:chest_boat");

        PlayerTag.setRootVehicle(tag, directVehicle, vehicleTag);

        NBTTagCompound rootVehicle = tag.getCompound("RootVehicle");
        assertEquals(directVehicle,
                rootVehicle.getUniqueId("Attach"),
                "Attach is the direct vehicle UUID in the pre-1.16 AttachMost/AttachLeast form EntityPlayerMP reads");
        assertEquals("minecraft:chest_boat", rootVehicle.getCompound("Entity").getString("id"),
                "the vehicle NBT nests under Entity, the shape loadAndSpawnParentVehicle spawns from");
        assertTrue(tag.contains("Air"), "the rest of the player tag is untouched");
    }

    private static NBTTagCompound priorPlayerWithRootVehicle() {
        NBTTagCompound prior = new NBTTagCompound();
        NBTTagCompound rootVehicle = new NBTTagCompound();
        rootVehicle.put("Entity", EntityFixtures.entityTag("minecraft:chest_boat"));
        prior.put("RootVehicle", rootVehicle);
        return prior;
    }

    @Test
    void restorePriorMountContentsIgnoresAnUnseatedResume() {
        NBTTagCompound prior = priorPlayerWithRootVehicle();
        NBTTagCompound fresh = playerTag();

        boolean restored = PlayerTag.restorePriorMountContents(prior, fresh);

        assertFalse(restored,
                "an un-seated resume restores nothing: a dismounted mount is a normal world entity, not player-state");
        assertFalse(fresh.contains("RootVehicle"),
                "the Player slot is left without a mount, so no same-UUID collision");
    }

    @Test
    void restorePriorMountContentsNeedsBothEntityCompounds() {
        NBTTagCompound prior = priorPlayerWithRootVehicle();
        NBTTagCompound fresh = playerTag();
        fresh.put("RootVehicle", new NBTTagCompound());

        boolean restored = PlayerTag.restorePriorMountContents(prior, fresh);

        assertFalse(restored, "with no fresh Entity compound there is nothing to match or fold into");
        assertFalse(fresh.getCompound("RootVehicle").contains("Entity"),
                "nothing is grafted onto the entity-less RootVehicle");
    }

    @Test
    void restorePriorMountContentsYieldsToTheFreshMount() {
        NBTTagCompound prior = priorPlayerWithRootVehicle();
        NBTTagCompound fresh = playerTag();
        NBTTagCompound freshEntity = EntityFixtures.entityTag("minecraft:oak_boat");
        PlayerTag.setRootVehicle(fresh, UUID.fromString("11111111-2222-3333-4444-555555555555"), freshEntity);

        boolean carried = PlayerTag.restorePriorMountContents(prior, fresh);

        assertFalse(carried, "the fresh mount is authoritative, nothing carries back");
        assertEquals("minecraft:oak_boat",
                fresh.getCompound("RootVehicle").getCompound("Entity").getString("id"),
                "the fresh mount wins");
    }

    @Test
    void restorePriorMountContentsCarriesNothingWhenThePriorHasNone() {
        NBTTagCompound prior = new NBTTagCompound();
        NBTTagCompound fresh = playerTag();

        assertFalse(PlayerTag.restorePriorMountContents(prior, fresh), "no prior mount, nothing to carry");
        assertFalse(fresh.contains("RootVehicle"));
    }

    private static NBTTagCompound mountRootVehicle(UUID mountUuid, NBTTagList items) {
        NBTTagCompound rootVehicle = new NBTTagCompound();
        NBTTagCompound entity = EntityFixtures.entity("minecraft:chest_boat", mountUuid);
        entity.put("Items", items);
        rootVehicle.put("Entity", entity);
        return rootVehicle;
    }

    private static NBTTagCompound playerSeatedIn(NBTTagCompound rootVehicle) {
        NBTTagCompound player = playerTag();
        player.put("RootVehicle", rootVehicle);
        return player;
    }

    private static NBTTagList mountItems(NBTTagCompound player) {
        return player.getCompound("RootVehicle").getCompound("Entity").getList("Items", 10);
    }

    @Test
    void restorePriorMountContentsWhenResumingSeatedInTheSameMount() {
        UUID mount = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        NBTTagCompound prior = playerSeatedIn(
                mountRootVehicle(mount, itemList("minecraft:diamond", "minecraft:gold_ingot")));
        // seated, container not reopened
        NBTTagCompound fresh = playerSeatedIn(mountRootVehicle(mount, new NBTTagList()));

        boolean carried = PlayerTag.restorePriorMountContents(prior, fresh);

        assertTrue(carried, "the prior download's contents restore onto the same seated mount");
        assertEquals(2, mountItems(fresh).size(), "the empty seated capture is refilled from the prior download");
        assertEquals(mount, fresh.getCompound("RootVehicle").getCompound("Entity").getUniqueId("UUID"),
                "the fresh mount identity is untouched");
    }

    @Test
    void restorePriorMountContentsYieldsToTheReopenedSeatedMount() {
        UUID mount = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        NBTTagCompound prior = playerSeatedIn(
                mountRootVehicle(mount, itemList("minecraft:diamond", "minecraft:gold_ingot")));
        NBTTagCompound fresh = playerSeatedIn(
                mountRootVehicle(mount, itemList("minecraft:emerald")));

        boolean carried = PlayerTag.restorePriorMountContents(prior, fresh);

        assertFalse(carried, "a reopened seated mount is authoritative, nothing restores");
        assertEquals(1, mountItems(fresh).size(), "the freshly captured contents win");
    }

    @Test
    void restorePriorMountContentsNeverGraftsAcrossTheMountSwitch() {
        NBTTagCompound prior = playerSeatedIn(mountRootVehicle(
                UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"), itemList("minecraft:diamond")));
        NBTTagCompound fresh = playerSeatedIn(mountRootVehicle(
                UUID.fromString("11111111-2222-3333-4444-555555555555"), new NBTTagList()));

        boolean carried = PlayerTag.restorePriorMountContents(prior, fresh);

        assertFalse(carried, "a cross-resume mount switch never grafts one mount's contents onto another");
        assertTrue(mountItems(fresh).isEmpty(), "the different fresh mount is left empty");
    }

    @Test
    void restorePriorMountContentsRestoresNothingWhenThePriorMountHeldNothing() {
        UUID mount = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        NBTTagCompound prior = playerSeatedIn(mountRootVehicle(mount, new NBTTagList()));
        NBTTagCompound fresh = playerSeatedIn(mountRootVehicle(mount, new NBTTagList()));

        assertFalse(PlayerTag.restorePriorMountContents(prior, fresh), "an empty prior mount is not a recovery");
        assertTrue(mountItems(fresh).isEmpty(), "the fresh seated mount stays empty");
    }

    /**
     * The same mount {@link #mountRootVehicle} builds, nested under a carrier that pushed itself under it. The record
     * vanilla stores is the tree from its root, so a mount in that state is not the root of its own record and the two
     * fixtures differ in nothing else.
     */
    private static NBTTagCompound nestedMountRootVehicle(UUID carrierUuid, UUID mountUuid, NBTTagList items) {
        NBTTagCompound rootVehicle = new NBTTagCompound();
        NBTTagCompound mount = mountRootVehicle(mountUuid, items).getCompound("Entity");
        rootVehicle.put("Entity",
                EntityFixtures.entityCarrying(EntityFixtures.entity("minecraft:minecart", carrierUuid), mount));
        return rootVehicle;
    }

    private static NBTTagList nestedMountItems(NBTTagCompound player) {
        return player.getCompound("RootVehicle").getCompound("Entity")
                .getList("Passengers", 10).getCompound(0).getList("Items", 10);
    }

    @Test
    void restorePriorMountContentsCarriesOntoTheSameMountNestedUnderTheFreshRoot() {
        UUID mount = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        NBTTagCompound prior = playerSeatedIn(
                mountRootVehicle(mount, itemList("minecraft:diamond", "minecraft:gold_ingot")));
        NBTTagCompound fresh = playerSeatedIn(nestedMountRootVehicle(
                UUID.fromString("6b1d5f2c-9a30-4e11-b8c7-5d0e3a71f402"), mount, new NBTTagList()));

        boolean carried = PlayerTag.restorePriorMountContents(prior, fresh);

        assertTrue(carried, "the same mount is the same mount whether or not something has pushed itself under it");
        assertEquals(2, nestedMountItems(fresh).size(),
                "so the prior download's loot restores onto the node that owns it, not onto the fresh root");
    }

    @Test
    void restorePriorMountContentsNeverGraftsWhenNoNodeMatchesAnywhereInTheTree() {
        NBTTagCompound prior = playerSeatedIn(nestedMountRootVehicle(
                UUID.fromString("6b1d5f2c-9a30-4e11-b8c7-5d0e3a71f402"),
                UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"), itemList("minecraft:diamond")));
        NBTTagCompound fresh = playerSeatedIn(nestedMountRootVehicle(
                UUID.fromString("22222222-3333-4444-5555-666666666666"),
                UUID.fromString("11111111-2222-3333-4444-555555555555"), new NBTTagList()));

        boolean carried = PlayerTag.restorePriorMountContents(prior, fresh);

        assertFalse(carried, "a genuine mount switch matches no node on either side, so nothing grafts");
        assertTrue(nestedMountItems(fresh).isEmpty(), "the different fresh mount is left empty");
    }

    private static NBTTagList itemList(String... ids) {
        return ItemFixtures.items(ids);
    }

    private static NBTTagCompound priorPlayer(NBTTagList enderItems) {
        NBTTagCompound player = new NBTTagCompound();
        player.put("EnderItems", enderItems);
        return player;
    }

    @Test
    void aPriorEnderChestCarriesForwardWhenTheFreshOneIsEmpty() {
        NBTTagCompound prior = priorPlayer(itemList("minecraft:diamond", "minecraft:gold_ingot"));
        NBTTagCompound fresh = playerTag(); // EnderItems is the empty list writeWithoutTypeId wrote (not re-opened)

        boolean carried = PlayerTag.carryForwardEnderItems(prior, fresh);

        assertTrue(carried, "the prior ender chest carried forward on the resume");
        assertEquals(2, fresh.getList("EnderItems", 10).size(), "the prior contents survive the resume");
    }

    @Test
    void aFreshEnderChestIsKeptOverThePrior() {
        NBTTagCompound prior = priorPlayer(itemList("minecraft:dirt"));
        NBTTagCompound fresh = priorPlayer(itemList("minecraft:diamond", "minecraft:emerald"));

        boolean carried = PlayerTag.carryForwardEnderItems(prior, fresh);

        assertFalse(carried, "the re-captured ender chest is authoritative, nothing carried back");
        assertEquals(2, fresh.getList("EnderItems", 10).size(), "the fresh contents win");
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
