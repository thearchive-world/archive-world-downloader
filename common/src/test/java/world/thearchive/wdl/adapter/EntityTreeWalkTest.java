// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.testsupport.EntityFixtures;

class EntityTreeWalkTest {
    private static final UUID CARRIER = UUID.fromString("6b1d5f2c-9a30-4e11-b8c7-5d0e3a71f402");
    private static final UUID MOUNT = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");

    @Test
    void everyNodeOfTheTreeIsIndexedByItsOwnUuid() {
        CompoundTag mount = EntityFixtures.entity("minecraft:mule", MOUNT);
        CompoundTag tree = EntityFixtures.entityCarrying(EntityFixtures.entity("minecraft:minecart", CARRIER), mount);

        Map<UUID, CompoundTag> nodes = EntityTreeWalk.byUuid(tree);

        assertEquals(2, nodes.size(), "the record is a set of entities, not one entity");
        assertSame(tree, nodes.get(CARRIER), "the root is a node of its own record");
        assertSame(mount, nodes.get(MOUNT),
                "and a passenger is indexed as the node inside the tree, so writing to it writes into the record");
    }

    @Test
    void aNodeWithNoReadableUuidIsNotIndexedAndDoesNotHideItsPassengers() {
        CompoundTag mount = EntityFixtures.entity("minecraft:mule", MOUNT);
        CompoundTag tree = EntityFixtures.entityCarrying(
                EntityFixtures.entityWithShortUuid("minecraft:minecart", 1, 2), mount);

        Map<UUID, CompoundTag> nodes = EntityTreeWalk.byUuid(tree);

        assertEquals(1, nodes.size(), "a tag whose UUID does not decode is not one we wrote, so it keys nothing");
        assertFalse(nodes.containsValue(tree), "the unreadable root is absent");
        assertTrue(nodes.containsKey(MOUNT), "and the walk still descends past it to the node that does decode");
    }

    private static final UUID RIDER = UUID.fromString("3c5e8a14-27b9-4f60-9d13-a8e4f2b07c51");

    private static CompoundTag carrierWithMountAndRider() {
        CompoundTag mount = EntityFixtures.entityCarrying(EntityFixtures.entity("minecraft:mule", MOUNT),
                EntityFixtures.entity("minecraft:parrot", RIDER));
        return EntityFixtures.entityCarrying(EntityFixtures.entity("minecraft:minecart", CARRIER), mount);
    }

    @Test
    void removePassengerReturnsTrueOnHit() {
        CompoundTag tree = carrierWithMountAndRider();

        assertTrue(EntityTreeWalk.removePassenger(tree, RIDER), "a passenger two levels down");
        assertEquals(Set.of(CARRIER, MOUNT), EntityTreeWalk.byUuid(tree).keySet());

        assertTrue(EntityTreeWalk.removePassenger(tree, MOUNT), "and one directly under the root");
        assertEquals(Set.of(CARRIER), EntityTreeWalk.byUuid(tree).keySet());
    }

    @Test
    void removePassengerLeavesTreeUnchangedOnMiss() {
        CompoundTag tree = carrierWithMountAndRider();
        CompoundTag before = tree.copy();

        assertFalse(EntityTreeWalk.removePassenger(tree, UUID.fromString("91d0b6f2-4a3e-4c78-b5e9-0f62c1d7a384")));
        assertFalse(EntityTreeWalk.removePassenger(tree, CARRIER), "the root is no passenger of itself");
        assertEquals(before, tree);
    }
}
