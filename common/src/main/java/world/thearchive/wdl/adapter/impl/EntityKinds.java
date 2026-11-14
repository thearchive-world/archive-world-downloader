// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundAddMobPacket;

import world.thearchive.wdl.core.RemovalRules;

public final class EntityKinds {
    private static final int SPAWN_OBJECT_SNOWBALL = 61;
    private static final int SPAWN_OBJECT_EGG = 62;
    private static final int SPAWN_OBJECT_FIREWORK_ROCKET = 76;
    private static final int SPAWN_OBJECT_ARMOR_STAND = 78;

    private EntityKinds() {}

    /** The removal rules' kind of the entity {@code spawn} announces, for the client thread only. */
    public static RemovalRules.Kind of(Packet<?> spawn) {
        if (spawn instanceof ClientboundAddMobPacket) {
            return RemovalRules.Kind.LIVING;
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
            case SPAWN_OBJECT_ARMOR_STAND:
                return RemovalRules.Kind.LIVING;
            default:
                return RemovalRules.Kind.OTHER;
        }
    }
}
