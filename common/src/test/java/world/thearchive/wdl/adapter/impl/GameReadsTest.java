// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.mojang.authlib.GameProfile;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.MultiPlayerLevel;
import net.minecraft.util.profiling.ActiveProfiler;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.LevelType;
import net.minecraft.world.level.dimension.DimensionType;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.SeededMob;
import world.thearchive.wdl.testsupport.TestRegistries;

class GameReadsTest {
    @Test
    void aMobTheClientHasRemovedIsLeftOutAndOneDyingIsKept() {
        TestRegistries.bootstrap();
        Minecraft client = headlessClient();
        MultiPlayerLevel level = new MultiPlayerLevel(
                new ClientPacketListener(client, null, null, new GameProfile(UUID.randomUUID(), "wdl-test")),
                new LevelSettings(0L, GameType.SURVIVAL, false, false, LevelType.NORMAL), DimensionType.field_18954,
                Difficulty.NORMAL, new ActiveProfiler());
        client.level = level;
        Zombie standing = new Zombie(level);
        Zombie dying = new Zombie(level);
        dying.setHealth(0.0F);
        Zombie removed = new Zombie(level);
        removed.remove();
        level.field_4541.add(standing);
        level.field_4541.add(removed);
        level.field_4541.add(dying);

        List<Integer> ids = new ArrayList<>();
        for (SeededMob mob : GameReads.mobsInView(client)) {
            ids.add(mob.id());
        }

        List<Integer> expected = new ArrayList<>();
        expected.add(standing.getId());
        expected.add(dying.getId());
        assertEquals(expected, ids);
    }

    private static Minecraft headlessClient() {
        try {
            Class<?> unsafe = Class.forName("sun.misc.Unsafe");
            Field theUnsafe = unsafe.getDeclaredField("theUnsafe");
            theUnsafe.setAccessible(true);
            return (Minecraft) unsafe.getMethod("allocateInstance", Class.class)
                    .invoke(theUnsafe.get(null), Minecraft.class);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("could not allocate a headless client", e);
        }
    }
}
