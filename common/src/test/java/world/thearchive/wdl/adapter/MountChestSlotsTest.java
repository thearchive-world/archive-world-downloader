// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.authlib.GameProfile;
import java.lang.reflect.Field;
import java.nio.file.Paths;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.client.util.RecipeBookClient;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.passive.AbstractChestHorse;
import net.minecraft.entity.passive.AbstractHorse;
import net.minecraft.entity.passive.EntityLlama;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.ContainerHorseInventory;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.RecipeManager;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.network.datasync.DataParameter;
import net.minecraft.stats.StatisticsManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.impl.VersionAdapterImpl;
import world.thearchive.wdl.testsupport.HeadlessLevel;
import world.thearchive.wdl.testsupport.HeadlessPlatformBridge;
import world.thearchive.wdl.testsupport.TestRegistries;

class MountChestSlotsTest {
    // Vanilla's replaceItemInInventory addressing for a mount: 499 puts the chest on.
    private static final int CHEST_ITEM_SLOT = 499;
    // The saddle slot and the armor slot lead the mount's one container, so the chest starts at two whether or not
    // the mount can fill either.
    private static final int WORN_SLOTS = 2;
    private static final int CHEST_ROWS = 3;
    private static final int DONKEY_CHEST_COLUMNS = 5;
    // The strengths vanilla's own setter clamps a llama to.
    private static final int LOWEST_LLAMA_STRENGTH = 1;
    private static final int HIGHEST_LLAMA_STRENGTH = 5;

    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.bootstrap();
    }

    @Test
    void aCapturedDonkeyChestReloadsIntoTheSlotsItWasCapturedFrom() {
        AbstractChestHorse donkey = chested(donkey());
        assertEquals(DONKEY_CHEST_COLUMNS, donkey.getInventoryColumns(),
                "fixture: a donkey's chest is five fixed columns, the fifteen slots a mule shares");

        assertTheChestReloadsWhereItWasCapturedFrom(donkey, donkey());
    }

    @Test
    void aCapturedLlamaChestReloadsIntoTheSlotsItWasCapturedFromAtEveryStrength() {
        for (int strength = LOWEST_LLAMA_STRENGTH; strength <= HIGHEST_LLAMA_STRENGTH; strength++) {
            AbstractChestHorse llama = chested(llamaOfStrength(strength));
            assertEquals(strength, llama.getInventoryColumns(),
                    "fixture: a llama's chest is as wide as its own strength, not a fixed count");

            assertTheChestReloadsWhereItWasCapturedFrom(llama, new EntityLlama(HeadlessLevel.get()));
        }
    }

    private static void assertTheChestReloadsWhereItWasCapturedFrom(AbstractChestHorse mount,
            AbstractChestHorse reloaded) {
        int inventorySize = WORN_SLOTS + CHEST_ROWS * mount.getInventoryColumns();
        IInventory chest = inventoryOf(mount);
        assertEquals(inventorySize, chest.getSizeInventory(),
                "fixture: vanilla must have sized the whole mount inventory around the chest it was given");
        // One stack per chest slot, sized to its own absolute index, so a shift or a drop is identifiable per slot.
        for (int i = WORN_SLOTS; i < inventorySize; i++) {
            chest.setInventorySlotContents(i, new ItemStack(Items.APPLE, i));
        }
        EntityPlayerSP player = headlessPlayer();
        ContainerHorseInventory menu = new ContainerHorseInventory(player.inventory, chest, mount, player);

        NBTTagCompound holder = new ContainerCapture(new VersionAdapterImpl(),
                new HeadlessPlatformBridge(Paths.get(".")), null).captureChestSlots(menu, player);
        assertNotNull(holder, "fixture: a chested mount menu must yield a holder");

        NBTTagCompound saved = mount.writeWithoutTypeId(new NBTTagCompound());
        saved.put("Items", holder.getList("Items", 10));
        reloaded.read(saved);
        assertTrue(reloaded.hasChest(), "fixture: the reloaded mount must read as chested, or nothing is read");

        int chestSlots = inventorySize - WORN_SLOTS;
        NBTTagList reread = reloaded.writeWithoutTypeId(new NBTTagCompound()).getList("Items", 10);
        for (int i = 0; i < reread.size(); i++) {
            NBTTagCompound entry = reread.getCompound(i);
            int slot = entry.getByte("Slot") & 255;
            assertEquals(slot, entry.getByte("Count") & 255,
                    "in a " + chestSlots + "-slot chest the stack reloaded at slot " + slot
                            + " must be the one captured from that slot");
        }
        assertEquals(chestSlots, reread.size(),
                "every captured chest stack must survive the reload, none dropped by vanilla's slot gate");
    }

    /** A mount put through vanilla's own chest placement, which is what sizes its inventory around the chest. */
    private static AbstractChestHorse chested(AbstractChestHorse mount) {
        assertTrue(mount.replaceItemInInventory(CHEST_ITEM_SLOT, new ItemStack(Blocks.CHEST)),
                "fixture: the mount must take the chest");
        assertTrue(mount.hasChest(), "fixture: the mount now reads as chested");
        return mount;
    }

    private static AbstractChestHorse donkey() {
        return EntityType.DONKEY.create(HeadlessLevel.get());
    }

    /** The strength has to be set before the chest goes on: the container is sized at that moment. */
    private static EntityLlama llamaOfStrength(int strength) {
        EntityLlama llama = new EntityLlama(HeadlessLevel.get());
        llama.getDataManager().set(strengthId(), strength);
        return llama;
    }

    private static DataParameter<Integer> strengthId() {
        try {
            Field field = EntityLlama.class.getDeclaredField("DATA_STRENGTH_ID");
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            DataParameter<Integer> strength = (DataParameter<Integer>) field.get(null);
            return strength;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("could not reach the synced llama strength", e);
        }
    }

    private static IInventory inventoryOf(AbstractHorse mount) {
        try {
            Field field = AbstractHorse.class.getDeclaredField("horseChest");
            field.setAccessible(true);
            return (IInventory) field.get(mount);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("could not reach the mount inventory", e);
        }
    }

    private static EntityPlayerSP headlessPlayer() {
        Minecraft client = headlessClient();
        NetHandlerPlayClient connection = new NetHandlerPlayClient(client, null, null,
                new GameProfile(UUID.randomUUID(), "wdl-test"));
        return new EntityPlayerSP(client, HeadlessLevel.get(), connection, new StatisticsManager(),
                new RecipeBookClient(new RecipeManager())) {
            @Override
            public boolean isSpectator() {
                return false;
            }

            @Override
            public boolean isCreative() {
                return false;
            }
        };
    }

    private static Minecraft headlessClient() {
        try {
            Class<?> unsafe = Class.forName("sun.misc.Unsafe");
            Field theUnsafe = unsafe.getDeclaredField("theUnsafe");
            theUnsafe.setAccessible(true);
            return (Minecraft) unsafe.getMethod("allocateInstance", Class.class)
                    .invoke(theUnsafe.get(null), Minecraft.class);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("could not allocate a headless client", e);
        }
    }
}
