// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.NonNullList;
import net.minecraft.village.MerchantRecipe;
import net.minecraft.village.MerchantRecipeList;
import net.minecraft.world.dimension.DimensionType;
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
import world.thearchive.wdl.testsupport.EntityFixtures;
import world.thearchive.wdl.testsupport.HeadlessPlatformBridge;
import world.thearchive.wdl.testsupport.TestRegistries;

/**
 * A mount that something pushed itself under is written as a passenger of that carrier, since the record vanilla stores
 * is the whole tree from its root, so the entity whose chest the player opened is a nested node. A fold that asks its
 * question about the root misses it.
 */
class RiddenMountContentsFoldTest {
    private final ContainerSink sink = new ContainerSinkImpl();

    private static final UUID CARRIER = UUID.fromString("6b1d5f2c-9a30-4e11-b8c7-5d0e3a71f402");
    private static final UUID MOUNT = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");

    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.bootstrap();
    }

    @Test
    void theOpenedContentsLandOnTheNestedMountThatOwnsThem(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        stashEntityContainer(session, MOUNT, capturedItems(new ItemStack(Items.DIAMOND, 5)));

        NBTTagCompound folded = session.foldRidingVehicleContents(mountUnderCarrier());

        assertEquals(1, items(passengerOf(folded)).size(),
                "the mule whose chest the player opened carries what the open captured, nested or not");
        assertFalse(folded.contains("Items"), "and the minecart it was pushed under carries no contents of its own");
    }

    @Test
    void anUnnestedMountFoldsExactlyAsItAlwaysHas(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        stashEntityContainer(session, MOUNT, capturedItems(new ItemStack(Items.DIAMOND, 5)));

        NBTTagCompound folded = session.foldRidingVehicleContents(EntityFixtures.entity("minecraft:mule", MOUNT));

        NBTTagCompound expected = EntityFixtures.entity("minecraft:mule", MOUNT);
        expected.put("Items", capturedItems(new ItemStack(Items.DIAMOND, 5)).getList("Items", 10));
        assertEquals(expected, folded, "a mount standing on its own folds to the tag it always did, key for key");
    }

    @Test
    void aStashKeyedOnNoNodeOfTheRecordFoldsNothing(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        stashEntityContainer(session, UUID.fromString("11111111-2222-3333-4444-555555555555"),
                capturedItems(new ItemStack(Items.DIAMOND, 5)));

        NBTTagCompound folded = session.foldRidingVehicleContents(mountUnderCarrier());

        assertFalse(folded.contains("Items"), "a container captured for another entity is not this record's");
        assertFalse(passengerOf(folded).contains("Items"), "on neither node of it");
        assertTrue(stash(session).containsKey(UUID.fromString("11111111-2222-3333-4444-555555555555")),
                "and its stash entry is left for the chunk write that owns it");
    }

    @Test
    void aMerchantRidingWithThePlayerLosesTheTradesItsClientMadeUp(@TempDir Path temporary) throws Exception {
        LiveCaptureSession session = session(temporary);
        NBTTagCompound villager = EntityFixtures.entity("minecraft:villager", MOUNT);
        villager.put("Offers", invented());
        villager.putInt("Career", 4);

        NBTTagCompound folded = session.foldRidingVehicleContents(
                EntityFixtures.entityCarrying(EntityFixtures.entity("minecraft:boat", CARRIER), villager));

        assertFalse(passengerOf(folded).contains("Offers"),
                "the entity write never sees this tree, so a merchant riding with the player is the one copy that "
                        + "would reach the archive still selling what its client invented");
        assertFalse(passengerOf(folded).contains("Career"));
    }

    private static NBTTagCompound invented() {
        MerchantRecipeList offers = new MerchantRecipeList();
        offers.add(new MerchantRecipe(new ItemStack(Items.EMERALD, 1), new ItemStack(Items.DIAMOND)));
        return offers.write();
    }

    private static NBTTagCompound mountUnderCarrier() {
        return EntityFixtures.entityCarrying(EntityFixtures.entity("minecraft:minecart", CARRIER),
                EntityFixtures.entity("minecraft:mule", MOUNT));
    }

    private static NBTTagCompound passengerOf(NBTTagCompound entity) {
        return entity.getList("Passengers", 10).getCompound(0);
    }

    private static NBTTagList items(NBTTagCompound entity) {
        return entity.getList("Items", 10);
    }

    private NBTTagCompound capturedItems(ItemStack stack) {
        NonNullList<ItemStack> items = NonNullList.withSize(27, ItemStack.EMPTY);
        items.set(0, stack);
        return sink.captureItems(items);
    }

    private static void stashEntityContainer(LiveCaptureSession session, UUID uuid, NBTTagCompound holder)
            throws Exception {
        stash(session).put(uuid, holder);
    }

    @SuppressWarnings("unchecked")
    private static Map<UUID, NBTTagCompound> stash(LiveCaptureSession session) throws Exception {
        Field field = LiveCaptureSession.class.getDeclaredField("entityContainerStash");
        field.setAccessible(true);
        return (Map<UUID, NBTTagCompound>) field.get(session);
    }

    private static LiveCaptureSession session(Path configDirectory) {
        Properties properties = new Properties();
        properties.setProperty("captureEntities", "false");
        properties.setProperty("captureContainers", "false");
        WdlConfig config = WdlConfig.parse(properties);
        assertFalse(config.captureEntities(), "the fixture must not publish an entity capture");
        assertFalse(config.captureContainers(), "the fixture must not publish an interaction capture");
        return new LiveCaptureSession(new VersionAdapterImpl(), new HeadlessPlatformBridge(configDirectory),
                config, null, DimensionType.OVERWORLD, DimensionType.OVERWORLD,
                new DownloadTarget("headless", null, DownloadMode.NEW), new SavedChunkIndex(),
                new CoveredChunkIndex(), new SendRangeEstimator(), false, false, BobbyChunkFilter.INACTIVE, true,
                () -> true,
                poll -> poll.player(0, 64, 0), () -> {}, null, new PlayerEntityIds());
    }
}
