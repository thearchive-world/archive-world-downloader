// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import com.google.common.base.Optional;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.IntFunction;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.monster.SkeletonType;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.network.Packet;
import net.minecraft.network.play.server.SPacketSpawnMob;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.core.StayPut;

/**
 * The kinds of mob the stay-put cleanup applies to, those the game spawns by itself and lets despawn, and the keep
 * signs it reads on such a mob from what the capture holds of it. Read on the client thread.
 */
public final class DespawningMobs {
    private DespawningMobs() {}

    static final String BAT = "Bat";

    private static final String GUARDIAN = "Guardian";

    private static final String ENDERMAN = "Enderman";

    private static final String SKELETON = "Skeleton";

    private static final int ELDER = 4;

    static final Set<String> KINDS = ImmutableSet.of("Zombie", SKELETON, "Creeper", "Spider", "CaveSpider", "Slime",
            "LavaSlime", ENDERMAN, "Witch", "Ghast", "Blaze", GUARDIAN, "PigZombie", BAT, "Squid");

    private static final Map<Integer, String> SKELETON_PROFILES = ImmutableMap.of(SkeletonType.NORMAL.getId(),
            SKELETON, SkeletonType.WITHER.getId(), "WitherSkeleton", SkeletonType.STRAY.getId(), "Stray");

    public static boolean listed(String type) {
        return KINDS.contains(type);
    }

    /**
     * The {@link StayPut} bits of the mob {@code spawn} announced: none for a kind not listed or a guardian whose held
     * status has the elder bit; {@link StayPut#LISTED} with {@link StayPut#KEEP_SIGN} for a guardian with no status
     * byte held, since it may be an elder; else {@link StayPut#LISTED}, with {@link StayPut#NO_RETURN_SIGN} for a bat
     * and {@link StayPut#KEEP_SIGN} for a sign. {@code value} answers the synced value held under a data id, null when
     * none is held, which reads as the key's default for every key but the guardian's status; {@code equipped} answers
     * the stack held for a slot, null when none is.
     */
    public static int facts(Packet<?> spawn, IntFunction<@Nullable Object> value,
            Function<EntityEquipmentSlot, @Nullable ItemStack> equipped, MobDataIds ids) {
        if (!(spawn instanceof SPacketSpawnMob)) {
            return 0;
        }
        Class<? extends Entity> kind = EntityList.getClassFromID(((SPacketSpawnMob) spawn).getEntityType());
        String type = kind == null ? null : EntityList.getEntityStringFromClass(kind);
        if (type == null || !listed(type)) {
            return 0;
        }
        if (type.equals(GUARDIAN)) {
            Object status = value.apply(ids.guardianStatus);
            if (!(status instanceof Byte)) {
                return StayPut.LISTED | StayPut.KEEP_SIGN;
            }
            if (((Byte) status & ELDER) != 0) {
                return 0;
            }
        }
        int facts = type.equals(BAT) ? StayPut.LISTED | StayPut.NO_RETURN_SIGN : StayPut.LISTED;
        return carriesSign(type, value, equipped, ids) ? facts | StayPut.KEEP_SIGN : facts;
    }

    private static boolean carriesSign(String type, IntFunction<@Nullable Object> value,
            Function<EntityEquipmentSlot, @Nullable ItemStack> equipped, MobDataIds ids) {
        return named(value.apply(ids.customName))
                || (type.equals(ENDERMAN) && present(value.apply(ids.carriedBlock)))
                || holdsUnnaturalGear(gearProfile(type, value, ids), equipped);
    }

    private static String gearProfile(String type, IntFunction<@Nullable Object> value, MobDataIds ids) {
        return type.equals(SKELETON)
                ? SKELETON_PROFILES.getOrDefault(value.apply(ids.skeletonVariant), SKELETON)
                : type;
    }

    private static boolean named(@Nullable Object value) {
        return value instanceof String && !((String) value).isEmpty();
    }

    private static boolean present(@Nullable Object value) {
        return value instanceof Optional && ((Optional<?>) value).isPresent();
    }

    private static boolean holdsUnnaturalGear(String profile,
            Function<EntityEquipmentSlot, @Nullable ItemStack> equipped) {
        for (EntityEquipmentSlot slot : NaturalEquipment.PICKUP_SLOTS) {
            ItemStack stack = equipped.apply(slot);
            if (stack != null && !NaturalEquipment.isNaturalFor(profile, slot, stack)) {
                return true;
            }
        }
        return false;
    }
}
