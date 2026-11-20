// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest.mixin;

import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import world.thearchive.wdl.fabric.gametest.EarlyJoinProbe;

/**
 * Fabric API has no event between {@code resetPos} and {@code setId} in {@code ClientPacketListener.handleLogin}, the
 * point where NeoForge, and Forge from 1.14.4 to 1.20.2, fire their login event, so the join hooks can be run there
 * only by injection. The mixin can go when this tier gains a client harness on such a loader, or Fabric API gains such
 * an event.
 */
@Mixin(ClientPacketListener.class)
abstract class ClientPacketListenerMixin {
    private static final String WDL_SET_ID_TARGET = "Lnet/minecraft/client/player/LocalPlayer;setId(I)V";

    @Inject(method = "handleLogin", at = @At(value = "INVOKE", target = WDL_SET_ID_TARGET))
    private void wdlFireJoinBeforePlayerId(ClientboundLoginPacket packet, CallbackInfo callbackInfo) {
        EarlyJoinProbe.beforePlayerId((ClientPacketListener) (Object) this);
    }
}
