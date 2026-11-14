// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.attributes.DefaultAttributes;

import world.thearchive.wdl.core.RemovalRules;

public final class EntityKinds {
    private EntityKinds() {}

    /** The removal rules' kind of the entity {@code spawn} announces, for the client thread only. */
    public static RemovalRules.Kind of(ClientboundAddEntityPacket spawn) {
        EntityType<?> type = spawn.getType();
        if (type == EntityTypes.SNOWBALL || type == EntityTypes.EGG) {
            return RemovalRules.Kind.THROWN;
        }
        if (type == EntityTypes.FIREWORK_ROCKET) {
            return RemovalRules.Kind.FIREWORK;
        }
        return DefaultAttributes.hasSupplier(type) ? RemovalRules.Kind.LIVING : RemovalRules.Kind.OTHER;
    }
}
