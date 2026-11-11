// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import com.mojang.logging.LogUtils;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.parrot.Parrot;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/** The reads of a live parrot that feed {@link ShoulderWatch}. */
final class ShoulderParrots {
    private static final Logger LOGGER = LogUtils.getLogger();

    static final double TOUCH_MARGIN = 4.0;

    private ShoulderParrots() {}

    static AABB watchBox(AABB playerBox) {
        return playerBox.inflate(TOUCH_MARGIN);
    }

    static boolean ownedBy(Parrot parrot, UUID player) {
        if (parrot.isDeadOrDying()) {
            return false;
        }
        EntityReference<LivingEntity> owner = parrot.getOwnerReference();
        return owner != null && owner.getUUID().equals(player);
    }

    /**
     * The client is sent the same removal when a parrot leaves tracking range as when it climbs on, so the touch test
     * against the player's box this tick is what tells a parrot left behind by a teleport from one on the shoulder.
     */
    static ShoulderWatch.Sighting sightingOf(Parrot kept, AABB watchBox, ResourceKey<Level> dimension,
            Function<Parrot, @Nullable CompoundTag> encode) {
        boolean dying = kept.isDeadOrDying();
        boolean touching = kept.getBoundingBox().intersects(watchBox);
        CompoundTag tag = null;
        if (touching && !dying) {
            try {
                tag = encode.apply(kept);
            } catch (RuntimeException e) {
                LOGGER.warn("could not encode parrot {} as it vanished beside the player, so a climb onto the "
                        + "shoulder is not matched to it", kept.getUUID(), e);
            }
        }
        return new ShoulderWatch.Sighting(kept.getUUID(), kept.getVariant().getId(), dying, touching, tag, dimension);
    }
}
