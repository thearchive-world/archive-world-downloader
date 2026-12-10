// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.forge;

import io.netty.channel.Channel;
import java.lang.reflect.Field;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.monster.EntityEnderman;
import net.minecraft.entity.monster.EntityGuardian;
import net.minecraft.entity.monster.EntitySkeleton;
import net.minecraft.item.ItemStack;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.datasync.DataParameter;
import net.minecraft.network.play.server.SPacketEntity;
import net.minecraft.network.play.server.SPacketEntityStatus;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

import world.thearchive.wdl.adapter.ConnectionTee;
import world.thearchive.wdl.adapter.impl.MobDataIds;

final class ForgeConnectionTee extends ConnectionTee {
    private static final Field ENTITY_ID_FIELD = ReflectionHelper.findField(SPacketEntity.class, "entityId",
            "field_149074_a");

    private static final Field EVENT_ENTITY_ID_FIELD = ReflectionHelper.findField(SPacketEntityStatus.class, "entityId",
            "field_149164_a");

    private static final Field HEALTH_FIELD = ReflectionHelper.findField(EntityLivingBase.class, "HEALTH",
            "field_184632_c");

    private static final Field ITEM_FIELD = ReflectionHelper.findField(EntityItem.class, "ITEM", "field_184533_c");

    private static final Field CUSTOM_NAME_FIELD = ReflectionHelper.findField(Entity.class, "CUSTOM_NAME",
            "field_184242_az");

    private static final Field CARRIED_BLOCK_FIELD = ReflectionHelper.findField(EntityEnderman.class, "CARRIED_BLOCK",
            "field_184718_bv");

    private static final Field GUARDIAN_STATUS_FIELD = ReflectionHelper.findField(EntityGuardian.class, "STATUS",
            "field_184722_a");

    private static final Field SKELETON_VARIANT_FIELD = ReflectionHelper.findField(EntitySkeleton.class,
            "SKELETON_VARIANT", "field_184727_a");

    private static final Field DAMAGE_FIELD = ReflectionHelper.findField(ItemStack.class, "itemDamage",
            "field_77991_e");

    private final int healthDataId = dataId(HEALTH_FIELD, "health");

    private final int itemDataId = dataId(ITEM_FIELD, "item");

    private final MobDataIds mobDataIds = new MobDataIds(dataId(CUSTOM_NAME_FIELD, "custom name"),
            dataId(CARRIED_BLOCK_FIELD, "carried block"), dataId(GUARDIAN_STATUS_FIELD, "guardian status"),
            dataId(SKELETON_VARIANT_FIELD, "skeleton variant"));

    private ForgeConnectionTee() {}

    static void install(NetworkManager connection) {
        new ForgeConnectionTee().installInto(connection);
    }

    @Override
    protected Channel channel(NetworkManager connection) {
        return connection.channel();
    }

    @Override
    protected int entityId(SPacketEntity move) {
        try {
            return (Integer) ENTITY_ID_FIELD.get(move);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("could not read the relative-move entity id", e);
        }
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
        try {
            return (Integer) EVENT_ENTITY_ID_FIELD.get(event);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("could not read the entity-event entity id", e);
        }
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

    // The field holds the damage the packet carried; getItemDamage and getMetadata ask the stack's Item, which a
    // mod can override.
    @Override
    protected int rawDamage(ItemStack stack) {
        try {
            return DAMAGE_FIELD.getInt(stack);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("could not read the stack's damage", e);
        }
    }

    private static int dataId(Field field, String name) {
        try {
            return ((DataParameter<?>) field.get(null)).getId();
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("could not read the " + name + " data id", e);
        }
    }
}
