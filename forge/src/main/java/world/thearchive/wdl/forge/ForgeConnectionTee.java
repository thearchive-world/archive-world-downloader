// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.forge;

import io.netty.channel.Channel;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.AbstractFish;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.EnderMan;

import world.thearchive.wdl.adapter.ConnectionTee;
import world.thearchive.wdl.adapter.impl.MobDataIds;

final class ForgeConnectionTee extends ConnectionTee {
    private final int healthDataId = LivingEntity.DATA_HEALTH_ID.getId();

    private final int itemDataId = ItemEntity.DATA_ITEM.getId();

    private final MobDataIds mobDataIds = new MobDataIds(Entity.DATA_CUSTOM_NAME.getId(),
            EnderMan.DATA_CARRY_STATE.getId(), AbstractFish.FROM_BUCKET.getId());

    private ForgeConnectionTee() {}

    static void install(Connection connection) {
        new ForgeConnectionTee().installInto(connection);
    }

    @Override
    protected Channel channel(Connection connection) {
        return connection.channel;
    }

    @Override
    protected int entityId(ClientboundMoveEntityPacket move) {
        return move.entityId;
    }

    // An inbound relative-move packet reads each delta with FriendlyByteBuf.readShort (a sign-extended short), so the
    // int always holds a value in short range and the narrowing is exact.
    @Override
    protected short moveDeltaX(ClientboundMoveEntityPacket move) {
        return (short) move.getXa();
    }

    @Override
    protected short moveDeltaY(ClientboundMoveEntityPacket move) {
        return (short) move.getYa();
    }

    @Override
    protected short moveDeltaZ(ClientboundMoveEntityPacket move) {
        return (short) move.getZa();
    }

    @Override
    protected int entityId(ClientboundEntityEventPacket event) {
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
