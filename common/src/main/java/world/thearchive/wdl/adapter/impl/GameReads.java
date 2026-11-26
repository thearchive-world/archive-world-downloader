// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.level.GameType;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.adapter.SeededMob;
import world.thearchive.wdl.core.RemovalPoll;

/** The stay-put cleanup's reads of the live game, for the client thread only. */
public final class GameReads {
    private GameReads() {}

    /**
     * Every mob in the level of a kind {@link DespawningMobs#listed} names, bats aside, by its id and UUID. Throws when
     * the game holds no level, so that a read that found nothing to read is no start.
     */
    public static List<SeededMob> mobsInView(Minecraft minecraft) {
        ClientLevel level = minecraft.level;
        if (level == null) {
            throw new IllegalStateException("the game holds no level to read the mobs in view from");
        }
        List<SeededMob> mobs = new ArrayList<>();
        for (Entity entity : level.entitiesForRendering()) {
            EntityType<?> type = entity.getType();
            if (DespawningMobs.listed(type) && type != EntityTypes.BAT) {
                mobs.add(new SeededMob(entity.getId(), entity.getUUID()));
            }
        }
        return mobs;
    }

    /**
     * Tells {@code poll} where the player to follow is, the root vehicle's position, or that there is none: no player
     * or level, no game mode, a player dead or in spectator mode, or a root vehicle that is another player or a
     * minecart on the experimental movement. It makes exactly one of the two calls, as its last step.
     */
    public static void player(Minecraft minecraft, RemovalPoll poll) {
        Entity root = followedRoot(minecraft);
        if (root == null) {
            poll.noPlayer();
        } else {
            poll.player(root.getX(), root.getY(), root.getZ());
        }
    }

    private static @Nullable Entity followedRoot(Minecraft minecraft) {
        LocalPlayer player = minecraft.player;
        ClientLevel level = minecraft.level;
        if (player == null || level == null) {
            return null;
        }
        MultiPlayerGameMode gameMode = minecraft.gameMode;
        if (gameMode == null || player.getHealth() <= 0.0F || gameMode.getPlayerMode() == GameType.SPECTATOR) {
            return null;
        }
        Entity root = player.getRootVehicle();
        if (root != player && root instanceof Player) {
            return null;
        }
        if (root instanceof AbstractMinecart && AbstractMinecart.useExperimentalMovement(level)) {
            return null;
        }
        return root;
    }
}
