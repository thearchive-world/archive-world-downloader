// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.reporting.DraftIconButton;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

/**
 * The pause screen keeps no field for Disconnect, so the row finds it as the screen's one draft-report button. Each
 * screen here adds a full-width centered button below the column in its own {@code init()}, as another mod's subclass
 * would, so the button is in place before the row is built.
 */
public class WdlPauseRowAnchorTest implements FabricClientGameTest {
    private static final String PRIMARY_KEY = "wdl.screen.downloads.open";
    private static final String ADDED_LABEL = "another mod's button";
    private static final int ROW_PITCH = 24;
    private static final int FULL_WIDTH = 204;
    private static final int BUTTON_HEIGHT = 20;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (MultiplayerFixture fixture = MultiplayerFixture.connect(context)) {
            anotherModsButtonBelowLeavesTheRowOnDisconnect(context);
            aSecondDraftButtonLeavesTheRowToTheColumnFallback(context);
        }
    }

    private void anotherModsButtonBelowLeavesTheRowOnDisconnect(ClientGameTestContext context) {
        context.setScreen(() -> new PauseScreenWithAddedButton(false));
        context.waitForScreen(PauseScreenWithAddedButton.class);
        context.runOnClient(client -> {
            PauseScreenWithAddedButton screen = (PauseScreenWithAddedButton) client.gui.screen();
            AbstractWidget disconnect = vanillaDisconnect(screen);
            AbstractWidget added = added(screen);
            AbstractWidget primary = primary(screen);
            Check.that(primary.getX() == disconnect.getX() && primary.getY() == disconnect.getY() - ROW_PITCH,
                    "the download row must sit where Disconnect was, with Disconnect one row below it, but the row"
                            + " is at " + primary.getX() + "," + primary.getY() + " and Disconnect at "
                            + disconnect.getX() + "," + disconnect.getY());
            Check.that(added.getY() > disconnect.getY(),
                    "another mod's button below the menu must stay below Disconnect, but it is at y "
                            + added.getY() + " and Disconnect at y " + disconnect.getY());
        });
        context.setScreen(() -> null);
    }

    private void aSecondDraftButtonLeavesTheRowToTheColumnFallback(ClientGameTestContext context) {
        context.setScreen(() -> new PauseScreenWithAddedButton(true));
        context.waitForScreen(PauseScreenWithAddedButton.class);
        context.runOnClient(client -> {
            PauseScreenWithAddedButton screen = (PauseScreenWithAddedButton) client.gui.screen();
            AbstractWidget disconnect = vanillaDisconnect(screen);
            AbstractWidget added = added(screen);
            AbstractWidget primary = primary(screen);
            Check.that(primary.getX() == added.getX() && primary.getY() == added.getY() - ROW_PITCH,
                    "with a second draft-report button below the menu, the download row must sit above that"
                            + " lowest button, but the row is at " + primary.getX() + "," + primary.getY()
                            + " and the added button at " + added.getX() + "," + added.getY());
            Check.that(disconnect.getY() == screen.initialDisconnectY,
                    "Disconnect must stay where the menu put it when the row goes below it, but it moved from y "
                            + screen.initialDisconnectY + " to y " + disconnect.getY());
        });
        context.setScreen(() -> null);
    }

    private static AbstractWidget vanillaDisconnect(Screen screen) {
        for (GuiEventListener child : screen.children()) {
            if (child instanceof DraftIconButton button && !isAdded(button)) {
                return button;
            }
        }
        throw new AssertionError("the pause screen shows no Disconnect button");
    }

    private static AbstractWidget added(Screen screen) {
        for (GuiEventListener child : screen.children()) {
            if (child instanceof AbstractWidget widget && isAdded(widget)) {
                return widget;
            }
        }
        throw new AssertionError("the pause screen does not show the added button");
    }

    private static AbstractWidget primary(Screen screen) {
        for (GuiEventListener child : screen.children()) {
            if (child instanceof AbstractWidget widget
                    && widget.getMessage().getContents() instanceof TranslatableContents contents
                    && contents.getKey().equals(PRIMARY_KEY)) {
                return widget;
            }
        }
        throw new AssertionError("the pause screen shows no download row in a multiplayer world");
    }

    private static boolean isAdded(AbstractWidget widget) {
        return widget.getMessage().getString().equals(ADDED_LABEL);
    }

    private static final class PauseScreenWithAddedButton extends PauseScreen {
        private final boolean draftButton;
        private int initialDisconnectY;

        PauseScreenWithAddedButton(boolean draftButton) {
            super(true);
            this.draftButton = draftButton;
        }

        @Override
        protected void init() {
            super.init();
            AbstractWidget disconnect = vanillaDisconnect(this);
            this.initialDisconnectY = disconnect.getY();
            int x = this.width / 2 - FULL_WIDTH / 2;
            int y = disconnect.getY() + ROW_PITCH;
            Check.that(y + BUTTON_HEIGHT + ROW_PITCH <= this.height,
                    "the test window is too short for a button below Disconnect and the row's shift");
            Component label = Component.literal(ADDED_LABEL);
            addRenderableWidget(this.draftButton
                    ? new DraftIconButton(x, y, FULL_WIDTH, BUTTON_HEIGHT, label, button -> {}, null, report -> false)
                    : Button.builder(label, button -> {}).bounds(x, y, FULL_WIDTH, BUTTON_HEIGHT).build());
        }
    }
}
