// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.animal.parrot.Parrot;
import net.minecraft.world.level.storage.TagValueInput;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.EntitySink;
import world.thearchive.wdl.adapter.PlayerIds;
import world.thearchive.wdl.testsupport.HeadlessLevel;
import world.thearchive.wdl.testsupport.TestRegistries;

class EntitySinkShoulderParrotTest {
    private static final UUID SERVER = UUID.fromString("5a0c3e7d-91b2-3f46-8d15-c2e7a9b04f61");
    private static final UUID SINGLEPLAYER = UUID.fromString("c41f9a62-07d3-4e58-b9a1-6e2d8f305c17");

    private static RegistryAccess.Frozen registries;

    private final EntitySink sink = new EntitySinkImpl();

    @BeforeAll
    static void bootstrapVanilla() {
        registries = TestRegistries.frozen();
    }

    private static Parrot namedPetOwnedBy(UUID owner) {
        Parrot parrot = new Parrot(EntityTypes.PARROT, HeadlessLevel.get());
        parrot.setTame(true, false);
        parrot.setOwnerReference(EntityReference.of(owner));
        parrot.setCustomName(Component.literal("Kiwi"));
        return parrot;
    }

    private static Parrot loaded(CompoundTag tag) {
        Parrot parrot = new Parrot(EntityTypes.PARROT, HeadlessLevel.get());
        parrot.load(TagValueInput.create(ProblemReporter.DISCARDING, registries, tag));
        return parrot;
    }

    @Test
    void aBoundTagKeepsItsName() {
        Parrot kiwi = namedPetOwnedBy(SERVER);
        kiwi.discard();

        CompoundTag tag = sink.encodeShoulderParrot(kiwi, registries, null);

        assertNotNull(tag, "the client removed the parrot as it climbed on, and the tag is taken after that");
        assertEquals("minecraft:parrot", tag.getStringOr("id", ""), "a shoulder entry loads by its id");
        Parrot back = loaded(tag);
        Component name = back.getCustomName();
        assertNotNull(name);
        assertEquals("Kiwi", name.getString());
        assertTrue(back.isTame());
        EntityReference<?> owner = back.getOwnerReference();
        assertNotNull(owner);
        assertEquals(SERVER, owner.getUUID(), "with no ids to move, the owner is saved as captured");
        assertEquals(kiwi.getUUID(), back.getUUID(), "and it is the same parrot");
    }

    @Test
    void aBoundTagIsOwnedBySingleplayerIdOnOfflineServer() {
        CompoundTag tag = sink.encodeShoulderParrot(namedPetOwnedBy(SERVER), registries,
                new PlayerIds(SERVER, SINGLEPLAYER));

        assertNotNull(tag);
        assertEquals(Optional.of(SINGLEPLAYER), tag.read("Owner", UUIDUtil.CODEC),
                "a parrot that reaches the world from this tag stays the player's in singleplayer");
    }

    @Test
    void aTypeThatDoesNotSerializeEncodesNothing() {
        assertNull(sink.encodeShoulderParrot(new LightningBolt(EntityTypes.LIGHTNING_BOLT, HeadlessLevel.get()),
                registries, null));
    }
}
