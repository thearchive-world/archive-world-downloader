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

import com.google.common.collect.ImmutableList;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.embedded.EmbeddedChannel;
import it.unimi.dsi.fastutil.ints.IntSets;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.util.List;
import java.util.UUID;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.monster.EntityZombie;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.Packet;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.datasync.DataParameter;
import net.minecraft.network.datasync.DataSerializers;
import net.minecraft.network.datasync.EntityDataManager;
import net.minecraft.network.play.server.SPacketChat;
import net.minecraft.network.play.server.SPacketCollectItem;
import net.minecraft.network.play.server.SPacketDestroyEntities;
import net.minecraft.network.play.server.SPacketEntity;
import net.minecraft.network.play.server.SPacketEntityMetadata;
import net.minecraft.network.play.server.SPacketEntityStatus;
import net.minecraft.network.play.server.SPacketSetSlot;
import net.minecraft.network.play.server.SPacketSpawnMob;
import net.minecraft.network.play.server.SPacketSpawnObject;
import net.minecraft.network.play.server.SPacketWindowItems;
import net.minecraft.network.play.server.SPacketWindowProperty;
import net.minecraft.util.NonNullList;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.text.ChatType;
import net.minecraft.util.text.TextComponentString;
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
        TestRegistries.bootstrap();
    }

    @Test
    void anEntityEventReachesTheHeldRecord() {
        EntityPacketCapture capture = capture();
        holdZombie(capture, 1, 0.0f);
        SPacketEntityStatus death = entityEvent(1, (byte) 3);
        SPacketDestroyEntities removal = new SPacketDestroyEntities(1);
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
        SPacketDestroyEntities removal = new SPacketDestroyEntities(1);
        EmbeddedChannel channel = new EmbeddedChannel(new TestTee());

        runWhileActive(capture, () -> channel.writeInbound(removal));
        capture.removalPoll().run();

        assertFalse(capture.tracks(1), "the removal is judged whatever the range sampler's read of the client does");
        assertSame(removal, channel.readInbound(), "the removal is still delivered");
    }

    @Test
    void aThrowingStepStillDeliversThePacket() {
        EntityPacketCapture capture = capture();
        SPacketEntityStatus event = entityEvent(1, (byte) 3);
        EmbeddedChannel channel = new EmbeddedChannel(new TestTee() {
            @Override
            protected int entityId(SPacketEntityStatus packet) {
                throw new LinkageError("a step of the tee's own that fails");
            }
        });

        runWhileActive(capture, () -> assertDoesNotThrow(() -> channel.writeInbound(event),
                "no failure of the tee's own leaves the channel read"));

        assertSame(event, channel.readInbound(), "the packet the failing step read is still delivered");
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
            runWhileActive(capture, () -> channel.writeInbound(new SPacketDestroyEntities(1)));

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
        hold(capture, 7, 2);
        EmbeddedChannel channel = new EmbeddedChannel(new TestTee());

        runWhileActive(capture, () -> {
            channel.writeInbound(new SPacketCollectItem(7, DOWNLOADER, 1));
            channel.writeInbound(new SPacketSetSlot(0, 36, new ItemStack(Items.DIAMOND)));
            channel.writeInbound(new SPacketWindowItems(0,
                    NonNullList.from(ItemStack.EMPTY, new ItemStack(Items.DIAMOND))));
            channel.writeInbound(new SPacketSetSlot(-1, -1, ItemStack.EMPTY));
            channel.writeInbound(new SPacketDestroyEntities(7));
        });
        capture.removalPoll().run();

        assertEquals(1, capture.removalPoll().pickupDrops(),
                "the collector's own inventory updates stand between the take and the removal");
        assertEquals(0, capture.removalPoll().latePickupDrops());
        assertFalse(capture.tracks(7));
    }

    @Test
    void anyOtherPacketBetweenEndsIt() {
        List<Packet<?>> between = ImmutableList.of(
                new SPacketChat(new TextComponentString("hello"), ChatType.SYSTEM),
                new SPacketWindowProperty(0, 0, 100));
        for (Packet<?> other : between) {
            EntityPacketCapture capture = capture();
            hold(capture, 7, 2);
            EmbeddedChannel channel = new EmbeddedChannel(new TestTee());

            runWhileActive(capture, () -> {
                channel.writeInbound(new SPacketCollectItem(7, DOWNLOADER, 1));
                channel.writeInbound(other);
                channel.writeInbound(new SPacketDestroyEntities(7));
            });
            capture.removalPoll().run();

            String name = other.getClass().getSimpleName();
            assertEquals(0, capture.removalPoll().pickupDrops(), name + " ends the take right before");
            assertEquals(1, capture.removalPoll().latePickupDrops(), name + " leaves the late mark");
        }
    }

    @Test
    void theDataPacketReachesTheCountWithTheItemDataId() {
        EntityPacketCapture capture = capture();
        hold(capture, 7, 2);
        EmbeddedChannel channel = new EmbeddedChannel(new TestTee());

        runWhileActive(capture, () -> {
            channel.writeInbound(itemData(7, 10));
            channel.writeInbound(new SPacketCollectItem(7, DOWNLOADER, 7));
            channel.writeInbound(new SPacketChat(new TextComponentString("hello"), ChatType.SYSTEM));
            channel.writeInbound(new SPacketDestroyEntities(7));
        });
        capture.removalPoll().run();

        assertTrue(capture.tracks(7), "the stored count of 10 sets no mark for a take of 7");
        assertEquals(0, capture.removalPoll().latePickupDrops());
    }

    @Test
    void aThrowingCountReadStillRecordsTheValue() {
        EntityPacketCapture capture = capture();
        hold(capture, 7, 2);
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
        hold(capture, 7, 2);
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
            channel.writeInbound(new SPacketCollectItem(7, DOWNLOADER, 1));
            channel.writeInbound(new SPacketDestroyEntities(7));
            channel.writeInbound(new SPacketDestroyEntities(7));
        });
        capture.removalPoll().run();

        assertEquals(0, capture.removalPoll().pickupDrops(),
                "the removal whose note failed still ends the take for the next removal");
        assertEquals(1, capture.removalPoll().latePickupDrops(), "only the late mark is left");
    }

    @Test
    void aRemovalOfTwoIdsAfterTakeDropsOnlyTheTakenOne() {
        EntityPacketCapture capture = capture();
        hold(capture, 1, 2);
        hold(capture, 2, 2);
        EmbeddedChannel channel = new EmbeddedChannel(new TestTee());

        runWhileActive(capture, () -> {
            channel.writeInbound(new SPacketCollectItem(2, DOWNLOADER, 1));
            channel.writeInbound(new SPacketDestroyEntities(1, 2));
        });
        capture.removalPoll().run();

        assertFalse(capture.tracks(2), "the taken id is dropped");
        assertTrue(capture.tracks(1), "the other id in the same removal is kept");
        assertEquals(1, capture.removalPoll().pickupDrops());
        assertEquals(0, capture.removalPoll().latePickupDrops());
    }

    private static class TestTee extends ConnectionTee {
        @Override
        protected Channel channel(NetworkManager connection) {
            throw new UnsupportedOperationException("the test tee is never installed");
        }

        @Override
        protected int entityId(SPacketEntity move) {
            throw new UnsupportedOperationException("no move packet is sent to the test tee");
        }

        @Override
        protected short moveDeltaX(SPacketEntity move) {
            throw new UnsupportedOperationException("no move packet is sent to the test tee");
        }

        @Override
        protected short moveDeltaY(SPacketEntity move) {
            throw new UnsupportedOperationException("no move packet is sent to the test tee");
        }

        @Override
        protected short moveDeltaZ(SPacketEntity move) {
            throw new UnsupportedOperationException("no move packet is sent to the test tee");
        }

        @Override
        protected int entityId(SPacketEntityStatus event) {
            try {
                Field entityId = SPacketEntityStatus.class.getDeclaredField("entityId");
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
        PacketBuffer spawn = new PacketBuffer(Unpooled.buffer());
        spawn.writeVarInt(id);
        spawn.writeUniqueId(uuid);
        spawn.writeVarInt(EntityList.getID(EntityZombie.class));
        spawn.writeDouble(0.0);
        spawn.writeDouble(64.0);
        spawn.writeDouble(0.0);
        spawn.writeByte(0);
        spawn.writeByte(0);
        spawn.writeByte(0);
        spawn.writeShort(0);
        spawn.writeShort(0);
        spawn.writeShort(0);
        spawn.writeByte(255);
        capture.spawn(id, uuid, ChunkPos.asLong(0, 0), new EntityPos(0.0, 64.0, 0.0, 0f, 0f),
                decoded(new SPacketSpawnMob(), spawn));
        PacketBuffer data = new PacketBuffer(Unpooled.buffer());
        data.writeVarInt(id);
        try {
            EntityDataManager.writeEntries(ImmutableList.of(new EntityDataManager.DataEntry<>(
                    new DataParameter<>(HEALTH, DataSerializers.FLOAT), health)), data);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        capture.accept(decoded(new SPacketEntityMetadata(), data), IntSets.EMPTY_SET);
    }

    private static void hold(EntityPacketCapture capture, int id, int objectType) {
        UUID uuid = new UUID(1, id);
        PacketBuffer spawn = new PacketBuffer(Unpooled.buffer());
        spawn.writeVarInt(id);
        spawn.writeUniqueId(uuid);
        spawn.writeByte(objectType);
        spawn.writeDouble(0.0);
        spawn.writeDouble(64.0);
        spawn.writeDouble(0.0);
        spawn.writeByte(0);
        spawn.writeByte(0);
        spawn.writeInt(0);
        spawn.writeShort(0);
        spawn.writeShort(0);
        spawn.writeShort(0);
        capture.spawn(id, uuid, ChunkPos.asLong(0, 0), new EntityPos(0.0, 64.0, 0.0, 0f, 0f),
                decoded(new SPacketSpawnObject(), spawn));
    }

    private static SPacketEntityMetadata itemData(int id, int count) {
        PacketBuffer data = new PacketBuffer(Unpooled.buffer());
        data.writeVarInt(id);
        ItemStack stack = new ItemStack(Items.DIAMOND, count);
        try {
            EntityDataManager.writeEntries(ImmutableList.of(new EntityDataManager.DataEntry<>(
                    new DataParameter<>(ITEM_DATA, DataSerializers.ITEM_STACK), stack)), data);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return decoded(new SPacketEntityMetadata(), data);
    }

    private static SPacketEntityStatus entityEvent(int id, byte eventId) {
        return decoded(new SPacketEntityStatus(),
                new PacketBuffer(Unpooled.buffer().writeInt(id).writeByte(eventId)));
    }

    private static <T extends Packet<?>> T decoded(T packet, PacketBuffer buffer) {
        try {
            packet.readPacketData(buffer);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return packet;
    }

    private static EntityPacketCapture capture() {
        PlayerEntityIds players = new PlayerEntityIds();
        players.login(DOWNLOADER);
        return new EntityPacketCapture(false, new SendRangeEstimator(),
                new SendRangeSampler(System::nanoTime, false), OVERWORLD,
                EntityBudget.ofBytes(Long.MAX_VALUE), players, true);
    }
}
