// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric;

import com.mojang.blaze3d.platform.InputConstants;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.client.command.v1.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v1.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.glfw.GLFW;

import world.thearchive.wdl.client.WdlKeyBinds;
import world.thearchive.wdl.platform.AbstractPlatformBridge;
import world.thearchive.wdl.platform.LeaveEdge;
import world.thearchive.wdl.platform.WdlCommands;

public final class FabricPlatformBridge extends AbstractPlatformBridge {
    private static final Logger LOGGER = LogManager.getLogger(FabricPlatformBridge.class);

    private final LeaveEdge<ClientPacketListener> leaveEdge = new LeaveEdge<>();
    private final List<Runnable> disconnectCallbacks = new ArrayList<>();

    @Override
    protected void registerKeybind(String keyId, Runnable onPress) {
        KeyMapping key = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                keyId, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, WdlKeyBinds.CATEGORY));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (key.consumeClick()) {
                onPress.run();
            }
        });
    }

    @Override
    public void addPauseMenuButtons(Supplier<String> primaryLabelKey, BooleanSupplier primaryEnabled,
            Runnable onPrimary, Runnable onConfig) {
        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
            if (!(screen instanceof PauseScreen)) {
                return;
            }
            List<AbstractWidget> buttons = Screens.getButtons(screen);
            buttons.addAll(buildPauseMenuRow(screen, buttons, primaryLabelKey, primaryEnabled, onPrimary,
                    onConfig));
        });
    }

    @Override
    public void onClientTickEnd(Runnable callback) {
        ClientTickEvents.END_CLIENT_TICK.register(client -> callback.run());
    }

    /**
     * Delivered on the client thread inside the leave teardown, before the client's level is cleared and before Fabric
     * unmaps the server's registry ids. A leave that point misses is delivered later, at the end of a client tick.
     */
    @Override
    public void onDisconnect(Runnable callback) {
        if (disconnectCallbacks.isEmpty()) {
            ClientEntityEvents.ENTITY_UNLOAD.register((entity, level) -> {
                Minecraft client = Minecraft.getInstance();
                ClientPacketListener listener = client.getConnection();
                if (listener != null && leaveEdge.shouldFireAtUnload(listener, level == client.level,
                        listener.getConnection().isConnected(), entity.removed)) {
                    runDisconnectCallbacks();
                }
            });
            ClientTickEvents.END_CLIENT_TICK.register(client -> {
                if (leaveEdge.shouldFireAtTickEnd(client.getConnection(),
                        listener -> listener.getConnection().isConnected())) {
                    LOGGER.info("a leave was caught late, after the client had torn the world down; a download still "
                            + "recording then saves no player record");
                    runDisconnectCallbacks();
                }
            });
        }
        disconnectCallbacks.add(callback);
    }

    private void runDisconnectCallbacks() {
        for (Runnable callback : disconnectCallbacks) {
            callback.run();
        }
    }

    @Override
    public void onServerJoin(Runnable callback) {
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> callback.run());
    }

    @Override
    public Path configDirectory() {
        return FabricLoader.getInstance().getConfigDir();
    }

    @Override
    public String loaderName() {
        return "Fabric";
    }

    @Override
    public String loaderVersion() {
        return FabricLoader.getInstance().getModContainer("fabricloader")
                .map(container -> container.getMetadata().getVersion().getFriendlyString())
                .orElse("unknown");
    }

    @Override
    public String modVersion() {
        return FabricLoader.getInstance().getModContainer("wdl")
                .map(container -> container.getMetadata().getVersion().getFriendlyString())
                .orElse("unknown");
    }

    @Override
    public boolean isModLoaded(String modId) {
        return FabricLoader.getInstance().isModLoaded(modId);
    }

    @Override
    public boolean observesSpectatorBlockClick() {
        return false;
    }

    /**
     * True. {@code UseEntityCallback} is invoked as the first statement of a mixin, whose handler body carries no
     * gamemode test, and vanilla reaches that call site for a spectator.
     */
    @Override
    public boolean observesSpectatorEntityClick() {
        return true;
    }

    @Override
    public void registerCommands(WdlCommands commands) {
        ClientCommandManager.DISPATCHER.register(
                AbstractPlatformBridge.<FabricClientCommandSource>wdlCommandTree(
                        commands, ClientCommandManager::literal, ClientCommandManager::argument));
    }
}
