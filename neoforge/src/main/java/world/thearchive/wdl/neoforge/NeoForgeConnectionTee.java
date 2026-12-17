// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.neoforge;

import io.netty.channel.Channel;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.animal.fish.AbstractFish;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enderman;
import net.minecraft.world.entity.monster.cubemob.SulfurCube;

import world.thearchive.wdl.adapter.ConnectionTee;
import world.thearchive.wdl.adapter.impl.MobDataIds;

final class NeoForgeConnectionTee extends ConnectionTee {
    private final int healthDataId = LivingEntity.DATA_HEALTH_ID.id();

    private final int itemDataId = ItemEntity.DATA_ITEM.id();

    private final MobDataIds mobDataIds = new MobDataIds(Entity.DATA_CUSTOM_NAME.id(), Enderman.DATA_CARRY_STATE.id(),
            AbstractFish.FROM_BUCKET.id(), AbstractHorse.DATA_ID_FLAGS.id(), TamableAnimal.DATA_FLAGS_ID.id(),
            SulfurCube.FROM_BUCKET.id());

    private NeoForgeConnectionTee() {}

    static void install(Connection connection) {
        new NeoForgeConnectionTee().installInto(connection);
    }

    @Override
    protected Channel channel(Connection connection) {
        return connection.channel();
    }

    @Override
    protected int entityId(ClientboundMoveEntityPacket move) {
        return move.entityId;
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
