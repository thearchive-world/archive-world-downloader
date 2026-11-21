// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.DefaultAttributes;

import world.thearchive.wdl.core.RemovalRules;

public final class EntityKinds {
    private EntityKinds() {}

    /** The removal rules' kind of the entity {@code spawn} announces, for the client thread only. */
    public static RemovalRules.Kind of(ClientboundAddEntityPacket spawn) {
        EntityType<?> type = spawn.getType();
        if (type == EntityType.SNOWBALL || type == EntityType.EGG) {
            return RemovalRules.Kind.THROWN;
        }
        if (type == EntityType.FIREWORK_ROCKET) {
            return RemovalRules.Kind.FIREWORK;
        }
        if (type == EntityType.ITEM) {
            return RemovalRules.Kind.ITEM;
        }
        if (type == EntityType.ARROW || type == EntityType.SPECTRAL_ARROW || type == EntityType.TRIDENT) {
            return RemovalRules.Kind.ARROW;
        }
        if (type == EntityType.EXPERIENCE_ORB) {
            return RemovalRules.Kind.XP_ORB;
        }
        return DefaultAttributes.hasSupplier(type) ? RemovalRules.Kind.LIVING : RemovalRules.Kind.OTHER;
    }

    /** Whether {@code spawn} announces a dropped item, safe on any thread. */
    public static boolean isItem(ClientboundAddEntityPacket spawn) {
        return spawn.getType() == EntityType.ITEM;
    }

    /** Whether {@code spawn} announces a hopper minecart, safe on any thread. */
    public static boolean isHopperMinecart(ClientboundAddEntityPacket spawn) {
        return spawn.getType() == EntityType.HOPPER_MINECART;
    }

    public static boolean isHopperMinecart(Entity entity) {
        return entity.getType() == EntityType.HOPPER_MINECART;
    }
}
