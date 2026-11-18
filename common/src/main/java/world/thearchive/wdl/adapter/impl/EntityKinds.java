// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundAddExperienceOrbPacket;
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
        if (spawn instanceof ClientboundAddExperienceOrbPacket) {
            return RemovalRules.Kind.XP_ORB;
        }
        if (!(spawn instanceof ClientboundAddEntityPacket)) {
            return RemovalRules.Kind.OTHER;
        }
        EntityType<?> type = ((ClientboundAddEntityPacket) spawn).getType();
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
        return RemovalRules.Kind.OTHER;
    }
}
