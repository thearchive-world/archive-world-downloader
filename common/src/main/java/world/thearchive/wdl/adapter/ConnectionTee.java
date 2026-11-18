// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.ChannelPromise;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.Packet;
import net.minecraft.network.play.client.CPacketEntityAction;
import net.minecraft.network.play.server.SPacketDestroyEntities;
import net.minecraft.network.play.server.SPacketEntity;
import net.minecraft.network.play.server.SPacketEntityMetadata;
import net.minecraft.network.play.server.SPacketEntityStatus;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Runs on the Netty event-loop thread (the world state is applied later, on the main thread), so it treats each packet
 * as the source of truth at tee time and reads only the fully-materialized packet value objects. It feeds what it reads
 * to the active capture on this same thread, and the capture keeps its own state for the main thread to read. An item
 * stack in a data packet is mutable, so its count is read before the packet is handed on, and so before the main thread
 * can change the stack. {@link #healthDataId} and {@link #itemDataId} answer the game's constant data ids, which the
 * loader's tee reads once, when it is built.
 */
public abstract class ConnectionTee extends ChannelDuplexHandler {
    private static final Logger LOGGER = LogManager.getLogger(ConnectionTee.class);
    private static final String NAME = "wdl_connection_tee";

    private static volatile boolean transferSignal;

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

    protected abstract Channel channel(NetworkManager connection);

    protected abstract int entityId(SPacketEntity move);

    protected abstract short moveDeltaX(SPacketEntity move);

    protected abstract short moveDeltaY(SPacketEntity move);

    protected abstract short moveDeltaZ(SPacketEntity move);

    protected abstract int entityId(SPacketEntityStatus event);

    protected abstract int healthDataId();

    protected abstract int itemDataId();

    /**
     * Insert this tee into {@code connection}'s pipeline before {@code "packet_handler"}, once.
     */
    protected final void installInto(NetworkManager connection) {
        try {
            ChannelPipeline pipeline = channel(connection).pipeline();
            if (pipeline.get("packet_handler") == null || pipeline.get(NAME) != null) {
                return;
            }
            pipeline.addBefore("packet_handler", NAME, this);
            LOGGER.info("connection tee installed on the play connection");
        } catch (RuntimeException e) {
            LOGGER.warn("could not install the connection tee", e);
        }
    }

    @Override
    public void channelRead(ChannelHandlerContext context, Object message) {
        EntityPacketCapture capture = EntityPacketCapture.active();
        if (capture != null && message instanceof Packet<?>) {
            Packet<?> packet = (Packet<?>) message;
            try {
                route(packet, capture);
            } catch (Throwable e) {
                LOGGER.warn("connection tee inspection failed (the packet is still delivered)", e);
            }
        }
        context.fireChannelRead(message);
    }

    /**
     * The packet names the PLAYER, not the vehicle ({@code CPacketEntityAction} is constructed from the sending
     * entity), and this runs on the Netty event loop where no world state may be read, so it only raises a signal and
     * {@link OpenClickTracker} stamps the vehicle on the main thread.
     */
    @Override
    public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) throws Exception {
        if (message instanceof CPacketEntityAction
                && ((CPacketEntityAction) message)
                        .getAction() == CPacketEntityAction.Action.OPEN_INVENTORY) {
            OpenClickTracker.signalOpenInventoryRequest();
        }
        super.write(context, message, promise);
    }

    private void route(Packet<?> packet, EntityPacketCapture capture) {
        routeOne(packet, capture, IntSets.EMPTY_SET);
    }

    private void routeOne(Packet<?> packet, EntityPacketCapture capture, IntSet bundleNamedIds) {
        capture.noteAdjacency(packet);
        if (packet instanceof SPacketEntity) {
            SPacketEntity move = (SPacketEntity) packet;
            // A relative move's entity id has no public getter, so the capture cannot read it.
            capture.onMove(entityId(move), moveDeltaX(move), moveDeltaY(move), moveDeltaZ(move), move);
        } else if (packet instanceof SPacketEntityStatus) {
            SPacketEntityStatus event = (SPacketEntityStatus) packet;
            capture.onEntityEvent(entityId(event), event.getOpCode());
        } else if (packet instanceof SPacketDestroyEntities) {
            SPacketDestroyEntities remove = (SPacketDestroyEntities) packet;
            try {
                capture.onRemoval(remove, healthDataId());
            } catch (Throwable e) {
                LOGGER.warn("connection tee: noting a removal for the removal rules failed "
                        + "(the range sampler still gets it)", e);
            }
            capture.noteOtherPacket();
            capture.accept(remove, bundleNamedIds);
        } else if (packet instanceof SPacketEntityMetadata) {
            SPacketEntityMetadata synced = (SPacketEntityMetadata) packet;
            try {
                capture.onServerCount(synced, itemDataId());
            } catch (Throwable e) {
                LOGGER.warn("connection tee: noting an item count failed (the packet is still delivered)", e);
            }
            capture.accept(synced, bundleNamedIds);
        } else {
            capture.accept(packet, bundleNamedIds);
        }
    }
}
