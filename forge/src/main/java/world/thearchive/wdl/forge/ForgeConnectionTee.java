// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.forge;

import io.netty.channel.Channel;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.monster.EntityEnderman;
import net.minecraft.entity.passive.AbstractFish;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.server.SPacketEntity;
import net.minecraft.network.play.server.SPacketEntityStatus;

import world.thearchive.wdl.adapter.ConnectionTee;
import world.thearchive.wdl.adapter.impl.MobDataIds;

final class ForgeConnectionTee extends ConnectionTee {
    private final int healthDataId = EntityLivingBase.HEALTH.getId();

    private final int itemDataId = EntityItem.ITEM.getId();

    private final MobDataIds mobDataIds = new MobDataIds(Entity.CUSTOM_NAME.getId(),
            EntityEnderman.CARRIED_BLOCK.getId(), AbstractFish.FROM_BUCKET.getId());

    private ForgeConnectionTee() {}

    static void install(NetworkManager connection) {
        new ForgeConnectionTee().installInto(connection);
    }

    @Override
    protected Channel channel(NetworkManager connection) {
        return connection.channel;
    }

    @Override
    protected int entityId(SPacketEntity move) {
        return move.entityId;
    }

    // An inbound relative-move packet reads each delta with PacketBuffer.readShort (a sign-extended short), so the int
    // always holds a value in short range and the narrowing is exact.
    @Override
    protected short moveDeltaX(SPacketEntity move) {
        return (short) move.getX();
    }

    @Override
    protected short moveDeltaY(SPacketEntity move) {
        return (short) move.getY();
    }

    @Override
    protected short moveDeltaZ(SPacketEntity move) {
        return (short) move.getZ();
    }

    @Override
    protected int entityId(SPacketEntityStatus event) {
        return event.entityId;
    }

    @Override
    protected int healthDataId() {
        return healthDataId;
    }

    @Override
    protected int itemDataId() {
        return itemDataId;
    }

    @Override
    protected MobDataIds mobDataIds() {
        return mobDataIds;
    }
}
