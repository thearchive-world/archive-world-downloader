// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.attributes.DefaultAttributes;

import world.thearchive.wdl.core.RemovalRules;

public final class EntityKinds {
    private EntityKinds() {}

    /** The removal rules' kind of the entity {@code spawn} announces, for the client thread only. */
    public static RemovalRules.Kind of(ClientboundAddEntityPacket spawn) {
        EntityType<?> type = spawn.getType();
        if (type == EntityTypes.SNOWBALL || type == EntityTypes.EGG || type == EntityTypes.ICE_BALL) {
            return RemovalRules.Kind.THROWN;
        }
        if (type == EntityTypes.FIREWORK_ROCKET) {
            return RemovalRules.Kind.FIREWORK;
        }
        if (type == EntityTypes.ITEM) {
            return RemovalRules.Kind.ITEM;
        }
        if (type == EntityTypes.ARROW || type == EntityTypes.SPECTRAL_ARROW || type == EntityTypes.TRIDENT) {
            return RemovalRules.Kind.ARROW;
        }
        if (type == EntityTypes.EXPERIENCE_ORB) {
            return RemovalRules.Kind.XP_ORB;
        }
        return DefaultAttributes.hasSupplier(type) ? RemovalRules.Kind.LIVING : RemovalRules.Kind.OTHER;
    }

    /** Whether {@code spawn} announces a dropped item, safe on any thread. */
    public static boolean isItem(ClientboundAddEntityPacket spawn) {
        return spawn.getType() == EntityTypes.ITEM;
    }

    /** Whether {@code spawn} announces a hopper minecart, safe on any thread. */
    public static boolean isHopperMinecart(ClientboundAddEntityPacket spawn) {
        return spawn.getType() == EntityTypes.HOPPER_MINECART;
    }

    public static boolean isHopperMinecart(Entity entity) {
        return entity.getType() == EntityTypes.HOPPER_MINECART;
    }
}
