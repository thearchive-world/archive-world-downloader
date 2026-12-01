// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import org.jspecify.annotations.Nullable;

/**
 * Holds the first contents packet of a non-inventory menu that arrives after {@link #install}, and passes every other
 * packet. It sits before the mod's connection tee, so the tee, like the game, sees a held packet only once it is
 * released.
 */
@SuppressWarnings("UnstableApiUsage")
final class ContentsHold extends ChannelInboundHandlerAdapter implements AutoCloseable {
    private static final String NAME = "wdl_test_contents_hold";
    private static final String TEE = "wdl_connection_tee";
    private static final long TIMEOUT_SECONDS = 10;

    private final Channel channel;
    private final CountDownLatch held = new CountDownLatch(1);
    private final CountDownLatch passed = new CountDownLatch(1);

    private volatile boolean holding = true;
    private volatile @Nullable ChannelHandlerContext heldContext;
    private volatile @Nullable ClientboundContainerSetContentPacket heldPacket;

    private ContentsHold(Channel channel) {
        this.channel = channel;
    }

    static ContentsHold install(ClientGameTestContext context) {
        Channel channel = context.computeOnClient(client -> client.getConnection().getConnection().channel);
        ContentsHold hold = new ContentsHold(channel);
        boolean added = onEventLoop(channel, () -> {
            if (channel.pipeline().get(TEE) == null) {
                return false;
            }
            channel.pipeline().addBefore(TEE, NAME, hold);
            return true;
        });
        Check.that(added, "the connection has no " + TEE + " to hold the contents packet ahead of");
        return hold;
    }

    @Override
    public void channelRead(ChannelHandlerContext context, Object message) {
        if (holding && message instanceof ClientboundContainerSetContentPacket contents
                && contents.getContainerId() != 0) {
            holding = false;
            heldContext = context;
            heldPacket = contents;
            held.countDown();
            return;
        }
        context.fireChannelRead(message);
    }

    int awaitHeldContainerId() {
        await(held, "no contents packet was held");
        ClientboundContainerSetContentPacket packet = heldPacket;
        Check.that(packet != null, "the held contents packet was already released or dropped");
        return packet.getContainerId();
    }

    int awaitHeldForOpenMenu(ClientGameTestContext context, CaptureDriver run) {
        ContainerDriver.awaitMenuReady(context, run,
                client -> client.player.containerMenu != client.player.inventoryMenu, "open menu");
        int openId = context.computeOnClient(client -> client.player.containerMenu.containerId);
        int heldId = awaitHeldContainerId();
        Check.that(heldId == openId, "the hold holds the contents of container " + heldId
                + ", not those of the open menu " + openId);
        return heldId;
    }

    void release() {
        ChannelHandlerContext context = heldContext;
        ClientboundContainerSetContentPacket packet = heldPacket;
        Check.that(context != null && packet != null, "no contents packet is held to release");
        heldPacket = null;
        channel.eventLoop().execute(() -> {
            context.fireChannelRead(packet);
            passed.countDown();
        });
    }

    void awaitPassed() {
        await(passed, "the released contents packet never passed the hold");
    }

    void drop() {
        heldPacket = null;
    }

    @Override
    public void close() {
        onEventLoop(channel, () -> {
            channel.pipeline().remove(this);
            return true;
        });
    }

    private static void await(CountDownLatch latch, String failure) {
        try {
            Check.that(latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS), failure + " within " + TIMEOUT_SECONDS
                    + " seconds");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(failure + ": interrupted", e);
        }
    }

    private static boolean onEventLoop(Channel channel, Callable<Boolean> task) {
        try {
            return channel.eventLoop().submit(task).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("interrupted while changing the connection's pipeline", e);
        } catch (ExecutionException e) {
            throw new AssertionError("could not change the connection's pipeline", e.getCause());
        }
    }
}
