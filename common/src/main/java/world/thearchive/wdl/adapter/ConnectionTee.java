// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import com.google.common.collect.ImmutableList;
import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.ChannelPromise;
import io.netty.channel.embedded.EmbeddedChannel;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import java.util.List;
import java.util.function.BooleanSupplier;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ServerboundClientInformationPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.adapter.impl.MobDataIds;
import world.thearchive.wdl.core.EntityStreamEvent;

/**
 * Runs on the Netty event-loop thread (the world state is applied later, on the main thread), so it treats each packet
 * as the source of truth at tee time and reads only the fully-materialized packet value objects, apart from
 * {@code ClientQueue}'s reads of the client's queue and the connection's listener and its queueing of a task on that
 * queue. It feeds what it reads to the active capture on this same thread, and the capture keeps its own state for the
 * main thread to read. An item stack in a data packet is mutable, so its count is read before the packet is handed on,
 * and so before the main thread can change the stack. {@link #healthDataId}, {@link #itemDataId} and
 * {@link #mobDataIds} answer the game's constant data ids, which the loader's tee reads once, when it is built. On a
 * playback channel {@link #write} can run on another thread than the inbound side.
 */
public abstract class ConnectionTee extends ChannelDuplexHandler {
    private static final Logger LOGGER = LogManager.getLogger(ConnectionTee.class);
    private static final String NAME = "wdl_connection_tee";

    private static volatile boolean transferSignal;

    private static volatile boolean installedOnPlayback;

    static void signalTransfer() {
        transferSignal = true;
    }

    /**
     * Main side: consume the transfer signal; also cleared at capture start so a signal raised between downloads (any
     * download kind, entity capture on or off) never kills the next one's first tick.
     */
    public static boolean consumeTransferSignal() {
        if (!transferSignal) {
            return false;
        }
        transferSignal = false;
        return true;
    }

    /** Capture start: discard any signal raised while no download was running. */
    public static void clearTransferSignal() {
        transferSignal = false;
    }

    protected abstract Channel channel(Connection connection);

    protected abstract int entityId(ClientboundMoveEntityPacket move);

    protected abstract short moveDeltaX(ClientboundMoveEntityPacket move);

    protected abstract short moveDeltaY(ClientboundMoveEntityPacket move);

    protected abstract short moveDeltaZ(ClientboundMoveEntityPacket move);

    protected abstract int entityId(ClientboundEntityEventPacket event);

    protected abstract int healthDataId();

    protected abstract int itemDataId();

    protected abstract MobDataIds mobDataIds();

    /**
     * Insert this tee into {@code connection}'s pipeline before {@code "packet_handler"}, once, and record whether the
     * connection is a playback channel.
     */
    protected final void installInto(Connection connection) {
        boolean playback = false;
        try {
            Channel channel = channel(connection);
            playback = isPlayback(channel);
            ChannelPipeline pipeline = channel.pipeline();
            if (pipeline.get("packet_handler") == null || pipeline.get(NAME) != null) {
                return;
            }
            pipeline.addBefore("packet_handler", NAME, this);
            LOGGER.info("connection tee installed on the play connection");
        } catch (RuntimeException e) {
            LOGGER.warn("could not install the connection tee", e);
        } finally {
            installedOnPlayback = playback;
        }
    }

    /**
     * A replay mod can build its playback connection on an embedded channel; no connection the game builds to a real or
     * integrated server is one.
     */
    static boolean isPlayback(Channel channel) {
        return channel instanceof EmbeddedChannel;
    }

    /** Whether the connection of the last install is a playback channel. */
    public static boolean playbackChannel() {
        return installedOnPlayback;
    }

    @Override
    public void channelRead(ChannelHandlerContext context, Object message) {
        EntityPacketCapture capture = EntityPacketCapture.active();
        if (capture != null && message instanceof Packet<?>) {
            Packet<?> packet = (Packet<?>) message;
            try {
                route(context, packet, capture);
            } catch (Throwable e) {
                LOGGER.warn("connection tee inspection failed (the packet is still delivered)", e);
            }
        }
        context.fireChannelRead(message);
        // Only after the packet has gone on: the client has then run its handler or queued it, so the marker queued
        // here runs after the handler.
        try {
            queueContentsMarkers(context, message);
        } catch (Throwable e) {
            LOGGER.warn("connection tee: queueing a contents marker failed (the packet is still delivered, and its "
                    + "open does not count as filled)", e);
        }
    }

    /**
     * The packet names the PLAYER, not the vehicle ({@code ServerboundPlayerCommandPacket} is constructed from the
     * sending entity), and this runs on the Netty event loop where no world state may be read, so it only raises a
     * signal and {@link OpenClickTracker} stamps the vehicle on the main thread.
     */
    @Override
    public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) throws Exception {
        if (message instanceof ServerboundPlayerCommandPacket
                && ((ServerboundPlayerCommandPacket) message)
                        .getAction() == ServerboundPlayerCommandPacket.Action.OPEN_INVENTORY) {
            OpenClickTracker.signalOpenInventoryRequest();
        }
        if (message instanceof ServerboundClientInformationPacket) {
            try {
                settingsSent();
            } catch (Throwable e) {
                LOGGER.warn("connection tee: noting the client's settings packet failed (the packet is still sent)", e);
            }
        }
        super.write(context, message, promise);
    }

    void settingsSent() {
        EntityPacketCapture capture = EntityPacketCapture.active();
        if (capture != null) {
            capture.noteRestart();
        }
    }

    @Nullable
    BooleanSupplier accepting(ChannelHandlerContext context) {
        return ClientQueue.accepting(context);
    }

    void queueMarker(ChannelHandlerContext context, List<EntityStreamEvent> events, EntityPacketCapture capture) {
        HopperMarker.queue(context, events, capture.hopperRule(), capture.hopperLookup());
    }

    boolean scheduleSeeds(ChannelHandlerContext context, EntityPacketCapture capture) {
        return ClientQueue.schedule(context, capture::readSeeds);
    }

    boolean scheduleContentsMarker(ChannelHandlerContext context, Runnable marker) {
        return ClientQueue.schedule(context, marker);
    }

    private void queueContentsMarkers(ChannelHandlerContext context, Object message) {
        ContentsSignal signal = ContentsSignal.active();
        if (signal == null) {
            return;
        }
        if (message instanceof ClientboundContainerSetContentPacket) {
            ClientboundContainerSetContentPacket contents = (ClientboundContainerSetContentPacket) message;
            queueContentsMarker(context, signal, contents.getContainerId());
        }
    }

    private void queueContentsMarker(ChannelHandlerContext context, ContentsSignal signal, int containerId) {
        BooleanSupplier accepts = accepting(context);
        if (accepts != null) {
            scheduleContentsMarker(context, new ContentsMarker(signal, accepts, containerId));
        }
    }

    private void route(ChannelHandlerContext context, Packet<?> packet, EntityPacketCapture capture) {
        // The seed task queued here runs on the client thread before this packet.
        if (capture.openSeedWindow()) {
            boolean queued = false;
            try {
                queued = scheduleSeeds(context, capture);
            } catch (Throwable e) {
                LOGGER.warn("connection tee: queueing the hopper cart seed task failed (tried again next packet)", e);
            } finally {
                if (!queued) {
                    capture.cancelSeedWindow();
                }
            }
        }
        capture.adoptSeeds();
        routeOne(context, packet, capture, IntSets.EMPTY_SET);
    }

    private void routeOne(ChannelHandlerContext context, Packet<?> packet, EntityPacketCapture capture,
            IntSet bundleNamedIds) {
        capture.noteAdjacency(packet);
        if (packet instanceof ClientboundMoveEntityPacket) {
            ClientboundMoveEntityPacket move = (ClientboundMoveEntityPacket) packet;
            // A relative move's entity id has no public getter, so the capture cannot read it.
            capture.onMove(entityId(move), moveDeltaX(move), moveDeltaY(move), moveDeltaZ(move), move);
        } else if (packet instanceof ClientboundEntityEventPacket) {
            ClientboundEntityEventPacket event = (ClientboundEntityEventPacket) packet;
            capture.onEntityEvent(entityId(event), event.getEventId());
        } else if (packet instanceof ClientboundRemoveEntitiesPacket) {
            ClientboundRemoveEntitiesPacket remove = (ClientboundRemoveEntitiesPacket) packet;
            List<EntityStreamEvent> events = ImmutableList.of();
            boolean appending = false;
            try {
                events = capture.onRemoval(remove, healthDataId(), mobDataIds(), accepting(context));
                if (anyPending(events)) {
                    queueMarker(context, events, capture);
                }
                appending = true;
                capture.append(events);
            } catch (Throwable e) {
                LOGGER.warn("connection tee: noting a removal for the removal rules failed "
                        + "(the range sampler still gets it)", e);
                for (EntityStreamEvent event : events) {
                    event.giveUp();
                }
                if (!appending) {
                    capture.append(events);
                }
            }
            capture.noteOtherPacket();
            capture.accept(remove, bundleNamedIds);
        } else if (packet instanceof ClientboundSetEntityDataPacket) {
            ClientboundSetEntityDataPacket synced = (ClientboundSetEntityDataPacket) packet;
            capture.accept(synced, bundleNamedIds);
            try {
                capture.onServerCount(synced, itemDataId());
            } catch (Throwable e) {
                LOGGER.warn("connection tee: noting an item count failed (the packet is still delivered)", e);
            }
        } else {
            capture.accept(packet, bundleNamedIds);
        }
    }

    private static boolean anyPending(List<EntityStreamEvent> events) {
        for (EntityStreamEvent event : events) {
            if (event.markerPending()) {
                return true;
            }
        }
        return false;
    }
}
