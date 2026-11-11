// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.parrot.Parrot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.storage.TagValueInput;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.impl.ContainerSinkImpl;
import world.thearchive.wdl.testsupport.EntityFixtures;
import world.thearchive.wdl.testsupport.HeadlessLevel;
import world.thearchive.wdl.testsupport.ItemFixtures;
import world.thearchive.wdl.testsupport.TestRegistries;

class PlayerTagTest {
    private static final UUID SALVAGED_PLAYER = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static RegistryAccess registries;
    private final ContainerSink sink = new ContainerSinkImpl();

    @BeforeAll
    static void bootstrapVanilla() {
        registries = TestRegistries.frozen();
    }

    private static CompoundTag playerTag() {
        CompoundTag tag = new CompoundTag();
        tag.put("Inventory", new ListTag());
        tag.putInt("SelectedItemSlot", 4);
        CompoundTag equipment = new CompoundTag();
        equipment.put("offhand", new CompoundTag());
        tag.put("equipment", equipment); // offhand and armor live here, not in Inventory, since 1.21.5
        tag.put("EnderItems", new ListTag());
        tag.putShort("Air", (short) 300);
        return tag;
    }

    @Test
    void stripKnobInventoryOffRemovesInventorySelectedSlotAndEquipment() {
        CompoundTag tag = playerTag();
        PlayerTag.applyStripKnobs(tag, false, true);
        assertFalse(tag.contains("Inventory"), "Inventory dropped");
        assertFalse(tag.contains("SelectedItemSlot"), "SelectedItemSlot dropped with it");
        assertFalse(tag.contains("equipment"), "offhand and armor dropped with the inventory they belong to");
        assertTrue(tag.contains("EnderItems"), "ender items kept when only the inventory knob is off");
        assertTrue(tag.contains("Air"), "an unrelated Entity field survives");
    }

    @Test
    void stripKnobEnderChestOffRemovesEnderItemsOnly() {
        CompoundTag tag = playerTag();
        PlayerTag.applyStripKnobs(tag, true, false);
        assertFalse(tag.contains("EnderItems"), "EnderItems dropped");
        assertTrue(tag.contains("Inventory"), "inventory kept when only the ender knob is off");
        assertTrue(tag.contains("SelectedItemSlot"));
        assertTrue(tag.contains("equipment"), "equipment kept with the inventory it belongs to");
    }

    @Test
    void stripKnobsAllOnKeepEverything() {
        CompoundTag tag = playerTag();
        PlayerTag.applyStripKnobs(tag, true, true);
        assertTrue(tag.contains("Inventory"));
        assertTrue(tag.contains("SelectedItemSlot"));
        assertTrue(tag.contains("equipment"));
        assertTrue(tag.contains("EnderItems"));
    }

    @Test
    void stripDeathLocationRemovesBothCoordinateFieldsAndNoToggleRestoresThem() {
        CompoundTag tag = playerTag();
        tag.put("LastDeathLocation", new CompoundTag());
        tag.put("current_explosion_impact_pos", new ListTag());

        PlayerTag.stripDeathLocation(tag);

        assertFalse(tag.contains("LastDeathLocation"), "the last death location is removed");
        assertFalse(tag.contains("current_explosion_impact_pos"), "the explosion-impact coordinate too");

        PlayerTag.applyStripKnobs(tag, true, true);
        assertFalse(tag.contains("LastDeathLocation"), "no config combination restores the death location");
        assertFalse(tag.contains("current_explosion_impact_pos"), "nor the explosion-impact coordinate");
        assertTrue(tag.contains("Air"), "the strip leaves the rest of the tag intact");
    }

    @Test
    void stripRespawnPointRemovesTheFlatSpawnKeys() {
        CompoundTag tag = playerTag();
        tag.putInt("SpawnX", 120);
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
        CompoundTag tag = playerTag();
        tag.put("Spawns", new ListTag());

        PlayerTag.stripRespawnPoint(tag);

        assertFalse(tag.contains("Spawns"), "the per-dimension list is removed");
    }

    @Test
    void stripRespawnPointOnTagWithoutSpawnKeysChangesNothing() {
        CompoundTag tag = playerTag();
        CompoundTag before = tag.copy();

        PlayerTag.stripRespawnPoint(tag);

        assertEquals(before, tag, "no spawn keys, nothing removed");
    }

    @Test
    void setDimensionWritesCanonicalVanillaIdForCanonicalKey() {
        CompoundTag tag = playerTag();
        PlayerTag.setDimension(tag, VanillaDimensions.forType(BuiltinDimensionTypes.NETHER));
        assertEquals("minecraft:the_nether", tag.getStringOr("Dimension", ""));
    }

    @Test
    void setDimensionWritesGivenIdVerbatim() {
        CompoundTag tag = playerTag();
        ResourceKey<Level> datapackDimension = ResourceKey.create(Registries.DIMENSION,
                Identifier.fromNamespaceAndPath("examplepack", "skylands"));
        PlayerTag.setDimension(tag, datapackDimension);
        assertEquals("examplepack:skylands", tag.getStringOr("Dimension", ""),
                "setDimension writes the id it is handed verbatim; the by-type canonicalization is VanillaDimensions");
    }

    @Test
    void dimensionOfReadsBackWhatSetDimensionWrote() {
        CompoundTag tag = playerTag();
        PlayerTag.setDimension(tag, VanillaDimensions.forType(BuiltinDimensionTypes.NETHER));
        assertEquals(Level.NETHER, PlayerTag.dimensionOf(tag));
    }

    @Test
    void dimensionOfRefusesAnyDimensionThisCaptureNeverWrote() {
        // A resume reads this off a prior download's player tag, so a tag from anywhere else must not resolve to a
        // folder by accident: the overworld is what an unroutable id would collapse onto if this fell back.
        CompoundTag tag = playerTag();
        assertNull(PlayerTag.dimensionOf(tag), "a player tag with no Dimension key names no dimension");
        ResourceKey<Level> datapackDimension = ResourceKey.create(Registries.DIMENSION,
                Identifier.fromNamespaceAndPath("examplepack", "skylands"));
        PlayerTag.setDimension(tag, datapackDimension);
        assertNull(PlayerTag.dimensionOf(tag), "nor does one naming a dimension the capture never routes to");
    }

    @Test
    void setEnderItemsRemapsTheCapturedItemsListIntoEnderItems() {
        CompoundTag tag = playerTag(); // EnderItems starts as the empty list saveWithoutId wrote
        NonNullList<ItemStack> ender = NonNullList.withSize(27, ItemStack.EMPTY);
        ender.set(5, new ItemStack(Items.ENDER_PEARL, 9));
        CompoundTag holder = sink.captureItems(ender, registries);

        PlayerTag.setEnderItems(tag, holder);

        assertTrue(tag.get("EnderItems") instanceof ListTag, "EnderItems is now the captured list");
        CompoundTag probe = new CompoundTag();
        probe.put("Items", tag.getListOrEmpty("EnderItems"));
        NonNullList<ItemStack> back = NonNullList.withSize(27, ItemStack.EMPTY);
        ContainerHelper.loadAllItems(TagValueInput.create(ProblemReporter.DISCARDING, registries, probe), back);
        assertEquals(Items.ENDER_PEARL, back.get(5).getItem(), "the captured ender item lands at its EnderItems slot");
        assertEquals(9, back.get(5).getCount());
    }

    @Test
    void setRootVehicleWritesTheVanillaAttachAndEntityShape() {
        CompoundTag tag = playerTag();
        UUID directVehicle = UUID.fromString("0fedcba9-8765-4321-fedc-ba9876543210");
        CompoundTag vehicleTag = EntityFixtures.entityTag("minecraft:chest_boat");

        PlayerTag.setRootVehicle(tag, directVehicle, vehicleTag);

        CompoundTag rootVehicle = tag.getCompoundOrEmpty("RootVehicle");
        assertEquals(directVehicle, rootVehicle.read("Attach", UUIDUtil.CODEC).orElse(null),
                "Attach is the direct vehicle UUID in the UUIDUtil.CODEC four-int form ServerPlayer reads");
        assertEquals("minecraft:chest_boat", rootVehicle.getCompoundOrEmpty("Entity").getStringOr("id", ""),
                "the vehicle NBT nests under Entity, the shape loadAndSpawnParentVehicle spawns from");
        assertTrue(tag.contains("Air"), "the rest of the player tag is untouched");
    }

    private static CompoundTag priorPlayerWithRootVehicle() {
        CompoundTag prior = new CompoundTag();
        CompoundTag rootVehicle = new CompoundTag();
        rootVehicle.put("Entity", EntityFixtures.entityTag("minecraft:chest_boat"));
        prior.put("RootVehicle", rootVehicle);
        return prior;
    }

    @Test
    void restorePriorMountContentsIgnoresAnUnseatedResume() {
        CompoundTag prior = priorPlayerWithRootVehicle();
        CompoundTag fresh = playerTag();

        boolean restored = PlayerTag.restorePriorMountContents(prior, fresh);

        assertFalse(restored,
                "an un-seated resume restores nothing: a dismounted mount is a normal world entity, not player-state");
        assertFalse(fresh.contains("RootVehicle"),
                "the player record is left without a mount, so no same-UUID collision");
    }

    @Test
    void restorePriorMountContentsNeedsBothEntityCompounds() {
        CompoundTag prior = priorPlayerWithRootVehicle();
        CompoundTag fresh = playerTag();
        fresh.put("RootVehicle", new CompoundTag());

        boolean restored = PlayerTag.restorePriorMountContents(prior, fresh);

        assertFalse(restored, "with no fresh Entity compound there is nothing to match or fold into");
        assertFalse(fresh.getCompoundOrEmpty("RootVehicle").contains("Entity"),
                "nothing is grafted onto the entity-less RootVehicle");
    }

    @Test
    void restorePriorMountContentsYieldsToTheFreshMount() {
        CompoundTag prior = priorPlayerWithRootVehicle();
        CompoundTag fresh = playerTag();
        CompoundTag freshEntity = EntityFixtures.entityTag("minecraft:oak_boat");
        PlayerTag.setRootVehicle(fresh, UUID.fromString("11111111-2222-3333-4444-555555555555"), freshEntity);

        boolean carried = PlayerTag.restorePriorMountContents(prior, fresh);

        assertFalse(carried, "the fresh mount is authoritative, nothing carries back");
        assertEquals("minecraft:oak_boat",
                fresh.getCompoundOrEmpty("RootVehicle").getCompoundOrEmpty("Entity").getStringOr("id", ""),
                "the fresh mount wins");
    }

    @Test
    void restorePriorMountContentsCarriesNothingWhenThePriorHasNone() {
        CompoundTag prior = new CompoundTag();
        CompoundTag fresh = playerTag();

        assertFalse(PlayerTag.restorePriorMountContents(prior, fresh), "no prior mount, nothing to carry");
        assertFalse(fresh.contains("RootVehicle"));
    }

    private static CompoundTag mountRootVehicle(UUID mountUuid, ListTag items) {
        CompoundTag rootVehicle = new CompoundTag();
        CompoundTag entity = EntityFixtures.entity("minecraft:chest_boat", mountUuid);
        entity.put("Items", items);
        rootVehicle.put("Entity", entity);
        return rootVehicle;
    }

    private static CompoundTag playerSeatedIn(CompoundTag rootVehicle) {
        CompoundTag player = playerTag();
        player.put("RootVehicle", rootVehicle);
        return player;
    }

    private static ListTag mountItems(CompoundTag player) {
        return player.getCompoundOrEmpty("RootVehicle").getCompoundOrEmpty("Entity").getListOrEmpty("Items");
    }

    @Test
    void restorePriorMountContentsWhenResumingSeatedInTheSameMount() {
        UUID mount = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        CompoundTag prior = playerSeatedIn(
                mountRootVehicle(mount, itemList("minecraft:diamond", "minecraft:gold_ingot")));
        CompoundTag fresh = playerSeatedIn(mountRootVehicle(mount, new ListTag())); // seated, container not reopened

        boolean carried = PlayerTag.restorePriorMountContents(prior, fresh);

        assertTrue(carried, "the prior download's contents restore onto the same seated mount");
        assertEquals(2, mountItems(fresh).size(), "the empty seated capture is refilled from the prior download");
        assertEquals(mount, fresh.getCompoundOrEmpty("RootVehicle").getCompoundOrEmpty("Entity")
                .read("UUID", UUIDUtil.CODEC).orElse(null), "the fresh mount identity is untouched");
    }

    @Test
    void restorePriorMountContentsYieldsToTheReopenedSeatedMount() {
        UUID mount = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        CompoundTag prior = playerSeatedIn(
                mountRootVehicle(mount, itemList("minecraft:diamond", "minecraft:gold_ingot")));
        CompoundTag fresh = playerSeatedIn(
                mountRootVehicle(mount, itemList("minecraft:emerald")));

        boolean carried = PlayerTag.restorePriorMountContents(prior, fresh);

        assertFalse(carried, "a reopened seated mount is authoritative, nothing restores");
        assertEquals(1, mountItems(fresh).size(), "the freshly captured contents win");
    }

    @Test
    void restorePriorMountContentsNeverGraftsAcrossTheMountSwitch() {
        CompoundTag prior = playerSeatedIn(mountRootVehicle(
                UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"), itemList("minecraft:diamond")));
        CompoundTag fresh = playerSeatedIn(mountRootVehicle(
                UUID.fromString("11111111-2222-3333-4444-555555555555"), new ListTag()));

        boolean carried = PlayerTag.restorePriorMountContents(prior, fresh);

        assertFalse(carried, "a cross-resume mount switch never grafts one mount's contents onto another");
        assertTrue(mountItems(fresh).isEmpty(), "the different fresh mount is left empty");
    }

    @Test
    void restorePriorMountContentsRestoresNothingWhenThePriorMountHeldNothing() {
        UUID mount = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        CompoundTag prior = playerSeatedIn(mountRootVehicle(mount, new ListTag()));
        CompoundTag fresh = playerSeatedIn(mountRootVehicle(mount, new ListTag()));

        assertFalse(PlayerTag.restorePriorMountContents(prior, fresh), "an empty prior mount is not a recovery");
        assertTrue(mountItems(fresh).isEmpty(), "the fresh seated mount stays empty");
    }

    /**
     * The same mount {@link #mountRootVehicle} builds, nested under a carrier that pushed itself under it. The record
     * vanilla stores is the tree from its root, so a mount in that state is not the root of its own record and the two
     * fixtures differ in nothing else.
     */
    private static CompoundTag nestedMountRootVehicle(UUID carrierUuid, UUID mountUuid, ListTag items) {
        CompoundTag rootVehicle = new CompoundTag();
        CompoundTag mount = mountRootVehicle(mountUuid, items).getCompoundOrEmpty("Entity");
        rootVehicle.put("Entity",
                EntityFixtures.entityCarrying(EntityFixtures.entity("minecraft:minecart", carrierUuid), mount));
        return rootVehicle;
    }

    private static ListTag nestedMountItems(CompoundTag player) {
        return player.getCompoundOrEmpty("RootVehicle").getCompoundOrEmpty("Entity")
                .getListOrEmpty("Passengers").getCompoundOrEmpty(0).getListOrEmpty("Items");
    }

    @Test
    void restorePriorMountContentsCarriesOntoTheSameMountNestedUnderTheFreshRoot() {
        UUID mount = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        CompoundTag prior = playerSeatedIn(
                mountRootVehicle(mount, itemList("minecraft:diamond", "minecraft:gold_ingot")));
        CompoundTag fresh = playerSeatedIn(nestedMountRootVehicle(
                UUID.fromString("6b1d5f2c-9a30-4e11-b8c7-5d0e3a71f402"), mount, new ListTag()));

        boolean carried = PlayerTag.restorePriorMountContents(prior, fresh);

        assertTrue(carried, "the same mount is the same mount whether or not something has pushed itself under it");
        assertEquals(2, nestedMountItems(fresh).size(),
                "so the prior download's loot restores onto the node that owns it, not onto the fresh root");
    }

    @Test
    void restorePriorMountContentsNeverGraftsWhenNoNodeMatchesAnywhereInTheTree() {
        CompoundTag prior = playerSeatedIn(nestedMountRootVehicle(
                UUID.fromString("6b1d5f2c-9a30-4e11-b8c7-5d0e3a71f402"),
                UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"), itemList("minecraft:diamond")));
        CompoundTag fresh = playerSeatedIn(nestedMountRootVehicle(
                UUID.fromString("22222222-3333-4444-5555-666666666666"),
                UUID.fromString("11111111-2222-3333-4444-555555555555"), new ListTag()));

        boolean carried = PlayerTag.restorePriorMountContents(prior, fresh);

        assertFalse(carried, "a genuine mount switch matches no node on either side, so nothing grafts");
        assertTrue(nestedMountItems(fresh).isEmpty(), "the different fresh mount is left empty");
    }

    private static ListTag itemList(String... ids) {
        return ItemFixtures.items(ids);
    }

    private static CompoundTag priorPlayer(ListTag enderItems) {
        CompoundTag player = new CompoundTag();
        player.put("EnderItems", enderItems);
        return player;
    }

    @Test
    void theSalvagedMountRecordIsBuiltOnTheEarlierRecord() {
        UUID mount = UUID.fromString("0fedcba9-8765-4321-fedc-ba9876543210");
        CompoundTag prior = playerTag();
        prior.put("Inventory", ItemFixtures.items("minecraft:diamond"));
        prior.put("EnderItems", ItemFixtures.items("minecraft:emerald"));

        CompoundTag salvaged = PlayerTag.salvagedMount(prior, SALVAGED_PLAYER, Level.OVERWORLD, BlockPos.ZERO, 0.0F,
                0.0F, mount, EntityFixtures.entityTag("minecraft:minecart"));

        assertEquals(prior.get("Inventory"), salvaged.get("Inventory"), "the earlier inventory is kept");
        assertEquals(prior.get("EnderItems"), salvaged.get("EnderItems"), "and the earlier ender chest");
        assertEquals(mount, salvaged.getCompoundOrEmpty("RootVehicle").read("Attach", UUIDUtil.CODEC).orElse(null),
                "with the mount ridden now");
        assertFalse(prior.contains("RootVehicle"), "the earlier record itself is left untouched");
    }

    @Test
    void theSalvagedMountRecordCarriesThisVersionsDataVersion() {
        CompoundTag current = new CompoundTag();
        NbtUtils.addCurrentDataVersion(current);
        CompoundTag prior = playerTag();
        prior.putInt("DataVersion", 100);

        CompoundTag first = PlayerTag.salvagedMount(null, SALVAGED_PLAYER, Level.OVERWORLD, BlockPos.ZERO, 0.0F, 0.0F,
                UUID.randomUUID(), EntityFixtures.entityTag("minecraft:minecart"));
        CompoundTag resumed = PlayerTag.salvagedMount(prior, SALVAGED_PLAYER, Level.OVERWORLD, BlockPos.ZERO, 0.0F,
                0.0F, UUID.randomUUID(), EntityFixtures.entityTag("minecraft:minecart"));

        assertEquals(current.getIntOr("DataVersion", -1), first.getIntOr("DataVersion", -2),
                "a whole record carries this version's data version, so the salvaged one does too");
        assertEquals(current.getIntOr("DataVersion", -1), resumed.getIntOr("DataVersion", -2),
                "even when built on an earlier record that names another");
    }

    @Test
    void theSalvagedMountRecordOverwritesTheEarlierRecordsPlace() {
        CompoundTag prior = playerTag();
        PlayerTag.setDimension(prior, Level.NETHER);
        PlayerTag.setPosition(prior, new BlockPos(-200, 40, 310), 180.0F, 30.0F);
        ListTag position = new ListTag();
        position.add(DoubleTag.valueOf(12.0D));
        position.add(DoubleTag.valueOf(70.0D));
        position.add(DoubleTag.valueOf(-34.0D));
        ListTag rotation = new ListTag();
        rotation.add(FloatTag.valueOf(90.0F));
        rotation.add(FloatTag.valueOf(-15.0F));

        CompoundTag salvaged = PlayerTag.salvagedMount(prior, SALVAGED_PLAYER, Level.END, new BlockPos(12, 70, -34),
                90.0F, -15.0F, UUID.randomUUID(), EntityFixtures.entityTag("minecraft:minecart"));

        assertEquals(Level.END, PlayerTag.dimensionOf(salvaged),
                "the record is in this capture's dimension, not the earlier record's");
        assertEquals(position, salvaged.get("Pos"), "at the position it was handed");
        assertEquals(rotation, salvaged.get("Rotation"), "with the yaw and pitch it was handed");
    }

    @Test
    void aPriorEnderChestCarriesForwardWhenTheFreshOneIsEmpty() {
        CompoundTag prior = priorPlayer(itemList("minecraft:diamond", "minecraft:gold_ingot"));
        CompoundTag fresh = playerTag(); // EnderItems is the empty list saveWithoutId wrote (not re-opened)

        boolean carried = PlayerTag.carryForwardEnderItems(prior, fresh);

        assertTrue(carried, "the prior ender chest carried forward on the resume");
        assertEquals(2, fresh.getListOrEmpty("EnderItems").size(), "the prior contents survive the resume");
    }

    @Test
    void aFreshEnderChestIsKeptOverThePrior() {
        CompoundTag prior = priorPlayer(itemList("minecraft:dirt"));
        CompoundTag fresh = priorPlayer(itemList("minecraft:diamond", "minecraft:emerald"));

        boolean carried = PlayerTag.carryForwardEnderItems(prior, fresh);

        assertFalse(carried, "the re-captured ender chest is authoritative, nothing carried back");
        assertEquals(2, fresh.getListOrEmpty("EnderItems").size(), "the fresh contents win");
    }

    @Test
    void anEmptyPriorEnderChestCarriesNothing() {
        CompoundTag prior = priorPlayer(new ListTag());
        CompoundTag fresh = playerTag();

        assertFalse(PlayerTag.carryForwardEnderItems(prior, fresh), "an empty prior is not a recovery");
    }

    @Test
    void aPriorWithNoEnderItemsKeyCarriesNothing() {
        CompoundTag prior = new CompoundTag();
        CompoundTag fresh = playerTag();

        assertFalse(PlayerTag.carryForwardEnderItems(prior, fresh));
    }

    private static final UUID SHOULDER_OWNER = UUID.fromString("0f4d2a6b-8c13-4e97-a5b0-3d7e9c1f6a42");

    @Test
    void aStandInCarriesIdVariantAndOwner() {
        CompoundTag standIn = PlayerTag.shoulderStandIn("minecraft:parrot", 1, SHOULDER_OWNER);

        assertEquals("minecraft:parrot", standIn.getStringOr("id", ""));
        assertEquals(Optional.of(1), standIn.getInt("Variant"));
        assertArrayEquals(UUIDUtil.uuidToIntArray(SHOULDER_OWNER), standIn.getIntArray("Owner").orElseThrow(),
                "an owner is what makes the loaded parrot tame");
        assertFalse(standIn.contains("UUID"), "the parrot takes a fresh identity when it hops off");
        assertFalse(standIn.contains("Pos"), "and vanilla places it beside the player");
    }

    @Test
    void setShoulderWritesTheSidesKey() {
        CompoundTag raw = new CompoundTag();
        CompoundTag left = PlayerTag.shoulderStandIn("minecraft:parrot", 1, SHOULDER_OWNER);
        CompoundTag right = PlayerTag.shoulderStandIn("minecraft:parrot", 2, SHOULDER_OWNER);

        PlayerTag.setShoulder(raw, ShoulderWatch.Side.LEFT, left);
        assertSame(left, raw.get("ShoulderEntityLeft"));
        assertFalse(raw.contains("ShoulderEntityRight"));

        PlayerTag.setShoulder(raw, ShoulderWatch.Side.RIGHT, right);
        assertSame(right, raw.get("ShoulderEntityRight"));
        assertSame(left, raw.get("ShoulderEntityLeft"), "each side has its own key");
    }

    @Test
    void aStandInLoadsTameAndOwned() {
        CompoundTag standIn = PlayerTag.shoulderStandIn(EntityType.getKey(EntityTypes.PARROT).toString(), 1,
                SHOULDER_OWNER);

        assertEquals(Optional.of(EntityTypes.PARROT),
                EntityType.by(TagValueInput.create(ProblemReporter.DISCARDING, registries, standIn)),
                "vanilla's shoulder release creates the entity by this id");
        Parrot parrot = new Parrot(EntityTypes.PARROT, HeadlessLevel.get());
        parrot.load(TagValueInput.create(ProblemReporter.DISCARDING, registries, standIn));
        assertTrue(parrot.isTame(), "so it follows and sits for the player after it hops off");
        assertEquals(Parrot.Variant.BLUE, parrot.getVariant());
        EntityReference<?> owner = parrot.getOwnerReference();
        assertNotNull(owner);
        assertEquals(SHOULDER_OWNER, owner.getUUID());
    }
}
