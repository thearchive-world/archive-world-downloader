// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.parrot.Parrot;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.testsupport.EntityFixtures;
import world.thearchive.wdl.testsupport.HeadlessLevel;
import world.thearchive.wdl.testsupport.LogCapture;
import world.thearchive.wdl.testsupport.TestRegistries;

class ShoulderParrotsTest {
    private static final UUID PLAYER = UUID.fromString("7e2b4c90-1d5a-4f83-a6c2-5b9e0d3f7a18");
    private static final UUID OTHER_PLAYER = UUID.fromString("c3a81f5e-62d4-4b07-9e3a-14f6b8d2c590");

    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.frozen();
    }

    private static AABB playerBox() {
        return new AABB(0.0, 64.0, 0.0, 1.0, 66.0, 1.0);
    }

    private static Parrot parrot(@Nullable UUID owner) {
        Parrot parrot = new Parrot(EntityTypes.PARROT, HeadlessLevel.get());
        if (owner != null) {
            parrot.setTame(true, false);
            parrot.setOwnerReference(EntityReference.of(owner));
        }
        return parrot;
    }

    /** A parrot whose box (half a block wide) starts {@code clearance} blocks past the player box's east face. */
    private static Parrot parrotClearOfThePlayer(double clearance) {
        Parrot parrot = parrot(PLAYER);
        parrot.setPos(1.0 + clearance + 0.25, 64.0, 0.5);
        return parrot;
    }

    private static Function<Parrot, @Nullable CompoundTag> encodeCounting(AtomicInteger calls, CompoundTag tag) {
        return parrot -> {
            calls.incrementAndGet();
            return tag;
        };
    }

    @Test
    void theWatchBoxGrowsThePlayerBoxByTheMarginOnEverySide() {
        assertEquals(new AABB(-4.0, 60.0, -4.0, 5.0, 70.0, 5.0), ShoulderParrots.watchBox(playerBox()));
    }

    @Test
    void anOwnedParrotIsOwned() {
        assertTrue(ShoulderParrots.ownedBy(parrot(PLAYER), PLAYER));
    }

    @Test
    void anotherOwnersParrotIsNeverOffered() {
        assertFalse(ShoulderParrots.ownedBy(parrot(OTHER_PLAYER), PLAYER),
                "a same-color parrot of someone else's must never be taken for the one on this shoulder");
        assertTrue(ShoulderParrots.ownedBy(parrot(OTHER_PLAYER), OTHER_PLAYER));
    }

    @Test
    void aWildParrotIsNotOwned() {
        assertFalse(ShoulderParrots.ownedBy(parrot(null), PLAYER), "a wild parrot has no owner to read");
    }

    @Test
    void aDyingParrotIsNotOwned() {
        Parrot dying = parrot(PLAYER);
        dying.setHealth(0.0F);

        assertFalse(ShoulderParrots.ownedBy(dying, PLAYER));
    }

    @Test
    void aParrotWithinTheMarginIsTouching() {
        AABB watchBox = ShoulderParrots.watchBox(playerBox());

        assertTrue(ShoulderParrots.sightingOf(parrotClearOfThePlayer(3.9), watchBox, Level.OVERWORLD,
                parrot -> null).touching(), "under lag the client player has moved past where the climb was tested");
        assertFalse(ShoulderParrots.sightingOf(parrotClearOfThePlayer(4.1), watchBox, Level.OVERWORLD,
                parrot -> null).touching(), "and a parrot past the margin is not beside the player");
    }

    @Test
    void aParrotLeftBehindByTeleportIsNotTouching() {
        Parrot leftBehind = parrotClearOfThePlayer(0.5);
        AtomicInteger calls = new AtomicInteger();
        CompoundTag tag = EntityFixtures.entity("minecraft:parrot", leftBehind.getUUID());

        ShoulderWatch.Sighting sighting = ShoulderParrots.sightingOf(leftBehind,
                ShoulderParrots.watchBox(playerBox().move(64.0, 0.0, 0.0)), Level.OVERWORLD,
                encodeCounting(calls, tag));

        assertFalse(sighting.touching(), "its removal is the tracking range ending, not a climb");
        assertNull(sighting.tag());
        assertEquals(0, calls.get(), "so it is not encoded at all");
        assertTrue(ShoulderParrots.sightingOf(leftBehind, ShoulderParrots.watchBox(playerBox()), Level.OVERWORLD,
                encodeCounting(calls, tag)).touching(), "the same parrot beside the player before the teleport");
    }

    @Test
    void aTouchingLiveParrotCarriesItsTag() {
        Parrot kept = parrotClearOfThePlayer(0.5);
        CompoundTag tag = EntityFixtures.entity("minecraft:parrot", kept.getUUID());
        AtomicInteger calls = new AtomicInteger();

        ShoulderWatch.Sighting sighting = ShoulderParrots.sightingOf(kept, ShoulderParrots.watchBox(playerBox()),
                Level.NETHER, encodeCounting(calls, tag));

        assertSame(tag, sighting.tag());
        assertEquals(1, calls.get());
        assertEquals(kept.getUUID(), sighting.uuid());
        assertEquals(kept.getVariant().getId(), sighting.variant());
        assertFalse(sighting.dying());
        assertTrue(sighting.touching());
        assertEquals(Level.NETHER, sighting.dimension());
    }

    @Test
    void aSightingCarriesTheParrotsOwnVariant() {
        Parrot blue = parrotClearOfThePlayer(0.5);
        blue.load(TagValueInput.create(ProblemReporter.DISCARDING, TestRegistries.frozen(),
                PlayerTag.shoulderStandIn("minecraft:parrot", 1, PLAYER)));
        blue.setPos(1.75, 64.0, 0.5);

        assertEquals(1, ShoulderParrots.sightingOf(blue, ShoulderParrots.watchBox(playerBox()), Level.OVERWORLD,
                parrot -> null).variant());
    }

    @Test
    void aTouchingDyingParrotGivesNoTag() {
        Parrot dying = parrotClearOfThePlayer(0.5);
        dying.setHealth(0.0F);
        AtomicInteger calls = new AtomicInteger();

        ShoulderWatch.Sighting sighting = ShoulderParrots.sightingOf(dying, ShoulderParrots.watchBox(playerBox()),
                Level.OVERWORLD, encodeCounting(calls, new CompoundTag()));

        assertTrue(sighting.dying());
        assertTrue(sighting.touching());
        assertNull(sighting.tag(), "it died beside the player, it did not climb on");
        assertEquals(0, calls.get());
    }

    @Test
    void aThrowingEncodeGivesNoTag() {
        Parrot kept = parrotClearOfThePlayer(0.5);

        try (LogCapture captured = LogCapture.attach(ShoulderParrots.class.getName())) {
            ShoulderWatch.Sighting sighting = ShoulderParrots.sightingOf(kept,
                    ShoulderParrots.watchBox(playerBox()), Level.OVERWORLD, parrot -> {
                        throw new IllegalStateException("a modded save hook threw");
                    });

            assertNull(sighting.tag(), "a parrot that cannot be encoded is never bound, so its ground copy stays");
            assertTrue(sighting.touching());
            assertEquals(1, captured.count(), "and the throw is not swallowed silently");
        }
    }
}
