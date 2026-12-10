// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.collect.ImmutableList;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityType;
import net.minecraft.init.Items;
import net.minecraft.inventory.ItemStackHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.DamageSource;
import net.minecraft.util.EnumHandSide;
import net.minecraft.util.NonNullList;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.text.TextComponentString;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.ContainerSink;
import world.thearchive.wdl.adapter.EntitySink;
import world.thearchive.wdl.testsupport.HeadlessLevel;
import world.thearchive.wdl.testsupport.TestRegistries;

class EntitySinkRootVehicleTest {
    private final EntitySink sink = new EntitySinkImpl();
    private final ContainerSink containerSink = new ContainerSinkImpl();

    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.bootstrap();
    }

    @Test
    void captureRootVehicleSerializesTheOnePlayerVehicleTheChunkPathDrops() {
        TestRegistries.bootstrap();
        RiddenVehicleEntity vehicle = new RiddenVehicleEntity();
        assertTrue(vehicle.isBeingRidden() && vehicle.isOnePlayerRiding(),
                "precondition: a vehicle carrying exactly one player");

        assertNull(sink.encodeChunk(ImmutableList.of(vehicle), new ChunkPos(0, 0), false, null),
                "the chunk path drops it, exactly the loss the RootVehicle capture fixes");

        NBTTagCompound tag = sink.captureRootVehicle(vehicle, false, null);
        assertNotNull(tag, "captureRootVehicle serializes it regardless, the RootVehicle way vanilla persists a mount");
        assertEquals("minecraft:pig", tag.getString("id"),
                "the vehicle NBT carries its type id so loadAndSpawnParentVehicle can respawn it");
    }

    @Test
    void capturedContentsFoldIntoTheMountTagUnderItems() {
        TestRegistries.bootstrap();
        RiddenVehicleEntity vehicle = new RiddenVehicleEntity();

        NBTTagCompound tag = sink.captureRootVehicle(vehicle, false, null);
        assertNotNull(tag);
        assertEquals(0, tag.getList("Items", 10).size(),
                "the captured mount serializes no Items of its own, so the fold is required");

        NonNullList<ItemStack> contents = NonNullList.withSize(27, ItemStack.EMPTY);
        contents.set(3, new ItemStack(Items.DIAMOND, 9));
        NBTTagCompound holder = containerSink.captureItems(contents);

        NBTTagCompound folded = containerSink.merge(tag, holder);

        NonNullList<ItemStack> back = NonNullList.withSize(27, ItemStack.EMPTY);
        NBTTagCompound probe = new NBTTagCompound();
        probe.put("Items", folded.getList("Items", 10));
        ItemStackHelper.loadAllItems(probe, back);
        assertEquals(Items.DIAMOND, back.get(3).getItem(),
                "the captured container loot lands at its slot in the mount");
        assertEquals(9, back.get(3).getCount());
    }

    @Test
    void namedRootMountKeepsTheServerPersistenceTheClientNeverCarries() {
        TestRegistries.bootstrap();
        RiddenMountMob mount = new RiddenMountMob();
        mount.setCustomName(new TextComponentString("Rocinante"));

        NBTTagCompound tag = sink.captureRootVehicle(mount, false, null);
        assertNotNull(tag);
        assertTrue(tag.getBoolean("PersistenceRequired"),
                "a name-tagged mount is persistence-required server-side, a flag the client entity arrives without, "
                        + "so the capture must restore it or the mount despawns once the player dismounts");
    }

    @Test
    void unnamedRootMountKeepsVanillaDespawnBehavior() {
        TestRegistries.bootstrap();
        RiddenMountMob mount = new RiddenMountMob();

        NBTTagCompound tag = sink.captureRootVehicle(mount, false, null);
        assertNotNull(tag);
        assertFalse(tag.getBoolean("PersistenceRequired"),
                "an un-named mount has nothing proving server persistence, so it keeps vanilla despawn behavior");
    }

    @Test
    void unnamedRootMountPersistsUnderTheForceKnob() {
        TestRegistries.bootstrap();
        RiddenMountMob mount = new RiddenMountMob();

        NBTTagCompound tag = sink.captureRootVehicle(mount, true, null);
        assertNotNull(tag);
        assertTrue(tag.getBoolean("PersistenceRequired"),
                "with forceMobPersistence set every captured mob keeps PersistenceRequired, named or not, so the "
                        + "un-named mount threads the knob through the same seam the standalone entity path uses");
    }

    private static final class RiddenVehicleEntity extends Entity {
        private RiddenVehicleEntity() {
            super(EntityType.PIG, HeadlessLevel.get());
        }

        @Override
        public boolean isBeingRidden() {
            return true;
        }

        @Override
        public boolean isOnePlayerRiding() {
            return true;
        }

        @Override
        protected void writeAdditional(NBTTagCompound tag) {
            // writes no save data, mirroring a live chest mount whose menu-only contents are absent from its serialize
        }

        @Override
        protected void registerData() {}

        @Override
        protected void readAdditional(NBTTagCompound tag) {}

        @Override
        public boolean attackEntityFrom(DamageSource source, float amount) {
            return false;
        }
    }

    private static final class RiddenMountMob extends EntityLiving {
        private RiddenMountMob() {
            super(EntityType.PIG, HeadlessLevel.get());
        }

        @Override
        public EnumHandSide getPrimaryHand() {
            return EnumHandSide.RIGHT;
        }

        @Override
        public boolean attackEntityFrom(DamageSource source, float amount) {
            return false;
        }
    }
}
