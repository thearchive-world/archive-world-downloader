// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.forge;

import com.mojang.blaze3d.platform.InputConstants;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.GenericDirtMessageScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.ProgressScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.GuiOpenEvent;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.DeferredWorkQueue;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.fml.loading.FMLPaths;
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
        MinecraftForge.EVENT_BUS.addListener(EventPriority.LOWEST, false, ClientPlayerNetworkEvent.LoggedOutEvent.class,
                event -> armSaveWait());
        MinecraftForge.EVENT_BUS.addListener(EventPriority.LOWEST, false, GuiOpenEvent.class,
                this::holdForSave);
        MinecraftForge.EVENT_BUS.addListener((TickEvent.ClientTickEvent event) -> {
            if (event.phase == TickEvent.Phase.END) {
                saveWait.observe(Wdl.state());
            }
        });
    }

    private void armSaveWait() {
        if (Minecraft.getInstance().level == null) {
            return;
        }
        CaptureState state = Wdl.state();
        saveWait.armIfSaving(state);
        if (state == CaptureState.SAVING) {
            saveWaitScreen = new WdlSaveWaitScreen(saveWait);
        }
    }

    private void holdForSave(GuiOpenEvent event) {
        Screen requested = event.getGui();
        WdlSaveWaitScreen waitScreen = saveWaitScreen;
        if (waitScreen == null || requested instanceof WdlSaveWaitScreen || requested instanceof ConnectScreen
                || requested instanceof ProgressScreen || requested instanceof GenericDirtMessageScreen) {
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
            if (!(event.getGui() instanceof PauseScreen)) {
                return;
            }
            List<AbstractWidget> widgets = new ArrayList<>();
            for (GuiEventListener listener : event.getGui().children()) {
                if (listener instanceof AbstractWidget) {
                    AbstractWidget widget = (AbstractWidget) listener;
                    widgets.add(widget);
                }
            }
            buildPauseMenuRow(event.getGui(), widgets, primaryLabelKey, primaryEnabled, onPrimary,
                    onConfig)
                            .forEach(event::addWidget);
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
        MinecraftForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggedOutEvent event) -> callback.run());
    }

    @Override
    public void onServerJoin(Runnable callback) {
        MinecraftForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggedInEvent event) -> callback.run());
    }

    @Override
    public Path configDirectory() {
        return FMLPaths.CONFIGDIR.get();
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
     * The /wdl client command is unavailable on this band's Forge jar: Forge 28 has no client-command event.
     */
    @Override
    public void registerCommands(WdlCommands commands) {}
}
