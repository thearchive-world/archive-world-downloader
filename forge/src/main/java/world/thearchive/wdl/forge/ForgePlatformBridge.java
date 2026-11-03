// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.forge;

import com.mojang.blaze3d.platform.InputConstants;
import java.nio.file.Path;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.ProgressScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.class_385;
import net.minecraft.client.gui.screens.class_4157;
import net.minecraft.realms.class_356;
import net.minecraftforge.client.event.GuiOpenEvent;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.DeferredWorkQueue;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import org.jspecify.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import world.thearchive.wdl.Wdl;
import world.thearchive.wdl.client.SaveWaitGate;
import world.thearchive.wdl.client.WdlKeyBinds;
import world.thearchive.wdl.client.WdlSaveWaitScreen;
import world.thearchive.wdl.core.CaptureState;
import world.thearchive.wdl.platform.AbstractPlatformBridge;
import world.thearchive.wdl.platform.WdlCommands;

/**
 * A {@code KeyMapping} is registered from the mod bus, so this bridge holds it for {@link #registerKeybind}.
 */
final class ForgePlatformBridge extends AbstractPlatformBridge {
    private final IEventBus modEventBus;
    private final SaveWaitGate<Screen> saveWait = new SaveWaitGate<>();
    private @Nullable WdlSaveWaitScreen saveWaitScreen;

    ForgePlatformBridge(IEventBus modEventBus) {
        this.modEventBus = Objects.requireNonNull(modEventBus, "modEventBus");
        MinecraftForge.EVENT_BUS.addListener(EventPriority.LOWEST, false, GuiOpenEvent.class,
                this::holdForSave);
        MinecraftForge.EVENT_BUS.addListener((TickEvent.ClientTickEvent event) -> {
            if (event.phase == TickEvent.Phase.END) {
                saveWait.observe(Wdl.state());
            }
        });
    }

    private void armSaveWait() {
        CaptureState state = Wdl.state();
        saveWait.armIfSaving(state);
        if (state == CaptureState.SAVING) {
            saveWaitScreen = new WdlSaveWaitScreen(saveWait);
        }
    }

    private void holdForSave(GuiOpenEvent event) {
        Screen requested = event.getGui();
        if (requested instanceof TitleScreen && Minecraft.getInstance().level != null) {
            Wdl.stopForLeave();
            armSaveWait();
        }
        WdlSaveWaitScreen waitScreen = saveWaitScreen;
        if (waitScreen == null || requested instanceof WdlSaveWaitScreen || requested instanceof ConnectScreen
                || requested instanceof ProgressScreen || requested instanceof class_4157) {
            return;
        }
        if (saveWait.holds(Wdl.state(), Wdl.saveStage())) {
            saveWait.remember(requested);
            event.setGui(waitScreen);
        }
    }

    /** The mapping registers on the mod bus; its clicks poll on the game bus once per client tick. */
    @Override
    protected void registerKeybind(String keyId, Runnable onPress) {
        KeyMapping key = new KeyMapping(keyId, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN,
                WdlKeyBinds.CATEGORY);
        modEventBus.addListener((FMLClientSetupEvent event) -> DeferredWorkQueue
                .runLater(() -> ClientRegistry.registerKeyBinding(key)));
        MinecraftForge.EVENT_BUS.addListener((TickEvent.ClientTickEvent event) -> {
            if (event.phase == TickEvent.Phase.END) {
                while (key.consumeClick()) {
                    onPress.run();
                }
            }
        });
    }

    @Override
    public void addPauseMenuButtons(Supplier<String> primaryLabelKey, BooleanSupplier primaryEnabled,
            Runnable onPrimary, Runnable onConfig) {
        MinecraftForge.EVENT_BUS.addListener((GuiScreenEvent.InitGuiEvent.Post event) -> {
            if (!(event.getGui() instanceof class_385)) {
                return;
            }
            buildPauseMenuRow(event.getButtonList(), primaryLabelKey, primaryEnabled, onPrimary, onConfig)
                    .forEach(event::addButton);
        });
    }

    @Override
    public void onClientTickEnd(Runnable callback) {
        MinecraftForge.EVENT_BUS.addListener((TickEvent.ClientTickEvent event) -> {
            if (event.phase == TickEvent.Phase.END) {
                callback.run();
            }
        });
    }

    @Override
    public void onDisconnect(Runnable callback) {
        onConnectionEdge(false, callback);
    }

    @Override
    public void onServerJoin(Runnable callback) {
        onConnectionEdge(true, callback);
    }

    /**
     * The one edge ahead of the client's own nulling of the player. Minecraft posts WorldEvent.Unload at the head of
     * the method that installs or clears the level, so a subscriber here still sees the level, the player, the game
     * mode and the server data the finish reads, where the connection-edge probe below cannot fire until the clearing
     * arm has nulled the player it watches.
     *
     * <p>Gated on the client's own level: with an integrated server running, the server thread posts this event for its
     * worlds too, and a callback taken there would reach the capture off the client thread it belongs to.
     */
    @Override
    public void onLevelTeardown(Runnable callback) {
        MinecraftForge.EVENT_BUS.addListener((WorldEvent.Unload event) -> {
            if (event.getWorld() == Minecraft.getInstance().level) {
                callback.run();
                if (isConnectionClosed()) {
                    armSaveWait();
                }
            }
        });
    }

    /**
     * {@code Minecraft.getConnection()} is null until the local player is assigned and stays non-null across a
     * dimension change, so its null edge is the once-per-connection join and disconnect signal. Disconnect must not
     * fire on a dimension change (it stops an in-progress download), which a world load or unload event would; the
     * connection edge does not.
     */
    private void onConnectionEdge(boolean fireOnConnect, Runnable callback) {
        boolean[] connected = {false};
        MinecraftForge.EVENT_BUS.addListener((TickEvent.ClientTickEvent tick) -> {
            if (tick.phase != TickEvent.Phase.END) {
                return;
            }
            boolean now = Minecraft.getInstance().getConnection() != null;
            if (now != connected[0]) {
                connected[0] = now;
                if (now == fireOnConnect) {
                    callback.run();
                }
            }
        });
    }

    @Override
    public Path configDirectory() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("config");
    }

    @Override
    public String loaderName() {
        return "Forge";
    }

    @Override
    public String loaderVersion() {
        try {
            return ModList.get().getModContainerById("forge")
                    .map(container -> container.getModInfo().getVersion().toString())
                    .orElse("unknown");
        } catch (RuntimeException e) {
            return "unknown";
        }
    }

    @Override
    public String modVersion() {
        try {
            return ModList.get().getModContainerById("wdl")
                    .map(container -> container.getModInfo().getVersion().toString())
                    .orElse("unknown");
        } catch (RuntimeException e) {
            return "unknown";
        }
    }

    @Override
    public boolean isModLoaded(String modId) {
        return ModList.get().isLoaded(modId);
    }

    /**
     * True. The patched {@code MultiPlayerGameMode} posts {@code RightClickBlock} before its spectator return, and
     * {@code ForgeHooks.onRightClickBlock} posts to the bus unconditionally.
     */
    @Override
    public boolean observesSpectatorBlockClick() {
        return true;
    }

    /**
     * False, the opposite of the block axis. {@code EntityInteract} is posted only from
     * {@code ForgeHooks.onInteractEntity}, and the client never reaches that method for a spectator anyway: both
     * {@code MultiPlayerGameMode.interact} and {@code interactAt} return PASS for one after sending the packet.
     */
    @Override
    public boolean observesSpectatorEntityClick() {
        return false;
    }

    /**
     * The /wdl client command is unavailable on this band's Forge jar: Forge 25 has no client-command event.
     */
    @Override
    public void registerCommands(WdlCommands commands) {}
}
