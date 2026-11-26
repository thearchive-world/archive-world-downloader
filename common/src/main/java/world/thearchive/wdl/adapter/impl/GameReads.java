// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.PlayerControllerMP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.monster.EntityGuardian;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.world.GameType;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.adapter.SeededMob;
import world.thearchive.wdl.core.RemovalPoll;

/** The stay-put cleanup's reads of the live game, for the client thread only. */
public final class GameReads {
    private GameReads() {}

    /**
     * Every mob in the level {@link DespawningMobs#listed} names but bats and elder guardians, by id and UUID. Throws
     * when the game holds no level, so that a read that found nothing to read is no start.
     */
    public static List<SeededMob> mobsInView(Minecraft minecraft) {
        WorldClient level = minecraft.world;
        if (level == null) {
            throw new IllegalStateException("the game holds no level to read the mobs in view from");
        }
        List<SeededMob> mobs = new ArrayList<>();
        for (Entity entity : level.loadedEntityList) {
            String type = EntityList.getEntityString(entity);
            if (type != null && DespawningMobs.listed(type) && !type.equals(DespawningMobs.BAT) && !entity.isDead
                    && !(entity instanceof EntityGuardian && ((EntityGuardian) entity).isElder())) {
                mobs.add(new SeededMob(entity.getEntityId(), entity.getUniqueID()));
            }
        }
        return mobs;
    }

    /**
     * Tells {@code poll} where the player to follow is, the root vehicle's position, or that there is none: no player
     * or level, no game mode, a player dead or in spectator mode, or a root vehicle that is another player. It makes
     * exactly one of the two calls, as its last step.
     */
    public static void player(Minecraft minecraft, RemovalPoll poll) {
        Entity root = followedRoot(minecraft);
        if (root == null) {
            poll.noPlayer();
        } else {
            poll.player(root.posX, root.posY, root.posZ);
        }
    }

    private static @Nullable Entity followedRoot(Minecraft minecraft) {
        EntityPlayerSP player = minecraft.player;
        WorldClient level = minecraft.world;
        if (player == null || level == null) {
            return null;
        }
        PlayerControllerMP gameMode = minecraft.playerController;
        if (gameMode == null || player.getHealth() <= 0.0F || gameMode.getCurrentGameType() == GameType.SPECTATOR) {
            return null;
        }
        Entity root = player.getLowestRidingEntity();
        if (root != player && root instanceof EntityPlayer) {
            return null;
        }
        return root;
    }
}
