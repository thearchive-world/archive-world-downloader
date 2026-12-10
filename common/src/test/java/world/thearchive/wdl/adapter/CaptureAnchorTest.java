// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertSame;

import com.google.common.collect.ImmutableList;
import java.lang.reflect.Field;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.DamageSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.testsupport.TestRegistries;

class CaptureAnchorTest {
    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.bootstrap();
    }

    @Test
    void seatedPlayerAnchorsToTheRootVehicle() {
        BareEntity player = new BareEntity();
        BareEntity vehicle = new BareEntity();
        BareEntity camera = new BareEntity();
        seat(player, vehicle);

        assertSame(vehicle, LiveCaptureSession.captureAnchor(player, camera),
                "a seated player anchors to its root vehicle, not the camera anchor");
    }

    @Test
    void standingPlayerAnchorsToTheCameraAnchor() {
        BareEntity player = new BareEntity();
        BareEntity camera = new BareEntity();

        assertSame(camera, LiveCaptureSession.captureAnchor(player, camera),
                "a standing player keeps the ordinary camera anchor");
    }

    private static void seat(Entity rider, Entity vehicle) {
        try {
            Field vehicleField = Entity.class.getDeclaredField("ridingEntity");
            vehicleField.setAccessible(true);
            vehicleField.set(rider, vehicle);
            Field passengersField = Entity.class.getDeclaredField("passengers");
            passengersField.setAccessible(true);
            passengersField.set(vehicle, ImmutableList.of(rider));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("could not seat the test rider", e);
        }
    }

    private static final class BareEntity extends Entity {
        private BareEntity() {
            super(EntityType.PIG, null);
        }

        @Override
        protected void registerData() {}

        @Override
        protected void readAdditional(NBTTagCompound tag) {}

        @Override
        protected void writeAdditional(NBTTagCompound tag) {}

        @Override
        public boolean attackEntityFrom(DamageSource source, float amount) {
            return false;
        }
    }
}
