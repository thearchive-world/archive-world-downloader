// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.platform;

import com.google.common.collect.ImmutableList;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiChat;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.toasts.GuiToast;
import net.minecraft.client.gui.toasts.IToast;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.client.resources.I18n;
import net.minecraft.command.ISuggestionProvider;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.util.text.event.ClickEvent;
import net.minecraft.util.text.event.HoverEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.adapter.impl.RenderSurfaceImpl;
import world.thearchive.wdl.compat.flashback.FlashbackReplayProbe;
import world.thearchive.wdl.core.ChatCopy;
import world.thearchive.wdl.core.ToastCopy;
import world.thearchive.wdl.core.browse.DownloadFolders;

public abstract class AbstractPlatformBridge implements PlatformBridge {
    private static final Logger LOGGER = LogManager.getLogger(AbstractPlatformBridge.class);

    // A repeated click cannot queue a parade: one refusal on screen or in the queue is the whole message.
    static final Object REFUSAL_TOAST_ID = new Object();

    private static final int ROW_PITCH = 24;

    // Above vanilla's half-row button width (98 on every band) and below its full-row width (200 through 1.13.2,
    // 204 from 1.14.4), so the floor admits a full-row button on every band and no half-row one.
    private static final int MIN_ANCHOR_WIDTH = 100;

    // Read only on the client main thread, so the lazy init needs no synchronization.
    private @Nullable FlashbackReplayProbe replayProbe;

    // Client main thread only.
    private @Nullable GuiButton lastPrimary;

    @Override
    public final void registerToggleKeybind(Runnable onToggle) {
        registerKeybind("key.wdl.toggle", onToggle);
    }

    @Override
    public final void registerDownloadsKeybind(Runnable onOpen) {
        registerKeybind("key.wdl.open_downloads", onOpen);
    }

    /**
     * Register an unbound key mapping for {@code keyId} under the wdl category; {@code onPress} runs on the client main
     * thread.
     */
    protected abstract void registerKeybind(String keyId, Runnable onPress);

    @Override
    public boolean isRemoteWorld() {
        Minecraft mc = Minecraft.getInstance();
        // getConnection() is null until Minecraft.player is assigned, which is what keeps this false during the
        // world-load window where a replay server is already installed.
        if (mc.getConnection() == null) {
            return false;
        }
        return !mc.isIntegratedServerRunning() || isReplayPlayback();
    }

    @Override
    public boolean isConnectionClosed() {
        NetHandlerPlayClient connection = Minecraft.getInstance().getConnection();
        return connection == null || !connection.getNetworkManager().isChannelOpen();
    }

    // isInstance(null) is false, which is the sole guard over the shutdown window where the singleplayer server field
    // is already cleared but integratedServerIsRunning is not.
    @Override
    public boolean isReplayPlayback() {
        if (replayProbe == null) {
            replayProbe = FlashbackReplayProbe.resolve(isModLoaded(FlashbackReplayProbe.MOD_ID));
        }
        return replayProbe.isReplayServer(Minecraft.getInstance().getIntegratedServer());
    }

    @Override
    public boolean isBlockingScreenOpen() {
        GuiScreen screen = Minecraft.getInstance().currentScreen;
        return screen != null && !(screen instanceof GuiChat);
    }

    @Override
    public boolean isHudHidden() {
        return Minecraft.getInstance().gameSettings.hideGUI;
    }

    @Override
    public void sendChat(ChatCopy line) {
        StringBuilder linkTargets = new StringBuilder();
        ITextComponent rendered = render(line, linkTargets);
        LOGGER.info(rendered.getString() + linkTargets);
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.sendStatusMessage(rendered, false);
        }
    }

    private static ITextComponent render(ChatCopy line, StringBuilder linkTargets) {
        Object[] renderedArguments = new Object[line.arguments().size()];
        int slot = 0;
        for (ChatCopy.Argument argument : line.arguments()) {
            ITextComponent rendered = argument.translationKey() == null
                    ? new TextComponentString(argument.text())
                    : argument.text().isEmpty()
                            ? new TextComponentTranslation(argument.translationKey())
                            : new TextComponentTranslation(argument.translationKey(), argument.text());
            if (argument.color().isPresent()) {
                rendered.getStyle().setColor(nearestFormatting(argument.color().getAsInt()));
            }
            ChatCopy.Click click = argument.click();
            if (click != null) {
                ClickEvent clickEvent = click.kind() == ChatCopy.Click.Kind.OPEN_URL
                        ? new ClickEvent(ClickEvent.Action.OPEN_URL, click.target())
                        : new ClickEvent(ClickEvent.Action.OPEN_FILE, click.target());
                rendered.getStyle().setClickEvent(clickEvent)
                        .setHoverEvent(
                                new HoverEvent(HoverEvent.Action.SHOW_TEXT, new TextComponentString(click.target())));
                linkTargets.append(" <").append(click.target()).append('>');
            }
            renderedArguments[slot++] = rendered;
        }
        ITextComponent rendered = new TextComponentTranslation(line.translationKey(), renderedArguments);
        if (line.templateColor().isPresent()) {
            rendered.getStyle().setColor(nearestFormatting(line.templateColor().getAsInt()));
        }
        return rendered;
    }

    private static TextFormatting nearestFormatting(int rgb) {
        int red = (rgb >> 16) & 0xFF;
        int green = (rgb >> 8) & 0xFF;
        int blue = rgb & 0xFF;
        TextFormatting nearest = TextFormatting.WHITE;
        int best = Integer.MAX_VALUE;
        for (TextFormatting formatting : TextFormatting.values()) {
            Integer color = formatting.getColor();
            if (color == null) {
                continue;
            }
            int deltaRed = ((color >> 16) & 0xFF) - red;
            int deltaGreen = ((color >> 8) & 0xFF) - green;
            int deltaBlue = (color & 0xFF) - blue;
            int distance = deltaRed * deltaRed + deltaGreen * deltaGreen + deltaBlue * deltaBlue;
            if (distance < best) {
                best = distance;
                nearest = formatting;
            }
        }
        return nearest;
    }

    @Override
    public void sendToast(ToastCopy toast) {
        Object[] renderedArguments = new Object[toast.arguments().size()];
        int slot = 0;
        for (ToastCopy.Argument argument : toast.arguments()) {
            ITextComponent rendered = argument.translationKey() == null
                    ? new TextComponentString(argument.text())
                    : argument.text().isEmpty()
                            ? new TextComponentTranslation(argument.translationKey())
                            : new TextComponentTranslation(argument.translationKey(), argument.text());
            renderedArguments[slot++] = rendered;
        }
        ITextComponent body = new TextComponentTranslation(toast.bodyKey(), renderedArguments);
        Minecraft mc = Minecraft.getInstance();
        if (toast.refusal() && refusalShowing(mc.getToastGui())) {
            return;
        }
        // SystemToast draws its body on one line, so a long body runs past the frame; the multiline toast wraps it.
        mc.getToastGui().add(wrappingToast(toast, new TextComponentTranslation(toast.titleKey()).getString(),
                WdlMultilineToast.wrap(mc.fontRenderer, body.getString())));
    }

    static WdlMultilineToast wrappingToast(ToastCopy toast, String title, List<String> lines) {
        int bodyRgb = toast.bodyColor().isPresent() ? 0xFF000000 | toast.bodyColor().getAsInt() : -1;
        return new WdlMultilineToast(title, lines, bodyRgb, toast.refusal() ? REFUSAL_TOAST_ID : IToast.NO_TOKEN);
    }

    static boolean refusalShowing(GuiToast toasts) {
        return toasts.getToast(WdlMultilineToast.class, REFUSAL_TOAST_ID) != null;
    }

    /**
     * Build the wdl pause-menu row (a primary action button plus a settings button) above the lowest button of the menu
     * column, shifting that button and everything below it in the same column down to open the row. Returns the widgets
     * for the loader to add. Returns none in the user's own local world and on a pause screen with no identifiable
     * anchor, shifting nothing in those cases.
     */
    protected List<GuiButton> buildPauseMenuRow(List<GuiButton> widgets,
            Supplier<String> primaryLabelKey, BooleanSupplier primaryEnabled, Runnable onPrimary,
            Runnable onConfig) {
        if (!isRemoteWorld()) {
            return ImmutableList.of();
        }
        // A loader can fire its screen-init hook against a widget list that was never rebuilt, and building again
        // against the surviving list stacks a second row and shifts the column another 24 on every open.
        if (lastPrimary != null && widgets.contains(lastPrimary)) {
            return ImmutableList.of();
        }
        GuiButton anchor = lowestColumnButton(widgets, Minecraft.getInstance().mainWindow.getScaledWidth());
        if (anchor == null) {
            return ImmutableList.of();
        }
        int x = anchor.x;
        int y = anchor.y;
        int width = anchor.getWidth();
        // Bounded to the anchor's own column. Shifting everything lower drags a corner button off the screen edge;
        // shifting only what spans the center strands the half-width rows a mod appends below.
        for (GuiButton widget : widgets) {
            if (movesWithAnchor(widget, x, y, width)) {
                widget.y = widget.y + ROW_PITCH;
            }
        }
        GuiButton primary = new GuiButton(0, x, y, width - 24, 20, I18n.format(primaryLabelKey.get())) {
            @Override
            public void onClick(double mouseX, double mouseY) {
                onPrimary.run();
            }
        };
        primary.enabled = primaryEnabled.getAsBoolean();
        GuiButton config = new GuiButton(0, x + width - 20, y, 20, 20, "...") {
            @Override
            public void onClick(double mouseX, double mouseY) {
                onConfig.run();
            }

            @Override
            public void render(int mouseX, int mouseY, float partialTick) {
                super.render(mouseX, mouseY, partialTick);
                GuiScreen current = Minecraft.getInstance().currentScreen;
                if (this.hovered && current != null) {
                    new RenderSurfaceImpl(current).tooltip(Minecraft.getInstance().fontRenderer,
                            ImmutableList.of(new TextComponentTranslation("wdl.pause.settings.tooltip")),
                            mouseX, mouseY);
                }
            }
        };
        lastPrimary = primary;
        return ImmutableList.of(primary, config);
    }

    static boolean movesWithAnchor(GuiButton widget, int anchorX, int anchorY, int anchorWidth) {
        return widget.y >= anchorY && widget.x < anchorX + anchorWidth
                && widget.x + widget.getWidth() > anchorX;
    }

    static @Nullable GuiButton lowestColumnButton(List<GuiButton> widgets, int screenWidth) {
        int center = screenWidth / 2;
        GuiButton lowest = null;
        for (GuiButton widget : widgets) {
            if (widget.getWidth() < MIN_ANCHOR_WIDTH || widget.x > center
                    || widget.x + widget.getWidth() < center) {
                continue;
            }
            if (lowest == null || widget.y > lowest.y) {
                lowest = widget;
            }
        }
        return lowest;
    }

    private static int run(Runnable action) {
        action.run();
        return 1;
    }

    private static CompletableFuture<Suggestions> suggestDownloads(SuggestionsBuilder builder) {
        Path savesDirectory = Minecraft.getInstance().gameDir.toPath().resolve("saves");
        try {
            return ISuggestionProvider.suggest(DownloadFolders.listManaged(savesDirectory), builder);
        } catch (IOException exception) {
            return builder.buildFuture();
        }
    }

    protected static <S> LiteralArgumentBuilder<S> wdlCommandTree(WdlCommands commands,
            Function<String, LiteralArgumentBuilder<S>> literal,
            BiFunction<String, ArgumentType<String>, RequiredArgumentBuilder<S, String>> argument) {
        return literal.apply("wdl")
                .executes(context -> run(commands.status())) // bare /wdl shows status, never auto-starts
                .then(literal.apply("start")
                        .executes(context -> run(commands.start()))
                        .then(argument.apply("name", StringArgumentType.greedyString())
                                .executes(context -> run(() -> commands.startNamed()
                                        .accept(StringArgumentType.getString(context, "name"))))))
                .then(literal.apply("stop").executes(context -> run(commands.stop())))
                .then(literal.apply("status").executes(context -> run(commands.status())))
                .then(literal.apply("config").executes(context -> run(commands.config())))
                .then(literal.apply("downloads").executes(context -> run(commands.openDownloads())))
                .then(literal.apply("resume").then(argument.apply("folder", StringArgumentType.greedyString())
                        .suggests((context, builder) -> suggestDownloads(builder))
                        .executes(context -> run(() -> commands.resume()
                                .accept(StringArgumentType.getString(context, "folder"))))));
    }
}
