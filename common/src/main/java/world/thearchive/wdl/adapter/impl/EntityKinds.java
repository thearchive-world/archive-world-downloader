// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundAddMobPacket;
import net.minecraft.world.entity.EntityType;

import world.thearchive.wdl.core.RemovalRules;

public final class EntityKinds {
    private EntityKinds() {}

    /** The removal rules' kind of the entity {@code spawn} announces, for the client thread only. */
    public static RemovalRules.Kind of(Packet<?> spawn) {
        if (spawn instanceof ClientboundAddMobPacket) {
            return RemovalRules.Kind.LIVING;
        }
        if (!(spawn instanceof ClientboundAddEntityPacket)) {
            return RemovalRules.Kind.OTHER;
        }
        EntityType<?> type = ((ClientboundAddEntityPacket) spawn).getType();
        if (type == EntityType.SNOWBALL || type == EntityType.EGG) {
            return RemovalRules.Kind.THROWN;
        }
        return type == EntityType.FIREWORK_ROCKET ? RemovalRules.Kind.FIREWORK : RemovalRules.Kind.OTHER;
    }
}
