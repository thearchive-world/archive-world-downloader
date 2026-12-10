// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Properties;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.ItemStackHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.INBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTUtil;
import net.minecraft.util.NonNullList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.dimension.DimensionType;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import world.thearchive.wdl.adapter.impl.ContainerSinkImpl;
import world.thearchive.wdl.adapter.impl.VersionAdapterImpl;
import world.thearchive.wdl.compat.bobby.BobbyChunkFilter;
import world.thearchive.wdl.core.CoveredChunkIndex;
import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.PlayerEntityIds;
import world.thearchive.wdl.core.SavedChunkIndex;
import world.thearchive.wdl.core.SendRangeEstimator;
import world.thearchive.wdl.core.WdlConfig;
import world.thearchive.wdl.testsupport.BlockEntityFixtures;
import world.thearchive.wdl.testsupport.EntityFixtures;
import world.thearchive.wdl.testsupport.HeadlessPlatformBridge;
import world.thearchive.wdl.testsupport.ItemFixtures;
import world.thearchive.wdl.testsupport.TestRegistries;

class ItemLocationScrubTest {
    private static final String LODESTONE_POS = "LodestonePos";
    private static final String LODESTONE_DIMENSION = "LodestoneDimension";
    private static final String LODESTONE_TRACKED = "LodestoneTracked";
    private static final String BEES = "Bees";
    private static final String ENTITY_DATA = "EntityData";
    private static final String FLOWER_POS = "FlowerPos";
    private static final String BLOCK_ENTITY_TAG = "BlockEntityTag";

    private static final BlockPos LODESTONE_TARGET = new BlockPos(128, 64, -512);

    private final ContainerSink sink = new ContainerSinkImpl();

    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.bootstrap();
    }

    private static ItemStack lodestoneCompass() {
        ItemStack compass = new ItemStack(Items.COMPASS);
        NBTTagCompound tag = compass.getOrCreateTag();
        tag.put(LODESTONE_POS, NBTUtil.writeBlockPos(LODESTONE_TARGET));
        tag.putString(LODESTONE_DIMENSION, DimensionType.getKey(DimensionType.OVERWORLD).toString());
        tag.putBoolean(LODESTONE_TRACKED, true);
        return compass;
    }

    private static ItemStack shulkerHoldingLodestone() {
        ItemStack shulker = new ItemStack(Blocks.SHULKER_BOX);
        NBTTagCompound blockEntityTag = new NBTTagCompound();
        blockEntityTag.put("Items", ItemFixtures.items(lodestoneCompass()));
        shulker.getOrCreateTag().put(BLOCK_ENTITY_TAG, blockEntityTag);
        return shulker;
    }

    /**
     * No vanilla beehive exists at this band, so a plain block item stands in for the hive.
     */
    private static ItemStack beehiveWithBeeFlowerPos() {
        ItemStack hive = new ItemStack(Blocks.CHEST);
        NBTTagCompound blockEntityTag = new NBTTagCompound();
        blockEntityTag.put(FLOWER_POS, NBTUtil.writeBlockPos(new BlockPos(130, 64, -510)));
        NBTTagCompound entityData = new NBTTagCompound();
        entityData.put(FLOWER_POS, NBTUtil.writeBlockPos(new BlockPos(128, 64, -512)));
        NBTTagCompound occupant = new NBTTagCompound();
        occupant.put(ENTITY_DATA, entityData);
        NBTTagList bees = new NBTTagList();
        bees.add(occupant);
        blockEntityTag.put(BEES, bees);
        hive.getOrCreateTag().put(BLOCK_ENTITY_TAG, blockEntityTag);
        return hive;
    }

    private static boolean hiveFlowerPosPresent(ItemStack hive) {
        NBTTagCompound tag = hive.getTag();
        return tag != null && tag.get(BLOCK_ENTITY_TAG) instanceof NBTTagCompound
                && ((NBTTagCompound) tag.get(BLOCK_ENTITY_TAG)).contains(FLOWER_POS);
    }

    private static boolean beeFlowerPresent(ItemStack hive) {
        NBTTagList bees = beesOf(hive);
        return !bees.isEmpty() && bees.getCompound(0).get(ENTITY_DATA) instanceof NBTTagCompound
                && ((NBTTagCompound) bees.getCompound(0).get(ENTITY_DATA)).contains(FLOWER_POS);
    }

    private static @Nullable INBTBase lodestoneTrackerOf(ItemStack stack) {
        NBTTagCompound tag = stack.getTag();
        return tag == null ? null : tag.get(LODESTONE_TRACKED);
    }

    private static Optional<INBTBase> targetOf(ItemStack stack) {
        NBTTagCompound tag = stack.getTag();
        return tag == null ? Optional.empty() : Optional.ofNullable(tag.get(LODESTONE_POS));
    }

    private static Optional<INBTBase> targetDimensionOf(ItemStack stack) {
        NBTTagCompound tag = stack.getTag();
        return tag == null ? Optional.empty() : Optional.ofNullable(tag.get(LODESTONE_DIMENSION));
    }

    private static NBTTagList beesOf(ItemStack stack) {
        NBTTagCompound tag = stack.getTag();
        if (tag == null || !(tag.get(BLOCK_ENTITY_TAG) instanceof NBTTagCompound)) {
            return new NBTTagList();
        }
        NBTTagCompound blockEntityTag = (NBTTagCompound) tag.get(BLOCK_ENTITY_TAG);
        return blockEntityTag.getList(BEES, 10);
    }

    private static @Nullable NBTTagList containerItemsOf(ItemStack stack) {
        NBTTagCompound tag = stack.getTag();
        if (tag == null || !(tag.get(BLOCK_ENTITY_TAG) instanceof NBTTagCompound)) {
            return null;
        }
        NBTTagCompound blockEntityTag = (NBTTagCompound) tag.get(BLOCK_ENTITY_TAG);
        return blockEntityTag.getList("Items", 10);
    }

    private NBTTagCompound holderOf(ItemStack... stacks) {
        NonNullList<ItemStack> items = NonNullList.withSize(stacks.length, ItemStack.EMPTY);
        for (int i = 0; i < stacks.length; i++) {
            items.set(i, stacks[i]);
        }
        return sink.captureItems(items);
    }

    private NonNullList<ItemStack> readBack(NBTTagCompound holder, int size) {
        NonNullList<ItemStack> back = NonNullList.withSize(size, ItemStack.EMPTY);
        ItemStackHelper.loadAllItems(holder, back);
        return back;
    }

    /**
     * Entity and container capture are off so the constructor publishes no process-wide capture into the static
     * activation slots, which only {@code finish()} clears; the toggles are asserted rather than assumed, since an
     * unrecognized key falls back to a default that is on.
     */
    private static LiveCaptureSession session(Path configDirectory, boolean saveItemCoordinates) {
        Properties properties = new Properties();
        properties.setProperty("captureEntities", "false");
        properties.setProperty("captureContainers", "false");
        properties.setProperty("saveItemCoordinates", Boolean.toString(saveItemCoordinates));
        WdlConfig config = WdlConfig.parse(properties);
        assertFalse(config.captureEntities(), "the fixture must not publish an entity capture");
        assertFalse(config.captureContainers(), "the fixture must not publish an interaction capture");
        assertEquals(saveItemCoordinates, config.saveItemCoordinates(), "the fixture must set the opt-out it names");
        return new LiveCaptureSession(new VersionAdapterImpl(), new HeadlessPlatformBridge(configDirectory),
                config, null, DimensionType.OVERWORLD, DimensionType.OVERWORLD,
                new DownloadTarget("headless", null, DownloadMode.NEW), new SavedChunkIndex(),
                new CoveredChunkIndex(), new SendRangeEstimator(), false, false, BobbyChunkFilter.INACTIVE, true,
                () -> true,
                poll -> poll.player(0, 64, 0), () -> {}, null, new PlayerEntityIds());
    }

    private static void scrubAndRemapItems(LiveCaptureSession session, NBTTagCompound holder) {
        try {
            Method method = LiveCaptureSession.class
                    .getDeclaredMethod("scrubAndRemapItems", NBTTagCompound.class, Object.class);
            method.setAccessible(true);
            method.invoke(session, holder, "holder");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("could not drive scrubAndRemapItems", e);
        }
    }

    private NBTTagCompound blockEntityWithItem(ItemStack item) {
        NBTTagCompound blockEntity = BlockEntityFixtures.blockEntity("minecraft:jukebox", 0, 64, 0);
        blockEntity.put("item", ItemFixtures.itemTag(item));
        return blockEntity;
    }

    private ItemStack itemOf(NBTTagCompound blockEntity) {
        return ItemStack.read(blockEntity.getCompound("item"));
    }

    private NBTTagCompound itemNbt(ItemStack stack) {
        return stack.write(new NBTTagCompound());
    }

    private ItemStack itemFrom(INBTBase itemNbt) {
        return ItemStack.read((NBTTagCompound) itemNbt);
    }

    private NBTTagCompound entity(String id) {
        return EntityFixtures.entityTag(id);
    }

    private NBTTagCompound blockEntityWithItems(ItemStack... stacks) {
        NBTTagCompound blockEntity = BlockEntityFixtures.blockEntity("minecraft:chest", 0, 64, 0);
        blockEntity.put("Items", holderOf(stacks).getList("Items", 10));
        return blockEntity;
    }

    @Test
    void scrubBlanksTheLodestoneTargetButKeepsTheCompass() {
        NBTTagCompound holder = holderOf(lodestoneCompass(), new ItemStack(Items.DIAMOND, 3));
        NonNullList<ItemStack> before = readBack(holder, 2);
        assertTrue(targetOf(before.get(0)).isPresent(), "precondition: the fixture compass has a target");
        assertTrue(targetDimensionOf(before.get(0)).isPresent(),
                "precondition: and names the dimension that target is in");

        ItemLocationScrub.scrub(holder, "Items");

        NonNullList<ItemStack> back = readBack(holder, 2);
        assertTrue(!targetOf(back.get(0)).isPresent(), "the target is blanked");
        assertTrue(!targetDimensionOf(back.get(0)).isPresent(),
                "and so is the dimension it named, which alone still narrows the base to one world");
        assertNotNull(lodestoneTrackerOf(back.get(0)), "LodestoneTracked is kept");
        assertEquals(Items.COMPASS, back.get(0).getItem(), "still a compass");
        assertEquals(Items.DIAMOND, back.get(1).getItem(), "a non-compass item is untouched");
        assertEquals(3, back.get(1).getCount());
    }

    @Test
    void scrubItemBlanksLodestoneTargetOnOneItem() {
        NBTTagCompound item = itemNbt(lodestoneCompass());
        assertTrue(targetOf(itemFrom(item)).isPresent(), "precondition: the single item has a target");

        ItemLocationScrub.scrubItem(item);

        assertTrue(!targetOf(itemFrom(item)).isPresent(), "the single-item scrub blanks the target");
    }

    @Test
    void scrubReachesLodestonesNestedInShulker() {
        NBTTagCompound holder = holderOf(shulkerHoldingLodestone());

        ItemLocationScrub.scrub(holder, "Items");

        NonNullList<ItemStack> back = readBack(holder, 1);
        NBTTagList container = containerItemsOf(back.get(0));
        assertNotNull(container, "the shulker keeps its contents");
        ItemStack nestedInShulker = ItemStack.read(container.getCompound(0));
        assertTrue(!targetOf(nestedInShulker).isPresent(), "a compass nested in a shulker box is blanked");
    }

    @Test
    void theHolderCallSiteScrubsByDefault(@TempDir Path configDirectory) {
        NBTTagCompound holder = holderOf(lodestoneCompass());
        assertTrue(targetOf(readBack(holder, 1).get(0)).isPresent(), "precondition: the fixture compass has a target");

        scrubAndRemapItems(session(configDirectory, false), holder);

        assertTrue(!targetOf(readBack(holder, 1).get(0)).isPresent(), "the default blanks the target at the call site");
    }

    @Test
    void theHolderCallSiteKeepsTheTargetWhenTheUserOptsIn(@TempDir Path configDirectory) {
        NBTTagCompound holder = holderOf(lodestoneCompass());
        assertTrue(targetOf(readBack(holder, 1).get(0)).isPresent(), "precondition: the fixture compass has a target");

        scrubAndRemapItems(session(configDirectory, true), holder);

        assertTrue(targetOf(readBack(holder, 1).get(0)).isPresent(), "the opt-in keeps the target at the call site");
    }

    @Test
    void scrubBlockEntityBlanksLodestoneStoredUnderItem() {
        NBTTagCompound pot = blockEntityWithItem(lodestoneCompass());
        assertTrue(targetOf(itemOf(pot)).isPresent(), "precondition: the pot's compass has a target");

        ItemLocationScrub.scrubBlockEntity(pot);

        ItemStack back = itemOf(pot);
        assertTrue(!targetOf(back).isPresent(), "the target under the block entity's item key is blanked");
        assertNotNull(lodestoneTrackerOf(back), "LodestoneTracked is kept");
        assertEquals(Items.COMPASS, back.getItem(), "still a compass");
    }

    @Test
    void scrubBlockEntityBlanksLodestoneInItemsList() {
        NBTTagCompound blockEntity = blockEntityWithItems(lodestoneCompass(), new ItemStack(Items.DIAMOND, 3));

        ItemLocationScrub.scrubBlockEntity(blockEntity);

        NonNullList<ItemStack> back = readBack(blockEntity, 2);
        assertTrue(!targetOf(back.get(0)).isPresent(), "a compass in the block entity's Items list is blanked");
        assertEquals(Items.DIAMOND, back.get(1).getItem(), "a non-compass item is untouched");
        assertEquals(3, back.get(1).getCount());
    }

    @Test
    void scrubBlockEntityReachesLodestonesNestedInShulker() {
        NBTTagCompound potWithShulker = blockEntityWithItem(shulkerHoldingLodestone());
        ItemLocationScrub.scrubBlockEntity(potWithShulker);
        NBTTagList containerPot = containerItemsOf(itemOf(potWithShulker));
        assertNotNull(containerPot, "the shulker keeps its contents");
        assertTrue(!targetOf(ItemStack.read(containerPot.getCompound(0))).isPresent(),
                "a compass nested in a shulker stored as the block entity's item is blanked");
    }

    @Test
    void scrubBlockEntityLeavesNonItemBlockEntityUnchanged() {
        NBTTagCompound blockEntity = BlockEntityFixtures.blockEntityWithForeignKey("minecraft:sign", 1, 2, 3,
                "wdl_test_marker", "urn");
        NBTTagList sherds = new NBTTagList();
        NBTTagCompound sherd = new NBTTagCompound();
        sherd.putString("front", "minecraft:brick");
        sherds.add(sherd);
        blockEntity.put("sherds", sherds);

        NBTTagCompound before = blockEntity.copy();
        ItemLocationScrub.scrubBlockEntity(blockEntity);

        assertEquals(before, blockEntity, "a block entity carrying no real item round-trips unchanged");
    }

    @Test
    void scrubBlanksBeeFlowerPosButKeepsTheOccupant() {
        NBTTagCompound holder = holderOf(beehiveWithBeeFlowerPos(), new ItemStack(Items.DIAMOND, 3));
        ItemStack precondition = readBack(holder, 2).get(0);
        assertTrue(hiveFlowerPosPresent(precondition), "precondition: the fixture hive has its own flower_pos");
        assertTrue(beeFlowerPresent(precondition), "precondition: the fixture bee has a flower_pos");

        ItemLocationScrub.scrub(holder, "Items");

        NonNullList<ItemStack> back = readBack(holder, 2);
        assertFalse(hiveFlowerPosPresent(back.get(0)), "the hive's own flower_pos is blanked too");
        NBTTagList bees = beesOf(back.get(0));
        assertFalse(bees.isEmpty(), "the bees are kept");
        assertEquals(1, bees.size(), "the occupant is kept");
        assertFalse(
                bees.getCompound(0).get(ENTITY_DATA) instanceof NBTTagCompound
                        && ((NBTTagCompound) bees.getCompound(0).get(ENTITY_DATA)).contains(FLOWER_POS),
                "the bee flower_pos is blanked");
        assertEquals(Blocks.CHEST.asItem(), back.get(0).getItem(), "the carrier item is unchanged");
        assertEquals(Items.DIAMOND, back.get(1).getItem(), "an item carrying no such NBT is untouched");
    }

    @Test
    void scrubReachesBeeFlowerPosNestedInShulker() {
        ItemStack shulker = new ItemStack(Blocks.SHULKER_BOX);
        NBTTagCompound blockEntityTag = new NBTTagCompound();
        blockEntityTag.put("Items", ItemFixtures.items(beehiveWithBeeFlowerPos()));
        shulker.getOrCreateTag().put(BLOCK_ENTITY_TAG, blockEntityTag);
        NBTTagCompound holder = holderOf(shulker);

        ItemLocationScrub.scrub(holder, "Items");

        NBTTagList container = containerItemsOf(readBack(holder, 1).get(0));
        assertNotNull(container, "the shulker keeps its contents");
        assertFalse(beeFlowerPresent(ItemStack.read(container.getCompound(0))),
                "a beehive nested in a shulker box has its bee flower_pos blanked");
    }

    @Test
    void scrubOnAnEmptyBeehiveIsNoop() {
        NBTTagCompound holder = holderOf(new ItemStack(Blocks.CHEST));
        NBTTagCompound before = holder.copy();
        ItemLocationScrub.scrub(holder, "Items");
        assertEquals(before, holder, "an item carrying no location NBT round-trips unchanged");
    }

    @Test
    void scrubEntityBlanksItemFrameAndItemDisplay() {
        NBTTagCompound frame = entity("minecraft:item_frame");
        frame.put("Item", itemNbt(lodestoneCompass()));
        NBTTagCompound display = entity("minecraft:item_display");
        display.put("item", itemNbt(lodestoneCompass()));

        ItemLocationScrub.scrubEntity(frame);
        ItemLocationScrub.scrubEntity(display);

        assertTrue(!targetOf(itemFrom(frame.get("Item"))).isPresent(), "framed compass (Item) blanked");
        assertTrue(!targetOf(itemFrom(display.get("item"))).isPresent(), "item display (item) blanked");
    }

    @Test
    void scrubEntityBlanksEquipmentAndInventory() {
        NBTTagCompound zombie = entity("minecraft:zombie");
        NBTTagCompound equipment = new NBTTagCompound();
        equipment.put("mainhand", itemNbt(lodestoneCompass()));
        zombie.put("equipment", equipment);

        NBTTagCompound allay = entity("minecraft:allay");
        NBTTagList inventory = new NBTTagList();
        inventory.add(itemNbt(lodestoneCompass()));
        allay.put("Inventory", inventory);

        ItemLocationScrub.scrubEntity(zombie);
        ItemLocationScrub.scrubEntity(allay);

        assertTrue(!targetOf(itemFrom(((NBTTagCompound) zombie.get("equipment")).get("mainhand"))).isPresent(),
                "equipment slot-map item blanked");
        assertTrue(!targetOf(itemFrom(((NBTTagList) allay.get("Inventory")).get(0))).isPresent(),
                "Inventory list item blanked");
    }

    @Test
    void scrubEntityBlanksPre1215HandAndArmorItems() {
        // Mob equipment as HandItems/ArmorItems ListTags of item NBT (empty slots are {}), the shape a version without
        // the slot-map "equipment" compound writes.
        NBTTagCompound zombie = entity("minecraft:zombie");
        NBTTagList handItems = new NBTTagList();
        handItems.add(itemNbt(lodestoneCompass()));
        handItems.add(itemNbt(shulkerHoldingLodestone()));
        zombie.put("HandItems", handItems);
        NBTTagList armorItems = new NBTTagList();
        armorItems.add(new NBTTagCompound());
        armorItems.add(new NBTTagCompound());
        armorItems.add(new NBTTagCompound());
        armorItems.add(itemNbt(lodestoneCompass()));
        zombie.put("ArmorItems", armorItems);
        assertTrue(targetOf(itemFrom(handItems.get(0))).isPresent(), "precondition: the mainhand compass has a target");
        assertTrue(targetOf(itemFrom(armorItems.get(3))).isPresent(), "precondition: the armor compass has a target");

        ItemLocationScrub.scrubEntity(zombie);

        assertTrue(!targetOf(itemFrom(((NBTTagList) zombie.get("HandItems")).get(0))).isPresent(),
                "a compass in a pre-1.21.5 HandItems mainhand slot is blanked");
        NBTTagList offhandContainer = containerItemsOf(itemFrom(((NBTTagList) zombie.get("HandItems")).get(1)));
        assertNotNull(offhandContainer, "the offhand shulker keeps its contents");
        assertTrue(!targetOf(ItemStack.read(offhandContainer.getCompound(0))).isPresent(),
                "a compass nested in a shulker in a pre-1.21.5 HandItems slot is blanked");
        assertTrue(!targetOf(itemFrom(((NBTTagList) zombie.get("ArmorItems")).get(3))).isPresent(),
                "a compass in a pre-1.21.5 ArmorItems slot is blanked");
    }

    @Test
    void scrubEntityBlanksBeehiveHeldByAnEntity() {
        NBTTagCompound frame = entity("minecraft:item_frame");
        frame.put("Item", itemNbt(beehiveWithBeeFlowerPos()));

        ItemLocationScrub.scrubEntity(frame);

        ItemStack held = itemFrom(frame.get("Item"));
        assertFalse(hiveFlowerPosPresent(held), "a beehive held in an item frame has its own flower_pos blanked too");
        assertFalse(beeFlowerPresent(held), "a beehive held in an item frame has its bee flower_pos blanked");
    }

    @Test
    void scrubEntityRecursesIntoPassengers() {
        NBTTagCompound boat = entity("minecraft:boat");
        NBTTagCompound rider = entity("minecraft:zombie");
        NBTTagCompound riderEquip = new NBTTagCompound();
        riderEquip.put("mainhand", itemNbt(lodestoneCompass()));
        rider.put("equipment", riderEquip);
        NBTTagList passengers = new NBTTagList();
        passengers.add(rider);
        boat.put("Passengers", passengers);

        ItemLocationScrub.scrubEntity(boat);

        NBTTagCompound scrubbedRider = (NBTTagCompound) ((NBTTagList) boat.get("Passengers")).get(0);
        assertTrue(!targetOf(itemFrom(((NBTTagCompound) scrubbedRider.get("equipment")).get("mainhand"))).isPresent(),
                "a compass on a passenger mob's equipment is blanked");
    }

    @Test
    void scrubEntityWithoutCoordinateItemsIsNoop() {
        NBTTagCompound zombie = entity("minecraft:zombie");
        NBTTagCompound equipment = new NBTTagCompound();
        equipment.put("mainhand", itemNbt(new ItemStack(Items.DIAMOND_SWORD)));
        zombie.put("equipment", equipment);
        NBTTagCompound before = zombie.copy();

        ItemLocationScrub.scrubEntity(zombie);

        assertEquals(before, zombie, "an entity holding no coordinate item round-trips unchanged");
    }
}
