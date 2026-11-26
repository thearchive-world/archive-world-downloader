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
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.entity.monster.EntityGuardian;
import net.minecraft.entity.monster.EntityZombie;
import net.minecraft.profiler.Profiler;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.SeededMob;
import world.thearchive.wdl.testsupport.TestRegistries;

class GameReadsTest {
    @Test
    void aMobTheClientHasRemovedIsLeftOutAndOneDyingIsKept() {
        TestRegistries.bootstrap();
        Minecraft client = headlessClient();
        WorldClient level = new WorldClient(
                new NetHandlerPlayClient(null, null, null, new GameProfile(UUID.randomUUID(), "wdl-test")),
                new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.DEFAULT), 0, EnumDifficulty.NORMAL,
                new Profiler());
        client.world = level;
        EntityZombie standing = new EntityZombie(level);
        EntityZombie dying = new EntityZombie(level);
        dying.setHealth(0.0F);
        EntityZombie removed = new EntityZombie(level);
        removed.setDead();
        level.loadedEntityList.add(standing);
        level.loadedEntityList.add(removed);
        level.loadedEntityList.add(dying);

        List<Integer> ids = new ArrayList<>();
        for (SeededMob mob : GameReads.mobsInView(client)) {
            ids.add(mob.id());
        }

        List<Integer> expected = new ArrayList<>();
        expected.add(standing.getEntityId());
        expected.add(dying.getEntityId());
        assertEquals(expected, ids);
    }

    @Test
    void anElderGuardianIsLeftOut() {
        TestRegistries.bootstrap();
        Minecraft client = headlessClient();
        WorldClient level = new WorldClient(
                new NetHandlerPlayClient(null, null, null, new GameProfile(UUID.randomUUID(), "wdl-test")),
                new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.DEFAULT), 0, EnumDifficulty.NORMAL,
                new Profiler());
        client.world = level;
        EntityGuardian plain = new EntityGuardian(level);
        EntityGuardian elder = new EntityGuardian(level);
        elder.setElder(true);
        level.loadedEntityList.add(plain);
        level.loadedEntityList.add(elder);

        List<Integer> ids = new ArrayList<>();
        for (SeededMob mob : GameReads.mobsInView(client)) {
            ids.add(mob.id());
        }

        List<Integer> expected = new ArrayList<>();
        expected.add(plain.getEntityId());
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
