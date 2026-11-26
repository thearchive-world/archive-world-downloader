// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import com.google.common.base.Optional;
import com.google.common.collect.ImmutableSet;
import java.util.Set;
import java.util.function.Function;
import java.util.function.IntFunction;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.network.Packet;
import net.minecraft.network.play.server.SPacketSpawnMob;
import net.minecraft.util.ResourceLocation;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.core.StayPut;

/**
 * The kinds of mob the stay-put cleanup applies to, those the game spawns by itself and lets despawn, and the keep
 * signs it reads on such a mob from what the capture holds of it. Read on the client thread.
 */
public final class DespawningMobs {
    private DespawningMobs() {}

    static final ResourceLocation BAT = new ResourceLocation("bat");

    private static final ResourceLocation ENDERMAN = new ResourceLocation("enderman");

    static final Set<ResourceLocation> KINDS = ImmutableSet.of(
            new ResourceLocation("zombie"), new ResourceLocation("husk"), new ResourceLocation("skeleton"),
            new ResourceLocation("stray"), new ResourceLocation("creeper"), new ResourceLocation("spider"),
            new ResourceLocation("cave_spider"), new ResourceLocation("slime"), new ResourceLocation("magma_cube"),
            ENDERMAN, new ResourceLocation("witch"), new ResourceLocation("ghast"), new ResourceLocation("blaze"),
            new ResourceLocation("wither_skeleton"), new ResourceLocation("guardian"),
            new ResourceLocation("zombie_pigman"), new ResourceLocation("zombie_villager"), BAT,
            new ResourceLocation("squid"));

    public static boolean listed(ResourceLocation type) {
        return KINDS.contains(type);
    }

    /**
     * The {@link StayPut} bits of the mob {@code spawn} announced: none for a kind not listed, else
     * {@link StayPut#LISTED}, with {@link StayPut#NO_RETURN_SIGN} for a bat and {@link StayPut#KEEP_SIGN} for a sign.
     * {@code value} answers the synced value held under a data id, null when none is held, which reads as the key's
     * default; {@code equipped} answers the stack held for a slot, empty when none is.
     */
    public static int facts(Packet<?> spawn, IntFunction<@Nullable Object> value,
            Function<EntityEquipmentSlot, ItemStack> equipped, MobDataIds ids) {
        if (!(spawn instanceof SPacketSpawnMob)) {
            return 0;
        }
        Class<? extends Entity> kind = EntityList.getClassFromID(((SPacketSpawnMob) spawn).getEntityType());
        ResourceLocation type = kind == null ? null : EntityList.getKey(kind);
        if (type == null || !listed(type)) {
            return 0;
        }
        int facts = type.equals(BAT) ? StayPut.LISTED | StayPut.NO_RETURN_SIGN : StayPut.LISTED;
        return carriesSign(type, value, equipped, ids) ? facts | StayPut.KEEP_SIGN : facts;
    }

    private static boolean carriesSign(ResourceLocation type, IntFunction<@Nullable Object> value,
            Function<EntityEquipmentSlot, ItemStack> equipped, MobDataIds ids) {
        return named(value.apply(ids.customName))
                || (type.equals(ENDERMAN) && present(value.apply(ids.carriedBlock)))
                || holdsUnnaturalGear(type, equipped);
    }

    private static boolean named(@Nullable Object value) {
        return value instanceof String && !((String) value).isEmpty();
    }

    private static boolean present(@Nullable Object value) {
        return value instanceof Optional && ((Optional<?>) value).isPresent();
    }

    private static boolean holdsUnnaturalGear(ResourceLocation type,
            Function<EntityEquipmentSlot, ItemStack> equipped) {
        for (EntityEquipmentSlot slot : NaturalEquipment.PICKUP_SLOTS) {
            ItemStack stack = equipped.apply(slot);
            if (!stack.isEmpty() && !NaturalEquipment.isNaturalFor(type, slot, stack)) {
                return true;
            }
        }
        return false;
    }
}
