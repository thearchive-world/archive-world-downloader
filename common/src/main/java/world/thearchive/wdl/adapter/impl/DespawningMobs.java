// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.IntFunction;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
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

    static final Set<EntityType<?>> KINDS = Set.of(
            EntityTypes.ZOMBIE, EntityTypes.HUSK, EntityTypes.DROWNED, EntityTypes.SKELETON, EntityTypes.STRAY,
            EntityTypes.BOGGED, EntityTypes.PARCHED, EntityTypes.CREEPER, EntityTypes.SPIDER, EntityTypes.CAVE_SPIDER,
            EntityTypes.SLIME, EntityTypes.MAGMA_CUBE, EntityTypes.SULFUR_CUBE, EntityTypes.ENDERMAN, EntityTypes.WITCH,
            EntityTypes.GHAST, EntityTypes.BLAZE, EntityTypes.WITHER_SKELETON, EntityTypes.GUARDIAN,
            EntityTypes.PILLAGER, EntityTypes.HOGLIN, EntityTypes.ZOMBIFIED_PIGLIN, EntityTypes.ZOMBIE_HORSE,
            EntityTypes.PHANTOM, EntityTypes.ZOMBIE_VILLAGER, EntityTypes.PIGLIN, EntityTypes.BAT, EntityTypes.COD,
            EntityTypes.SALMON, EntityTypes.TROPICAL_FISH, EntityTypes.PUFFERFISH, EntityTypes.SQUID,
            EntityTypes.GLOW_SQUID, EntityTypes.NAUTILUS, EntityTypes.FROSTBITE);

    private static final Set<EntityType<?>> FISH = Set.of(
            EntityTypes.COD, EntityTypes.SALMON, EntityTypes.TROPICAL_FISH, EntityTypes.PUFFERFISH);

    private static final int HORSE_TAME = 2;

    private static final int TAMABLE_TAME = 4;

    public static boolean listed(EntityType<?> type) {
        return KINDS.contains(type);
    }

    /**
     * The {@link StayPut} bits of the mob {@code spawn} announced: none for a kind not listed, else
     * {@link StayPut#LISTED}, with {@link StayPut#NO_RETURN_SIGN} for a bat and {@link StayPut#KEEP_SIGN} for a sign.
     * {@code value} answers the synced value held under a data id, null when none is held, which reads as the key's
     * default; {@code equipped} answers the stack held for a slot, empty when none is.
     */
    public static int facts(ClientboundAddEntityPacket spawn, IntFunction<@Nullable Object> value,
            Function<EquipmentSlot, ItemStack> equipped, MobDataIds ids) {
        EntityType<?> type = spawn.getType();
        if (!listed(type)) {
            return 0;
        }
        int facts = type == EntityTypes.BAT ? StayPut.LISTED | StayPut.NO_RETURN_SIGN : StayPut.LISTED;
        return carriesSign(type, value, equipped, ids) ? facts | StayPut.KEEP_SIGN : facts;
    }

    private static boolean carriesSign(EntityType<?> type, IntFunction<@Nullable Object> value,
            Function<EquipmentSlot, ItemStack> equipped, MobDataIds ids) {
        return present(value.apply(ids.customName))
                || (type == EntityTypes.ZOMBIE_HORSE && flagSet(value.apply(ids.horseFlags), HORSE_TAME))
                || (type == EntityTypes.NAUTILUS && flagSet(value.apply(ids.tamableFlags), TAMABLE_TAME))
                || (FISH.contains(type) && Boolean.TRUE.equals(value.apply(ids.fishFromBucket)))
                || (type == EntityTypes.SULFUR_CUBE && Boolean.TRUE.equals(value.apply(ids.sulfurCubeFromBucket)))
                || (type == EntityTypes.ENDERMAN && present(value.apply(ids.carriedBlock)))
                || !equipped.apply(EquipmentSlot.SADDLE).isEmpty()
                || !equipped.apply(EquipmentSlot.BODY).isEmpty()
                || holdsUnnaturalGear(type, equipped);
    }

    private static boolean present(@Nullable Object value) {
        return value instanceof Optional<?> optional && optional.isPresent();
    }

    private static boolean flagSet(@Nullable Object value, int flag) {
        return value instanceof Byte flags && (flags & flag) != 0;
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
