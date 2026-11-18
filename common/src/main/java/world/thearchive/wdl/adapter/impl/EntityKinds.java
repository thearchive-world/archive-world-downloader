// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import net.minecraft.network.Packet;
import net.minecraft.network.play.server.SPacketSpawnExperienceOrb;
import net.minecraft.network.play.server.SPacketSpawnMob;
import net.minecraft.network.play.server.SPacketSpawnObject;

import world.thearchive.wdl.core.RemovalRules;

public final class EntityKinds {
    private static final int SPAWN_OBJECT_ITEM = 2;
    private static final int SPAWN_OBJECT_ARROW = 60;
    private static final int SPAWN_OBJECT_SNOWBALL = 61;
    private static final int SPAWN_OBJECT_EGG = 62;
    private static final int SPAWN_OBJECT_FIREWORK_ROCKET = 76;
    private static final int SPAWN_OBJECT_ARMOR_STAND = 78;
    private static final int SPAWN_OBJECT_SPECTRAL_ARROW = 91;

    private EntityKinds() {}

    /** The removal rules' kind of the entity {@code spawn} announces, for the client thread only. */
    public static RemovalRules.Kind of(Packet<?> spawn) {
        if (spawn instanceof SPacketSpawnMob) {
            return RemovalRules.Kind.LIVING;
        }
        if (spawn instanceof SPacketSpawnExperienceOrb) {
            return RemovalRules.Kind.XP_ORB;
        }
        if (!(spawn instanceof SPacketSpawnObject)) {
            return RemovalRules.Kind.OTHER;
        }
        switch (((SPacketSpawnObject) spawn).getType()) {
            case SPAWN_OBJECT_SNOWBALL:
            case SPAWN_OBJECT_EGG:
                return RemovalRules.Kind.THROWN;
            case SPAWN_OBJECT_FIREWORK_ROCKET:
                return RemovalRules.Kind.FIREWORK;
            case SPAWN_OBJECT_ITEM:
                return RemovalRules.Kind.ITEM;
            case SPAWN_OBJECT_ARROW:
            case SPAWN_OBJECT_SPECTRAL_ARROW:
                return RemovalRules.Kind.ARROW;
            case SPAWN_OBJECT_ARMOR_STAND:
                return RemovalRules.Kind.LIVING;
            default:
                return RemovalRules.Kind.OTHER;
        }
    }
}
