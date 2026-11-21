// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundAddExperienceOrbPacket;
import net.minecraft.network.protocol.game.ClientboundAddMobPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;

import world.thearchive.wdl.core.RemovalRules;

public final class EntityKinds {
    private static final int SPAWN_OBJECT_ITEM = 2;
    private static final int SPAWN_OBJECT_MINECART = 10;
    private static final int SPAWN_OBJECT_ARROW = 60;
    private static final int SPAWN_OBJECT_SNOWBALL = 61;
    private static final int SPAWN_OBJECT_EGG = 62;
    private static final int SPAWN_OBJECT_FIREWORK_ROCKET = 76;
    private static final int SPAWN_OBJECT_ARMOR_STAND = 78;
    private static final int SPAWN_OBJECT_SPECTRAL_ARROW = 91;
    private static final int SPAWN_OBJECT_TRIDENT = 94;
    private static final int MINECART_DATA_HOPPER = 5;

    private EntityKinds() {}

    /** The removal rules' kind of the entity {@code spawn} announces, for the client thread only. */
    public static RemovalRules.Kind of(Packet<?> spawn) {
        if (spawn instanceof ClientboundAddMobPacket) {
            return RemovalRules.Kind.LIVING;
        }
        if (spawn instanceof ClientboundAddExperienceOrbPacket) {
            return RemovalRules.Kind.XP_ORB;
        }
        if (!(spawn instanceof ClientboundAddEntityPacket)) {
            return RemovalRules.Kind.OTHER;
        }
        switch (((ClientboundAddEntityPacket) spawn).method_7626()) {
            case SPAWN_OBJECT_SNOWBALL:
            case SPAWN_OBJECT_EGG:
                return RemovalRules.Kind.THROWN;
            case SPAWN_OBJECT_FIREWORK_ROCKET:
                return RemovalRules.Kind.FIREWORK;
            case SPAWN_OBJECT_ITEM:
                return RemovalRules.Kind.ITEM;
            case SPAWN_OBJECT_ARROW:
            case SPAWN_OBJECT_SPECTRAL_ARROW:
            case SPAWN_OBJECT_TRIDENT:
                return RemovalRules.Kind.ARROW;
            case SPAWN_OBJECT_ARMOR_STAND:
                return RemovalRules.Kind.LIVING;
            default:
                return RemovalRules.Kind.OTHER;
        }
    }

    /** Whether {@code spawn} announces a dropped item, safe on any thread. */
    public static boolean isItem(Packet<?> spawn) {
        return spawn instanceof ClientboundAddEntityPacket
                && ((ClientboundAddEntityPacket) spawn).method_7626() == SPAWN_OBJECT_ITEM;
    }

    /** Whether {@code spawn} announces a hopper minecart, safe on any thread. */
    public static boolean isHopperMinecart(Packet<?> spawn) {
        if (!(spawn instanceof ClientboundAddEntityPacket)) {
            return false;
        }
        ClientboundAddEntityPacket add = (ClientboundAddEntityPacket) spawn;
        return add.method_7626() == SPAWN_OBJECT_MINECART && add.getData() == MINECART_DATA_HOPPER;
    }

    public static boolean isHopperMinecart(Entity entity) {
        return entity.getType() == EntityType.HOPPER_MINECART;
    }

    /** The squared speed, in blocks a tick, in the spawn of a hopper minecart, safe on any thread. */
    public static double cartSpeedSquared(Packet<?> spawn) {
        ClientboundAddEntityPacket add = (ClientboundAddEntityPacket) spawn;
        double x = add.method_7620() / 8000.0;
        double y = add.method_7622() / 8000.0;
        double z = add.method_7623() / 8000.0;
        return x * x + y * y + z * z;
    }

    /** The squared length of {@code cart}'s velocity on this client, for the client thread only. */
    public static double cartSpeedSquared(Entity cart) {
        return cart.field_3255 * cart.field_3255 + cart.field_3256 * cart.field_3256
                + cart.field_3257 * cart.field_3257;
    }
}
