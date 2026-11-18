// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.embedded.EmbeddedChannel;
import it.unimi.dsi.fastutil.ints.IntSets;
import java.lang.reflect.Field;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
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
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ClientboundTakeItemEntityPacket;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.core.EntityBudget;
import world.thearchive.wdl.core.PlayerEntityIds;
import world.thearchive.wdl.core.SendRangeEstimator;
import world.thearchive.wdl.core.SendRangeSampler;
import world.thearchive.wdl.testsupport.LogCapture;
import world.thearchive.wdl.testsupport.TestRegistries;

class ConnectionTeeTest {
    // Not the game's own health and item data ids, so production code that hard-coded either would find no value here.
    private static final int HEALTH = 40;
    private static final int ITEM_DATA = 41;
    private static final int DOWNLOADER = 100;
    private static final String OVERWORLD = "minecraft:overworld";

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

    private static class TestTee extends ConnectionTee {
        @Override
        protected Channel channel(Connection connection) {
            throw new UnsupportedOperationException("the test tee is never installed");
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
    }

    private static void runWhileActive(EntityPacketCapture capture, Runnable body) {
        EntityPacketCapture.activate(capture);
        try {
            body.run();
        } finally {
            EntityPacketCapture.deactivate(capture);
        }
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

    private static void hold(EntityPacketCapture capture, int id, EntityType<?> type) {
        UUID uuid = new UUID(1, id);
        capture.spawn(id, uuid, new ChunkPos(0, 0).pack(), new EntityPos(0.0, 64.0, 0.0, 0f, 0f),
                new ClientboundAddEntityPacket(id, uuid, 0.0, 64.0, 0.0, 0f, 0f, type, 0, Vec3.ZERO, 0.0));
    }

    private static ClientboundSetEntityDataPacket itemData(int id, int count) {
        return new ClientboundSetEntityDataPacket(id, List.of(new SynchedEntityData.DataValue<>(ITEM_DATA,
                EntityDataSerializers.ITEM_STACK, new ItemStack(Items.STONE, count))));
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
                EntityBudget.ofBytes(Long.MAX_VALUE), players, true);
    }
}
