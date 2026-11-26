// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import com.google.common.collect.ImmutableSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.IntFunction;
import net.minecraft.core.Registry;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddMobPacket;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.core.StayPut;

/**
 * The kinds of mob the stay-put cleanup applies to, those the game spawns by itself and lets despawn, and the keep
 * signs it reads on such a mob from what the capture holds of it. Read on the client thread.
 */
public final class DespawningMobs {
    private DespawningMobs() {}

    static final Set<EntityType<?>> KINDS = ImmutableSet.of(
            EntityType.ZOMBIE, EntityType.HUSK, EntityType.DROWNED, EntityType.SKELETON, EntityType.STRAY,
            EntityType.CREEPER, EntityType.SPIDER, EntityType.CAVE_SPIDER, EntityType.SLIME, EntityType.MAGMA_CUBE,
            EntityType.ENDERMAN, EntityType.WITCH, EntityType.GHAST, EntityType.BLAZE, EntityType.WITHER_SKELETON,
            EntityType.GUARDIAN, EntityType.PILLAGER, EntityType.HOGLIN, EntityType.ZOMBIFIED_PIGLIN,
            EntityType.PHANTOM, EntityType.ZOMBIE_VILLAGER, EntityType.PIGLIN, EntityType.BAT, EntityType.COD,
            EntityType.SALMON, EntityType.TROPICAL_FISH, EntityType.PUFFERFISH, EntityType.SQUID);

    private static final Set<EntityType<?>> FISH = ImmutableSet.of(
            EntityType.COD, EntityType.SALMON, EntityType.TROPICAL_FISH, EntityType.PUFFERFISH);

    public static boolean listed(EntityType<?> type) {
        return KINDS.contains(type);
    }

    /**
     * The {@link StayPut} bits of the mob {@code spawn} announced: none for a kind not listed, else
     * {@link StayPut#LISTED}, with {@link StayPut#NO_RETURN_SIGN} for a bat and {@link StayPut#KEEP_SIGN} for a sign.
     * {@code value} answers the synced value held under a data id, null when none is held, which reads as the key's
     * default; {@code equipped} answers the stack held for a slot, empty when none is.
     */
    public static int facts(Packet<?> spawn, IntFunction<@Nullable Object> value,
            Function<EquipmentSlot, ItemStack> equipped, MobDataIds ids) {
        if (!(spawn instanceof ClientboundAddMobPacket)) {
            return 0;
        }
        EntityType<?> type = Registry.ENTITY_TYPE.byId(((ClientboundAddMobPacket) spawn).getType());
        if (!listed(type)) {
            return 0;
        }
        int facts = type == EntityType.BAT ? StayPut.LISTED | StayPut.NO_RETURN_SIGN : StayPut.LISTED;
        return carriesSign(type, value, equipped, ids) ? facts | StayPut.KEEP_SIGN : facts;
    }

    private static boolean carriesSign(EntityType<?> type, IntFunction<@Nullable Object> value,
            Function<EquipmentSlot, ItemStack> equipped, MobDataIds ids) {
        return present(value.apply(ids.customName))
                || (FISH.contains(type) && Boolean.TRUE.equals(value.apply(ids.fishFromBucket)))
                || (type == EntityType.ENDERMAN && present(value.apply(ids.carriedBlock)))
                || holdsUnnaturalGear(type, equipped);
    }

    private static boolean present(@Nullable Object value) {
        return value instanceof Optional && ((Optional<?>) value).isPresent();
    }

    private static boolean holdsUnnaturalGear(EntityType<?> type, Function<EquipmentSlot, ItemStack> equipped) {
        for (EquipmentSlot slot : NaturalEquipment.PICKUP_SLOTS) {
            ItemStack stack = equipped.apply(slot);
            if (!stack.isEmpty() && !NaturalEquipment.isNaturalFor(type, slot, stack)) {
                return true;
            }
        }
        return false;
    }
}
