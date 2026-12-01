// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.channel.local.LocalChannel;
import it.unimi.dsi.fastutil.ints.IntSets;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ServerboundClientInformationPacket;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetDataPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetCursorItemPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ClientboundTakeItemEntityPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.VecDelta;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.impl.HopperLookupImpl;
import world.thearchive.wdl.adapter.impl.MobDataIds;
import world.thearchive.wdl.compat.bobby.BobbyChunkFilter;
import world.thearchive.wdl.core.EntityBudget;
import world.thearchive.wdl.core.EntityStreamEvent;
import world.thearchive.wdl.core.HopperCarts;
import world.thearchive.wdl.core.HopperLookup;
import world.thearchive.wdl.core.HopperRule;
import world.thearchive.wdl.core.ItemFacts;
import world.thearchive.wdl.core.PlayerEntityIds;
import world.thearchive.wdl.core.RemovalPoll;
import world.thearchive.wdl.core.SendRangeEstimator;
import world.thearchive.wdl.core.SendRangeSampler;
import world.thearchive.wdl.testsupport.Accepts;
import world.thearchive.wdl.testsupport.LogCapture;
import world.thearchive.wdl.testsupport.MenuFixtures;
import world.thearchive.wdl.testsupport.TestRegistries;

class ConnectionTeeTest {
    // Not the game's own health and item data ids, so production code that hard-coded either would find no value here.
    private static final int HEALTH = 40;
    private static final int ITEM_DATA = 41;
    private static final MobDataIds MOB_DATA_IDS = new MobDataIds(50, 51, 52, 53, 54, 55);
    private static final int OTHER_DATA = 42;
    private static final int DOWNLOADER = 100;
    private static final String OVERWORLD = "minecraft:overworld";
    private static final int SETTLE_RUNS = 20;

    @BeforeAll
    static void bootstrapVanillaStatics() {
        TestRegistries.frozen();
    }

    @Test
    void anEntityEventReachesTheHeldRecord() {
        EntityPacketCapture capture = capture();
        holdZombie(capture, 1, 0.0f);
        ClientboundEntityEventPacket death = entityEvent(1, (byte) 3);
        ClientboundRemoveEntitiesPacket removal = new ClientboundRemoveEntitiesPacket(1);
        EmbeddedChannel channel = new EmbeddedChannel(new TestTee());

        runWhileActive(capture, () -> {
            channel.writeInbound(death);
            channel.writeInbound(removal);
        });
        capture.removalPoll().run();

        assertFalse(capture.tracks(1), "the end event read off the channel marked the held record");
        assertSame(death, channel.readInbound(), "the tee delivers the entity event it read");
        assertSame(removal, channel.readInbound(), "the tee delivers the removal it read, after the event");
    }

    @Test
    void aRemovalIsJudgedWithNoClientPlayer() {
        EntityPacketCapture capture = capture();
        holdZombie(capture, 1, 0.0f);
        capture.onEntityEvent(1, (byte) 3);
        ClientboundRemoveEntitiesPacket removal = new ClientboundRemoveEntitiesPacket(1);
        EmbeddedChannel channel = new EmbeddedChannel(new TestTee());

        runWhileActive(capture, () -> channel.writeInbound(removal));
        capture.removalPoll().run();

        assertFalse(capture.tracks(1), "the removal is judged whatever the range sampler's read of the client does");
        assertSame(removal, channel.readInbound(), "the removal is still delivered");
    }

    @Test
    void aThrowingStepStillDeliversThePacket() {
        EntityPacketCapture capture = capture();
        ClientboundEntityEventPacket event = entityEvent(1, (byte) 3);
        EmbeddedChannel channel = new EmbeddedChannel(new TestTee() {
            @Override
            protected int entityId(ClientboundEntityEventPacket packet) {
                throw new LinkageError("a step of the tee's own that fails");
            }
        });

        runWhileActive(capture, () -> assertDoesNotThrow(() -> channel.writeInbound(event),
                "no failure of the tee's own leaves the channel read"));

        assertSame(event, channel.readInbound(), "the packet the failing step read is still delivered");
    }

    @Test
    void aThrowingBundledSubPacketStillRoutesTheRest() {
        EntityPacketCapture capture = capture();
        holdZombie(capture, 1, 0.0f);
        capture.onEntityEvent(1, (byte) 3);
        ClientboundBundlePacket bundle = new ClientboundBundlePacket(List.<Packet<? super ClientGamePacketListener>>of(
                entityEvent(2, (byte) 3), new ClientboundRemoveEntitiesPacket(1)));
        EmbeddedChannel channel = new EmbeddedChannel(new TestTee() {
            @Override
            protected int entityId(ClientboundEntityEventPacket packet) {
                throw new LinkageError("a step of the tee's own that fails");
            }
        });

        runWhileActive(capture, () -> channel.writeInbound(bundle));
        capture.removalPoll().run();

        assertFalse(capture.tracks(1), "the removal after the failing sub-packet is still routed");
    }

    @Test
    void aRemovalStillReachesTheRangeSampler() {
        EntityPacketCapture capture = capture();
        holdZombie(capture, 1, 0.0f);
        IllegalStateException ownFailure = new IllegalStateException("the health id could not be read");
        EmbeddedChannel channel = new EmbeddedChannel(new TestTee() {
            @Override
            protected int healthDataId() {
                throw ownFailure;
            }
        });

        try (LogCapture log = LogCapture.attach(ConnectionTee.class.getName())) {
            runWhileActive(capture, () -> channel.writeInbound(new ClientboundRemoveEntitiesPacket(1)));

            // Headless, the range sampler's read of the client singleton throws a NullPointerException, which the
            // routing catch logs; had the range sampler not run, the routing catch would have logged the removal arm's
            // failure.
            assertEquals(2, log.count(), "the removal arm's failure and the range sampler's failure are each logged");
            assertSame(ownFailure, log.thrown(0), "the removal arm's own catch logs its failure");
            assertInstanceOf(NullPointerException.class, log.thrown(1),
                    "the range sampler still ran after the removal arm failed");
        }
    }

    @Test
    void inventoryPacketsBetweenTakeAndRemovalKeepTheTake() {
        EntityPacketCapture capture = capture();
        hold(capture, 7, EntityTypes.ITEM);
        EmbeddedChannel channel = new EmbeddedChannel(new TestTee());

        runWhileActive(capture, () -> {
            channel.writeInbound(new ClientboundTakeItemEntityPacket(7, DOWNLOADER, 1));
            channel.writeInbound(new ClientboundContainerSetSlotPacket(0, 1, 36, new ItemStack(Items.STONE)));
            channel.writeInbound(new ClientboundContainerSetContentPacket(0, 2, List.of(new ItemStack(Items.STONE)),
                    ItemStack.EMPTY));
            channel.writeInbound(new ClientboundSetCursorItemPacket(ItemStack.EMPTY));
            channel.writeInbound(new ClientboundRemoveEntitiesPacket(7));
        });
        capture.removalPoll().run();

        assertEquals(1, capture.removalPoll().pickupDrops(),
                "the collector's own inventory updates stand between the take and the removal");
        assertEquals(0, capture.removalPoll().latePickupDrops());
        assertFalse(capture.tracks(7));
    }

    @Test
    void anyOtherPacketBetweenEndsIt() {
        List<Packet<?>> between = List.of(new ClientboundSystemChatPacket(Component.literal("hello"), false),
                new ClientboundContainerSetDataPacket(0, 0, 100));
        for (Packet<?> other : between) {
            EntityPacketCapture capture = capture();
            hold(capture, 7, EntityTypes.ITEM);
            EmbeddedChannel channel = new EmbeddedChannel(new TestTee());

            runWhileActive(capture, () -> {
                channel.writeInbound(new ClientboundTakeItemEntityPacket(7, DOWNLOADER, 1));
                channel.writeInbound(other);
                channel.writeInbound(new ClientboundRemoveEntitiesPacket(7));
            });
            capture.removalPoll().run();

            String name = other.getClass().getSimpleName();
            assertEquals(0, capture.removalPoll().pickupDrops(), name + " ends the take right before");
            assertEquals(1, capture.removalPoll().latePickupDrops(), name + " leaves the late mark");
        }
    }

    @Test
    void aBundledTakeAndRemovalAreJudgedPacketByPacket() {
        EntityPacketCapture capture = capture();
        hold(capture, 7, EntityTypes.ITEM);
        hold(capture, 8, EntityTypes.ITEM);
        ClientboundBundlePacket adjacent = new ClientboundBundlePacket(
                List.<Packet<? super ClientGamePacketListener>>of(
                        new ClientboundTakeItemEntityPacket(7, DOWNLOADER, 1), new ClientboundRemoveEntitiesPacket(7)));
        ClientboundBundlePacket apart = new ClientboundBundlePacket(
                List.<Packet<? super ClientGamePacketListener>>of(
                        new ClientboundTakeItemEntityPacket(8, DOWNLOADER, 1),
                        new ClientboundSystemChatPacket(Component.literal("hello"), false),
                        new ClientboundRemoveEntitiesPacket(8)));
        EmbeddedChannel channel = new EmbeddedChannel(new TestTee());

        runWhileActive(capture, () -> {
            channel.writeInbound(adjacent);
            channel.writeInbound(apart);
        });
        capture.removalPoll().run();

        assertEquals(1, capture.removalPoll().pickupDrops(), "a take and its removal side by side in a bundle");
        assertEquals(1, capture.removalPoll().latePickupDrops(), "another sub-packet between them ends the take");
        assertFalse(capture.tracks(7));
        assertFalse(capture.tracks(8));
    }

    @Test
    void theDataPacketReachesTheCountWithTheItemDataId() {
        EntityPacketCapture capture = capture();
        hold(capture, 7, EntityTypes.ITEM);
        EmbeddedChannel channel = new EmbeddedChannel(new TestTee());

        runWhileActive(capture, () -> {
            channel.writeInbound(itemData(7, 10));
            channel.writeInbound(new ClientboundTakeItemEntityPacket(7, DOWNLOADER, 7));
            channel.writeInbound(new ClientboundSystemChatPacket(Component.literal("hello"), false));
            channel.writeInbound(new ClientboundRemoveEntitiesPacket(7));
        });
        capture.removalPoll().run();

        assertTrue(capture.tracks(7), "the stored count of 10 sets no mark for a take of 7");
        assertEquals(0, capture.removalPoll().latePickupDrops());
    }

    @Test
    void aThrowingCountReadStillRecordsTheValue() {
        EntityPacketCapture capture = capture();
        hold(capture, 7, EntityTypes.ITEM);
        IllegalStateException ownFailure = new IllegalStateException("the item data id could not be read");
        EmbeddedChannel channel = new EmbeddedChannel(new TestTee() {
            @Override
            protected int itemDataId() {
                throw ownFailure;
            }
        });

        try (LogCapture log = LogCapture.attach(ConnectionTee.class.getName())) {
            runWhileActive(capture, () -> channel.writeInbound(itemData(7, 10)));

            assertEquals(1, log.count(), "only the data branch's own catch logs");
            assertTrue(log.rendered(0).contains("noting an item count failed"), log.rendered(0));
            assertSame(ownFailure, log.thrown(0));
        }
        assertNotNull(capture.syncedValue(7, ITEM_DATA), "the data packet's values are still recorded");
    }

    @Test
    void aThrowingRemovalNoteStillEndsTheTake() {
        EntityPacketCapture capture = capture();
        hold(capture, 7, EntityTypes.ITEM);
        EmbeddedChannel channel = new EmbeddedChannel(new TestTee() {
            private boolean failed;

            @Override
            protected int healthDataId() {
                if (!failed) {
                    failed = true;
                    throw new IllegalStateException("the health id could not be read");
                }
                return HEALTH;
            }
        });

        runWhileActive(capture, () -> {
            channel.writeInbound(new ClientboundTakeItemEntityPacket(7, DOWNLOADER, 1));
            channel.writeInbound(new ClientboundRemoveEntitiesPacket(7));
            channel.writeInbound(new ClientboundRemoveEntitiesPacket(7));
        });
        capture.removalPoll().run();

        assertEquals(0, capture.removalPoll().pickupDrops(),
                "the removal whose note failed still ends the take for the next removal");
        assertEquals(1, capture.removalPoll().latePickupDrops(), "only the late mark is left");
    }

    @Test
    void aRemovalOfTwoIdsAfterTakeDropsOnlyTheTakenOne() {
        EntityPacketCapture capture = capture();
        hold(capture, 1, EntityTypes.ITEM);
        hold(capture, 2, EntityTypes.ITEM);
        EmbeddedChannel channel = new EmbeddedChannel(new TestTee());

        runWhileActive(capture, () -> {
            channel.writeInbound(new ClientboundTakeItemEntityPacket(2, DOWNLOADER, 1));
            channel.writeInbound(new ClientboundRemoveEntitiesPacket(1, 2));
        });
        capture.removalPoll().run();

        assertFalse(capture.tracks(2), "the taken id is dropped");
        assertTrue(capture.tracks(1), "the other id in the same removal is kept");
        assertEquals(1, capture.removalPoll().pickupDrops());
        assertEquals(0, capture.removalPoll().latePickupDrops());
    }

    @Test
    void theRemovalsEventsAreAppendedAfterTheirMarkerIsQueued() {
        EntityPacketCapture capture = capture();
        holdAt(capture, 2, 0.5, 64.0, 0.5);
        MarkerTee tee = new MarkerTee();
        List<Boolean> heldAtQueue = new ArrayList<>();
        tee.atQueue = () -> {
            capture.removalPoll().run();
            heldAtQueue.add(capture.tracks(2));
        };
        EmbeddedChannel channel = new EmbeddedChannel(tee);

        runWhileActive(capture, () -> channel.writeInbound(new ClientboundRemoveEntitiesPacket(2)));
        capture.removalPoll().run();

        assertEquals(List.of(true), heldAtQueue,
                "the answered removal is not in the poll's queue yet when its marker is queued");
        assertFalse(capture.tracks(2), "once appended, the removal at a hopper is dropped");
        assertEquals(1, capture.removalPoll().hopperDrops());
    }

    @Test
    void oneMarkerAnswersEveryItemOfRemovalPacket() {
        EntityPacketCapture capture = capture();
        holdAt(capture, 1, 10.5, 64.0, 10.5);
        holdAt(capture, 2, 0.5, 64.0, 0.5);
        holdAt(capture, 3, -10.5, 64.0, -10.5);
        MarkerTee tee = new MarkerTee();
        EmbeddedChannel channel = new EmbeddedChannel(tee);

        runWhileActive(capture, () -> channel.writeInbound(new ClientboundRemoveEntitiesPacket(1, 2, 3)));
        capture.removalPoll().run();

        assertEquals(1, tee.queued.size(), "one marker for the whole packet");
        List<EntityStreamEvent> events = tee.queued.get(0);
        assertEquals(List.of(10.5, 0.5, -10.5),
                events.stream().map(event -> Objects.requireNonNull(event.facts()).x()).toList(),
                "in the packet's order");
        assertEquals(List.of(EntityStreamEvent.HOPPER_NONE, EntityStreamEvent.HOPPER_AT, EntityStreamEvent.HOPPER_NONE),
                events.stream().map(EntityStreamEvent::hopper).toList(), "each answered on its own position");
        assertTrue(capture.tracks(1));
        assertFalse(capture.tracks(2), "the item at the hopper is dropped");
        assertTrue(capture.tracks(3));
        assertEquals(1, capture.removalPoll().hopperDrops());
    }

    @Test
    void aThrowWhileQueueingAnswersNoHopperAndAppendsOnce() {
        EntityPacketCapture capture = capture();
        holdAt(capture, 1, 10.5, 64.0, 10.5);
        holdAt(capture, 2, 0.5, 64.0, 0.5);
        IllegalStateException ownFailure = new IllegalStateException("the marker could not be queued");
        MarkerTee tee = new MarkerTee();
        tee.queueFailure = ownFailure;
        EmbeddedChannel channel = new EmbeddedChannel(tee);
        ClientboundRemoveEntitiesPacket removal = new ClientboundRemoveEntitiesPacket(1, 2);

        try (LogCapture log = LogCapture.attach(ConnectionTee.class.getName())) {
            runWhileActive(capture, () -> channel.writeInbound(removal));

            // Headless, the range sampler's read of the client singleton throws next, which the routing catch logs.
            assertEquals(2, log.count(), "the removal arm's failure and the range sampler's failure are each logged");
            assertSame(ownFailure, log.thrown(0), "the removal arm's own catch logs its failure");
        }
        capture.removalPoll().run();

        List<EntityStreamEvent> events = tee.queued.get(0);
        assertEquals(List.of(EntityStreamEvent.HOPPER_NONE, EntityStreamEvent.HOPPER_NONE),
                events.stream().map(EntityStreamEvent::hopper).toList(), "no marker came, so no hopper");
        assertEquals(4, capture.removalPoll().polled(), "the two spawns and each removal once");
        assertEquals(0, capture.removalPoll().hopperDrops());
        assertEquals(0, capture.removalPoll().hopperTimeouts(), "nothing was left waiting");
        assertSame(removal, channel.readInbound(), "the removal is still delivered");
    }

    @Test
    void theRemovalIsStillForwarded() {
        EntityPacketCapture capture = capture();
        holdAt(capture, 2, 0.5, 64.0, 0.5);
        MarkerTee tee = new MarkerTee();
        EmbeddedChannel channel = new EmbeddedChannel(tee);
        ClientboundRemoveEntitiesPacket removal = new ClientboundRemoveEntitiesPacket(2);

        runWhileActive(capture, () -> channel.writeInbound(removal));

        assertEquals(1, tee.queued.size(), "the marker was queued");
        assertSame(removal, channel.readInbound(), "the removal is handed on after its marker");
    }

    @Test
    void aBundledRemovalGetsItsMarkerBeforeTheBundleIsForwarded() {
        EntityPacketCapture capture = capture();
        holdAt(capture, 1, 10.5, 64.0, 10.5);
        holdAt(capture, 2, 0.5, 64.0, 0.5);
        MarkerTee tee = new MarkerTee();
        EmbeddedChannel channel = new EmbeddedChannel(tee);
        List<Boolean> forwardedAtQueue = new ArrayList<>();
        tee.atQueue = () -> forwardedAtQueue.add(!channel.inboundMessages().isEmpty());
        ClientboundBundlePacket bundle = new ClientboundBundlePacket(List.<Packet<? super ClientGamePacketListener>>of(
                new ClientboundRemoveEntitiesPacket(1),
                new ClientboundSystemChatPacket(Component.literal("hello"), false),
                new ClientboundRemoveEntitiesPacket(2)));

        runWhileActive(capture, () -> channel.writeInbound(bundle));
        capture.removalPoll().run();

        assertEquals(List.of(false, false), forwardedAtQueue,
                "each removal sub-packet's marker is queued before the bundle is handed on");
        assertSame(bundle, channel.readInbound());
        assertFalse(capture.tracks(2), "the bundled item at the hopper is dropped");
        assertTrue(capture.tracks(1));
    }

    @Test
    void aRiseKeyHoldsTheOtherValuesOfItsOwnPacket() {
        EntityPacketCapture capture = capture();
        hold(capture, 7, EntityTypes.ITEM);
        hold(capture, 8, EntityTypes.ITEM);
        EmbeddedChannel channel = new EmbeddedChannel(new TestTee());

        runWhileActive(capture, () -> {
            channel.writeInbound(itemData(7, 1, false));
            channel.writeInbound(itemData(8, 1, true));
            channel.writeInbound(new ClientboundRemoveEntitiesPacket(8));
            channel.writeInbound(itemData(7, 2, true));
        });
        capture.removalPoll().run();

        assertEquals(1, capture.removalPoll().mergeDrops(),
                "the rise's key holds the other value the same packet changed, which the removed stack carries");
        assertFalse(capture.tracks(8), "the stack merged into the other leaves the download");
        assertTrue(capture.tracks(7));
    }

    @Test
    void theSeedTaskIsQueuedBeforeThePacketIsForwarded() {
        EntityPacketCapture capture = capture();
        holdAt(capture, 7, 0.5, 64.0, 0.5);
        SeedTee tee = new SeedTee();
        EmbeddedChannel channel = new EmbeddedChannel(tee);
        List<Boolean> forwardedAtQueue = new ArrayList<>();
        tee.schedule = seeded -> {
            forwardedAtQueue.add(!channel.inboundMessages().isEmpty());
            seeded.publishSeeds(List.of(seedAt(5, 0.5, 64.0, 0.5)), null);
            return true;
        };
        ClientboundSystemChatPacket first = chat();
        capture.requestSeeds();

        runWhileActive(capture, () -> {
            channel.writeInbound(first);
            channel.writeInbound(chat());
        });

        assertEquals(List.of(false), forwardedAtQueue, "one seed task, queued before its packet is handed on");
        assertSame(first, channel.readInbound());
        assertEquals(EntityStreamEvent.HOPPER_AT, removal(capture, 7).hopper(), "the published seed was adopted");
    }

    @Test
    void theSeedWindowOpensBeforeTheBundlesSubPackets() {
        EntityPacketCapture capture = capture();
        holdAt(capture, 7, 7.5, 64.0, 0.5);
        holdAt(capture, 8, 0.5, 64.0, 0.5);
        SeedTee tee = new SeedTee();
        EmbeddedChannel channel = new EmbeddedChannel(tee);
        ClientboundBundlePacket bundle = new ClientboundBundlePacket(List.<Packet<? super ClientGamePacketListener>>of(
                new ClientboundMoveEntityPacket.Pos(5, new VecDelta.Linear((short) (7 * 4096), (short) 0, (short) 0),
                        true)));
        capture.requestSeeds();

        runWhileActive(capture, () -> {
            channel.writeInbound(bundle);
            capture.publishSeeds(List.of(seedAt(5, 0.5, 64.0, 0.5)), null);
            channel.writeInbound(chat());
        });

        assertEquals(EntityStreamEvent.HOPPER_AT, removal(capture, 7).hopper(),
                "the bundled move came after the seed's read, so it was replayed onto the seed");
        assertEquals(EntityStreamEvent.HOPPER_PENDING, removal(capture, 8).hopper());
    }

    @Test
    void aRefusedSeedQueueCancelsTheWindow() {
        EntityPacketCapture capture = capture();
        holdAt(capture, 7, 0.5, 64.0, 0.5);
        SeedTee tee = new SeedTee();
        EmbeddedChannel channel = new EmbeddedChannel(tee);
        List<Boolean> answers = new ArrayList<>(List.of(false, true));
        tee.schedule = seeded -> {
            boolean queued = answers.remove(0);
            if (queued) {
                seeded.publishSeeds(List.of(seedAt(5, 0.5, 64.0, 0.5)), null);
            }
            return queued;
        };
        ClientboundSystemChatPacket first = chat();
        capture.requestSeeds();

        runWhileActive(capture, () -> {
            channel.writeInbound(first);
            channel.writeInbound(chat());
        });

        assertTrue(answers.isEmpty(), "the refused request was tried again at the next packet");
        assertSame(first, channel.readInbound(), "the packet whose seed task was refused is still delivered");
        assertEquals(EntityStreamEvent.HOPPER_AT, removal(capture, 7).hopper());
    }

    @Test
    void aThrowingSeedQueueCancelsTheWindowAndStillRoutesThePacket() {
        EntityPacketCapture capture = capture();
        holdZombie(capture, 1, 0.0f);
        holdAt(capture, 7, 0.5, 64.0, 0.5);
        IllegalStateException failure = new IllegalStateException("the seed task could not be queued");
        SeedTee tee = new SeedTee();
        EmbeddedChannel channel = new EmbeddedChannel(tee);
        List<Boolean> answers = new ArrayList<>(List.of(false, true));
        tee.schedule = seeded -> {
            if (!answers.remove(0)) {
                throw failure;
            }
            seeded.publishSeeds(List.of(seedAt(5, 0.5, 64.0, 0.5)), null);
            return true;
        };
        capture.requestSeeds();

        try (LogCapture log = LogCapture.attach(ConnectionTee.class.getName())) {
            runWhileActive(capture, () -> {
                channel.writeInbound(entityEvent(1, (byte) 3));
                channel.writeInbound(chat());
            });

            assertEquals(1, log.count(), "the failed queueing is logged");
            assertSame(failure, log.thrown(0));
        }
        capture.append(capture.onRemoval(new ClientboundRemoveEntitiesPacket(1), HEALTH, MOB_DATA_IDS, null));
        capture.removalPoll().run();

        assertFalse(capture.tracks(1), "the end event of the packet whose seed task failed was still routed");
        assertTrue(answers.isEmpty(), "the request was tried again at the next packet");
        assertEquals(EntityStreamEvent.HOPPER_AT, removal(capture, 7).hopper());
    }

    @Test
    void theRemovalCatchGivesUpEveryEvent() {
        EntityPacketCapture capture = capture();
        holdAt(capture, 1, 1.5, 64.0, 0.5);
        HopperRule rule = capture.hopperRule();
        HopperCarts carts = new HopperCarts();
        carts.spawned(9, 1L, OVERWORLD, 0.0, 64.0, 0.5);
        carts.moved(9, 1L, new double[] { 0.4, 64.0, 0.5 }, rule);
        MarkerTee tee = new MarkerTee();
        tee.beforeQueue = events -> events.forEach(event -> {
            ItemFacts facts = Objects.requireNonNull(event.facts());
            carts.openWaits(event, OVERWORLD, facts.x(), facts.y(), facts.z(), rule);
        });
        tee.queueFailure = new IllegalStateException("the marker could not be queued");
        EmbeddedChannel channel = new EmbeddedChannel(tee);

        runWhileActive(capture, () -> channel.writeInbound(new ClientboundRemoveEntitiesPacket(1)));
        EntityStreamEvent event = tee.queued.get(0).get(0);

        assertEquals(EntityStreamEvent.HOPPER_NONE, event.hopper(), "given up although its cart wait was open");
        carts.moved(9, 1L, new double[] { 1.2, 64.0, 0.5 }, rule);
        assertEquals(EntityStreamEvent.HOPPER_NONE, event.hopper(), "the wait closing afterward changes nothing");
    }

    @Test
    void anOutboundSettingsPacketRestarts() {
        assertTrue(keptAfterWriting(settingsPacket()), "the client's settings packet restarts the wait");
    }

    @Test
    void anotherOutboundPacketRestartsNothing() {
        assertFalse(keptAfterWriting(new ServerboundMovePlayerPacket.Pos(0.5, 64.0, 0.5, true, false)),
                "a movement packet restarts nothing, so the same steps drop the zombie");
    }

    @Test
    void aThrowAtTheSettingsPacketStillWritesIt() {
        LinkageError failure = new LinkageError("the restart could not be noted");
        EmbeddedChannel channel = new EmbeddedChannel(new TestTee() {
            @Override
            void settingsSent() {
                throw failure;
            }
        });
        ServerboundClientInformationPacket settings = settingsPacket();

        try (LogCapture log = LogCapture.attach(ConnectionTee.class.getName())) {
            assertDoesNotThrow(() -> channel.writeOutbound(settings), "no failure of the tee's own stops the write");

            assertEquals(1, log.count(), "the failure is logged once");
            assertSame(failure, log.thrown(0));
        }
        assertSame(settings, channel.readOutbound(), "the settings packet is still written");
    }

    @Test
    void aSettingsPacketWithNoActiveCaptureIsWritten() {
        assertNull(EntityPacketCapture.active(), "precondition: no capture is active");
        EmbeddedChannel channel = new EmbeddedChannel(new TestTee());
        ServerboundClientInformationPacket settings = settingsPacket();

        try (LogCapture log = LogCapture.attach(ConnectionTee.class.getName())) {
            channel.writeOutbound(settings);

            assertEquals(0, log.count(), "with no download running there is nothing to note and nothing fails");
        }
        assertSame(settings, channel.readOutbound(), "the settings packet is written");
    }

    @Test
    void theOpenInventorySignalStillFires() throws Exception {
        Field requested = OpenClickTracker.class.getDeclaredField("openInventoryRequested");
        requested.setAccessible(true);
        requested.setBoolean(null, false);
        EmbeddedChannel channel = new EmbeddedChannel(new TestTee());
        ServerboundPlayerCommandPacket command = openInventory(DOWNLOADER);
        try {
            channel.writeOutbound(command);

            assertTrue(requested.getBoolean(null), "the request to open the vehicle's inventory is signalled");
            assertSame(command, channel.readOutbound(), "and the packet is written");
        } finally {
            requested.setBoolean(null, false);
        }
    }

    @Test
    void anEmbeddedChannelIsPlaybackChannel() {
        assertTrue(ConnectionTee.isPlayback(new EmbeddedChannel()), "a playback connection is built on one");

        new ChannelTee(new EmbeddedChannel()).installInto(new Connection(PacketFlow.CLIENTBOUND));

        assertTrue(ConnectionTee.playbackChannel(), "the install records it");
    }

    @Test
    void aLocalChannelIsNot() {
        new ChannelTee(new EmbeddedChannel()).installInto(new Connection(PacketFlow.CLIENTBOUND));
        assertTrue(ConnectionTee.playbackChannel(), "precondition: the last install was on a playback channel");

        assertFalse(ConnectionTee.isPlayback(new LocalChannel()), "the integrated server's channel is no playback");

        new ChannelTee(new LocalChannel()).installInto(new Connection(PacketFlow.CLIENTBOUND));

        assertFalse(ConnectionTee.playbackChannel(), "the last install records its own channel");
    }

    @Test
    void anInstallThatThrowsBeforeItHasTheChannelRecordsNoPlayback() {
        new ChannelTee(new EmbeddedChannel()).installInto(new Connection(PacketFlow.CLIENTBOUND));
        assertTrue(ConnectionTee.playbackChannel(), "precondition: the last install was on a playback channel");

        try (LogCapture log = LogCapture.attach(ConnectionTee.class.getName())) {
            new TestTee().installInto(new Connection(PacketFlow.CLIENTBOUND));

            assertEquals(1, log.count(), "the failed install is logged");
        }
        assertFalse(ConnectionTee.playbackChannel(), "an install that never had its channel records none");
    }

    @Test
    void aContentsPacketIsDeliveredBeforeItsMarkerRuns() {
        ContentsClient client = new ContentsClient();
        ContentsSignal signal = new ContentsSignal(client.reads);
        ContentsTee tee = new ContentsTee(client.queue, new Accepts(true));
        EmbeddedChannel channel = new EmbeddedChannel(tee, client);
        ClientboundContainerSetContentPacket contents = contents(7);

        ContentsSignalTest.whileActive(signal, () -> {
            channel.writeInbound(contents);
            client.drain();
        });

        assertSame(contents, channel.readInbound(), "the contents packet is handed on");
        assertTrue(signal.isFilled(client.lastSet()), "its marker ran after the handler that filled the menu");
    }

    @Test
    void noMarkerIsQueuedWithTheSignalOff() {
        ContentsClient client = new ContentsClient();
        ContentsSignal signal = new ContentsSignal(client.reads);
        ContentsTee tee = new ContentsTee(client.queue, new Accepts(true));
        EmbeddedChannel channel = new EmbeddedChannel(tee, client);
        ContentsSignal.activate(signal);
        try {
            channel.writeInbound(contents(7));
            client.drain();
            assertTrue(signal.isFilled(client.lastSet()), "precondition: with the signal on the marker records");
            channel.readInbound();
        } finally {
            ContentsSignal.deactivate(signal);
        }
        tee.acceptingCalls = 0;
        tee.scheduleCalls = 0;
        ClientboundContainerSetContentPacket contents = contents(7);

        try (LogCapture log = LogCapture.attach(ConnectionTee.class.getName())) {
            channel.writeInbound(contents);

            assertEquals(1, client.queue.size(), "only the handler's stand-in was queued");
            client.drain();
            assertEquals(0, tee.scheduleCalls, "no marker was handed to the queue");
            assertEquals(0, tee.acceptingCalls, "and the connection's listener was not read");
            assertEquals(0, log.count(), "a game with no download logs nothing for a contents packet");
        }
        assertSame(contents, channel.readInbound(), "the contents packet is handed on");
    }

    @Test
    void noMarkerIsQueuedWithoutPlayListener() {
        ContentsClient client = new ContentsClient();
        ContentsSignal signal = new ContentsSignal(client.reads);
        ContentsTee tee = new ContentsTee(client.queue, null);
        EmbeddedChannel channel = new EmbeddedChannel(tee, client);
        ClientboundContainerSetContentPacket contents = contents(7);

        ContentsSignalTest.whileActive(signal, () -> channel.writeInbound(contents));

        assertEquals(0, tee.scheduleCalls, "with no play listener nothing is queued");
        assertSame(contents, channel.readInbound(), "the contents packet is handed on");
    }

    @Test
    void aMarkerOnClosedConnectionRecordsNothing() {
        ContentsClient client = new ContentsClient();
        ContentsSignal signal = new ContentsSignal(client.reads);
        Accepts accepts = new Accepts(false);
        EmbeddedChannel channel = new EmbeddedChannel(new ContentsTee(client.queue, accepts), client);

        ContentsSignalTest.whileActive(signal, () -> {
            channel.writeInbound(contents(7));
            client.drain();
        });

        assertFalse(signal.isFilled(client.lastSet()), "a closed connection's marker records nothing");
        assertEquals(1, accepts.calls(), "the marker asked the connection once");
    }

    @Test
    void aFailingQueueEscapesNothing() {
        assertQueueFailureEscapesNothing(() -> {
            throw new RejectedExecutionException("the client's queue is closed");
        });
    }

    @Test
    void anErrorFromTheQueueEscapesNothing() {
        assertQueueFailureEscapesNothing(() -> {
            throw new LinkageError("a queue step of the tee's own that fails");
        });
    }

    private static void assertQueueFailureEscapesNothing(Runnable scheduleFailure) {
        ContentsClient client = new ContentsClient();
        ContentsSignal signal = new ContentsSignal(client.reads);
        ContentsTee tee = new ContentsTee(client.queue, new Accepts(true));
        tee.scheduleFailure = scheduleFailure;
        EmbeddedChannel channel = new EmbeddedChannel(tee, client);
        ClientboundContainerSetContentPacket contents = contents(7);

        ContentsSignalTest.whileActive(signal, () -> assertDoesNotThrow(() -> channel.writeInbound(contents),
                "a marker that cannot be queued leaves the channel read"));

        assertSame(contents, channel.readInbound(), "the contents packet is handed on");
    }

    @Test
    void aBundledContentsPacketQueuesItsMarkerAfterTheBundle() {
        ContentsClient client = new ContentsClient();
        ContentsSignal signal = new ContentsSignal(client.reads);
        EmbeddedChannel channel = new EmbeddedChannel(
                new ContentsTee(client.queue, new Accepts(true)), client);
        ClientboundBundlePacket bundle = new ClientboundBundlePacket(
                List.<Packet<? super ClientGamePacketListener>>of(chat(), contents(7)));

        ContentsSignalTest.whileActive(signal, () -> {
            channel.writeInbound(bundle);
            client.drain();
        });

        assertSame(bundle, channel.readInbound(), "the bundle is handed on");
        assertTrue(signal.isFilled(client.lastSet()), "the bundled contents' marker ran after the bundle's handler");
    }

    private static boolean keptAfterWriting(Object message) {
        EntityPacketCapture capture = capture();
        holdZombieAt(capture, 7);
        long last = stay(capture);
        EmbeddedChannel channel = new EmbeddedChannel(new TestTee());

        runWhileActive(capture, () -> channel.writeOutbound(message));
        assertSame(message, channel.readOutbound(), "the tee writes the packet on");
        capture.append(capture.onRemoval(new ClientboundRemoveEntitiesPacket(7), HEALTH, MOB_DATA_IDS, null));
        times(capture, last);

        boolean kept = capture.tracks(7);
        assertEquals(kept ? 0 : 1, capture.removalPoll().stayPutDrops(), "a zombie no longer held was the rule's");
        return kept;
    }

    /** One poll run with a player to follow at the zombie's place and the rule's setting on. */
    private static void run(EntityPacketCapture capture) {
        RemovalPoll poll = capture.removalPoll();
        poll.setting(true);
        poll.player(0.5, 64.0, 0.5);
        poll.run();
    }

    /** Adopts an empty start read and stays past the wait; answers the last game time sent. */
    private static long stay(EntityPacketCapture capture) {
        capture.readSeeds(seeds -> {}, List::of);
        capture.adoptSeeds();
        long time = 1000L;
        for (; time <= 2820L; time += 20L) {
            capture.accept(new ClientboundSetTimePacket(time, Map.of()), IntSets.EMPTY_SET);
            run(capture);
        }
        return time - 20L;
    }

    /** Lets the hold and settle runs pass for a removal after {@code last}. */
    private static void times(EntityPacketCapture capture, long last) {
        for (long time = last + 20L; time <= last + 120L; time += 20L) {
            capture.accept(new ClientboundSetTimePacket(time, Map.of()), IntSets.EMPTY_SET);
            run(capture);
        }
        for (int i = 0; i < SETTLE_RUNS; i++) {
            run(capture);
        }
    }

    private static ServerboundClientInformationPacket settingsPacket() {
        return new ServerboundClientInformationPacket(ClientInformation.createDefault());
    }

    private static ServerboundPlayerCommandPacket openInventory(int playerId) {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        buffer.writeVarInt(playerId);
        buffer.writeEnum(ServerboundPlayerCommandPacket.Action.OPEN_INVENTORY);
        buffer.writeVarInt(0);
        return ServerboundPlayerCommandPacket.STREAM_CODEC.decode(buffer);
    }

    /** A tee installed on {@code installedOn}, whose pipeline has no packet handler, so the install adds nothing. */
    private static final class ChannelTee extends TestTee {
        private final Channel installedOn;

        ChannelTee(Channel installedOn) {
            this.installedOn = installedOn;
        }

        @Override
        protected Channel channel(Connection connection) {
            return installedOn;
        }
    }

    private static class TestTee extends ConnectionTee {
        @Override
        protected Channel channel(Connection connection) {
            throw new UnsupportedOperationException("the test tee has no channel");
        }

        @Override
        protected int entityId(ClientboundMoveEntityPacket move) {
            throw new UnsupportedOperationException("no move packet is sent to the test tee");
        }

        @Override
        protected int entityId(ClientboundEntityEventPacket event) {
            try {
                Field entityId = ClientboundEntityEventPacket.class.getDeclaredField("entityId");
                entityId.setAccessible(true);
                return entityId.getInt(event);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("could not read the entity event's id", e);
            }
        }

        @Override
        protected int healthDataId() {
            return HEALTH;
        }

        @Override
        protected int itemDataId() {
            return ITEM_DATA;
        }

        @Override
        protected MobDataIds mobDataIds() {
            return MOB_DATA_IDS;
        }
    }

    private static final class MarkerTee extends TestTee {
        private final List<List<EntityStreamEvent>> queued = new ArrayList<>();
        private Runnable atQueue = () -> {};
        private Consumer<List<EntityStreamEvent>> beforeQueue = events -> {};
        private @Nullable RuntimeException queueFailure;

        @Override
        @Nullable
        BooleanSupplier accepting(ChannelHandlerContext context) {
            return () -> true;
        }

        @Override
        void queueMarker(ChannelHandlerContext context, List<EntityStreamEvent> events, EntityPacketCapture capture) {
            beforeQueue.accept(events);
            queued.add(events);
            if (queueFailure != null) {
                throw queueFailure;
            }
            HopperMarker.queue(events, capture.hopperRule(), new OneOpenHopper(), Runnable::run);
            atQueue.run();
        }
    }

    private static final class SeedTee extends TestTee {
        private Predicate<EntityPacketCapture> schedule = seeded -> true;

        @Override
        protected int entityId(ClientboundMoveEntityPacket move) {
            try {
                Field entityId = ClientboundMoveEntityPacket.class.getDeclaredField("entityId");
                entityId.setAccessible(true);
                return entityId.getInt(move);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("could not read the move's id", e);
            }
        }

        @Override
        boolean scheduleSeeds(ChannelHandlerContext context, EntityPacketCapture capture) {
            return schedule.test(capture);
        }
    }

    private static final class ContentsTee extends TestTee {
        private final List<Runnable> queue;
        private final @Nullable BooleanSupplier accepts;
        private @Nullable Runnable scheduleFailure;
        private int acceptingCalls;
        private int scheduleCalls;

        ContentsTee(List<Runnable> queue, @Nullable BooleanSupplier accepts) {
            this.queue = queue;
            this.accepts = accepts;
        }

        @Override
        @Nullable
        BooleanSupplier accepting(ChannelHandlerContext context) {
            acceptingCalls++;
            return accepts;
        }

        @Override
        boolean scheduleContentsMarker(ChannelHandlerContext context, Runnable marker) {
            scheduleCalls++;
            if (scheduleFailure != null) {
                scheduleFailure.run();
            }
            queue.add(marker);
            return true;
        }
    }

    /**
     * Stands where the client's packet handler sits: for each contents packet it queues a stand-in for the client's
     * handler, which opens a menu with the packet's id, on the queue the tee's markers join.
     */
    private static final class ContentsClient extends ChannelInboundHandlerAdapter {
        private final List<Runnable> queue = new ArrayList<>();
        private final ContentsSignalTest.OpenMenu reads = new ContentsSignalTest.OpenMenu();
        private final List<AbstractContainerMenu> set = new ArrayList<>();

        @Override
        public void channelRead(ChannelHandlerContext context, Object message) {
            if (message instanceof ClientboundContainerSetContentPacket contents) {
                queueHandler(contents);
            } else if (message instanceof ClientboundBundlePacket bundle) {
                for (Packet<?> sub : bundle.subPackets()) {
                    if (sub instanceof ClientboundContainerSetContentPacket contents) {
                        queueHandler(contents);
                    }
                }
            }
            context.fireChannelRead(message);
        }

        private void queueHandler(ClientboundContainerSetContentPacket contents) {
            queue.add(() -> {
                AbstractContainerMenu menu = MenuFixtures.menu(contents.containerId());
                reads.menu = menu;
                set.add(menu);
            });
        }

        void drain() {
            for (int i = 0; i < queue.size(); i++) {
                queue.get(i).run();
            }
            queue.clear();
        }

        AbstractContainerMenu lastSet() {
            assertFalse(set.isEmpty(), "precondition: the client's handler ran and opened a menu");
            return set.get(set.size() - 1);
        }
    }

    private static final class OneOpenHopper implements HopperLookup {
        @Override
        public Block at(int x, int y, int z) {
            if (x == 0 && z == 0 && y == 63) {
                return Block.HOPPER_ENABLED;
            }
            return x == 0 && z == 0 && y == 64 ? Block.EMPTY : Block.UNLOADED;
        }

        @Override
        public String dimension() {
            return OVERWORLD;
        }

        @Override
        public boolean containerEntityIn(int x, int y, int z) {
            return false;
        }
    }

    private static void runWhileActive(EntityPacketCapture capture, Runnable body) {
        EntityPacketCapture.activate(capture);
        try {
            body.run();
        } finally {
            EntityPacketCapture.deactivate(capture);
        }
    }

    private static ClientboundContainerSetContentPacket contents(int containerId) {
        return new ClientboundContainerSetContentPacket(containerId, 1, List.of(new ItemStack(Items.STONE)),
                ItemStack.EMPTY);
    }

    private static void holdZombie(EntityPacketCapture capture, int id, float health) {
        UUID uuid = new UUID(1, id);
        capture.spawn(id, uuid, new ChunkPos(0, 0).pack(), new EntityPos(0.0, 64.0, 0.0, 0f, 0f),
                new ClientboundAddEntityPacket(id, uuid, 0.0, 64.0, 0.0, 0f, 0f, EntityTypes.ZOMBIE, 0, Vec3.ZERO,
                        0.0));
        capture.accept(new ClientboundSetEntityDataPacket(id,
                List.of(new SynchedEntityData.DataValue<>(HEALTH, EntityDataSerializers.FLOAT, health))),
                IntSets.EMPTY_SET);
    }

    private static void holdZombieAt(EntityPacketCapture capture, int id) {
        UUID uuid = new UUID(1, id);
        capture.accept(new ClientboundAddEntityPacket(id, uuid, 0.5, 64.0, 0.5, 0f, 0f, EntityTypes.ZOMBIE, 0,
                Vec3.ZERO, 0.0), IntSets.EMPTY_SET);
    }

    private static void hold(EntityPacketCapture capture, int id, EntityType<?> type) {
        UUID uuid = new UUID(1, id);
        capture.spawn(id, uuid, new ChunkPos(0, 0).pack(), new EntityPos(0.0, 64.0, 0.0, 0f, 0f),
                new ClientboundAddEntityPacket(id, uuid, 0.0, 64.0, 0.0, 0f, 0f, type, 0, Vec3.ZERO, 0.0));
    }

    private static void holdAt(EntityPacketCapture capture, int id, double x, double y, double z) {
        UUID uuid = new UUID(1, id);
        capture.spawn(id, uuid, new ChunkPos(0, 0).pack(), new EntityPos(x, y, z, 0f, 0f),
                new ClientboundAddEntityPacket(id, uuid, x, y, z, 0f, 0f, EntityTypes.ITEM, 0, Vec3.ZERO, 0.0));
    }

    private static ClientboundSetEntityDataPacket itemData(int id, int count, boolean otherValue) {
        return new ClientboundSetEntityDataPacket(id, List.of(
                new SynchedEntityData.DataValue<>(ITEM_DATA, EntityDataSerializers.ITEM_STACK,
                        new ItemStack(Items.STONE, count)),
                new SynchedEntityData.DataValue<>(OTHER_DATA, EntityDataSerializers.BOOLEAN, otherValue)));
    }

    private static ClientboundSetEntityDataPacket itemData(int id, int count) {
        return new ClientboundSetEntityDataPacket(id, List.of(new SynchedEntityData.DataValue<>(ITEM_DATA,
                EntityDataSerializers.ITEM_STACK, new ItemStack(Items.STONE, count))));
    }

    private static EntityPacketAccumulator.Seed seedAt(int id, double x, double y, double z) {
        return new EntityPacketAccumulator.Seed(id, OVERWORLD, x, y, z);
    }

    private static EntityStreamEvent removal(EntityPacketCapture capture, int id) {
        return Objects.requireNonNull(capture.noteRemoved(id, EntityStreamEvent.HEALTH_UNKNOWN, () -> true, 0.0, 0.0,
                0, MOB_DATA_IDS));
    }

    private static ClientboundSystemChatPacket chat() {
        return new ClientboundSystemChatPacket(Component.literal("hello"), false);
    }

    private static ClientboundEntityEventPacket entityEvent(int id, byte eventId) {
        return ClientboundEntityEventPacket.STREAM_CODEC
                .decode(new FriendlyByteBuf(Unpooled.buffer().writeInt(id).writeByte(eventId)));
    }

    private static EntityPacketCapture capture() {
        PlayerEntityIds players = new PlayerEntityIds();
        players.login(DOWNLOADER);
        return new EntityPacketCapture(false, new SendRangeEstimator(),
                new SendRangeSampler(System::nanoTime, false), OVERWORLD,
                EntityBudget.ofBytes(Long.MAX_VALUE), players, true, true,
                new HopperLookupImpl(BobbyChunkFilter.INACTIVE));
    }
}
