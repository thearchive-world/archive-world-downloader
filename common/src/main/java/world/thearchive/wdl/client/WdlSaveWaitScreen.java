// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TranslatableComponent;
import net.minecraft.realms.class_356;
import net.minecraft.util.Mth;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.Wdl;
import world.thearchive.wdl.adapter.RenderSurface;
import world.thearchive.wdl.adapter.impl.RenderSurfaceImpl;
import world.thearchive.wdl.core.BrandColors;

/** Holds the menus after a leave until the download has finished writing its world. */
public final class WdlSaveWaitScreen extends Screen {
    private static final int TITLE_ARGB = BrandColors.opaque(BrandColors.IVORY);
    private static final int STAGE_ARGB = BrandColors.opaque(BrandColors.SAVING_GRAY);
    private static final int SKIP_WIDTH = 200;
    private static final int SKIP_HEIGHT = 20;

    private final SaveWaitGate<Screen> gate;
    private final Component title;
    private @Nullable class_356 skip;

    public WdlSaveWaitScreen(SaveWaitGate<Screen> gate) {
        this.gate = gate;
        this.title = new TranslatableComponent("wdl.screen.save_wait.title");
    }

    @Override
    protected void init() {
        class_356 button = new class_356(0, (this.field_1230 - SKIP_WIDTH) / 2, this.field_1231 / 2 + 20, SKIP_WIDTH,
                SKIP_HEIGHT, I18n.get("wdl.screen.save_wait.skip")) {
            @Override
            public void method_18374(double mouseX, double mouseY) {
                onSkip();
            }
        };
        button.field_1056 = false;
        this.skip = method_13411(button);
    }

    @Override
    public void tick() {
        if (!this.gate.holds(Wdl.state(), Wdl.saveStage())) {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.screen == this) {
                minecraft.setScreen(this.gate.takeRemembered());
            }
            return;
        }
        class_356 button = this.skip;
        if (this.gate.skipOffered(Wdl.saveStage(), Wdl.saveProgress(), System.currentTimeMillis())
                && button != null) {
            button.field_1056 = true;
        }
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    @Override
    public void render(int mouseX, int mouseY, float partialTick) {
        this.method_1043();
        super.render(mouseX, mouseY, partialTick);
        RenderSurface surface = new RenderSurfaceImpl();
        int percent = Math.round(Mth.clamp(Wdl.saveProgress(), 0.0f, 1.0f) * 100.0f);
        Component stageLine = new TranslatableComponent("wdl.hud.stage_percent",
                WdlHudOverlay.phaseLabel(Wdl.saveStage()), percent);
        drawCentered(surface, this.title, this.field_1231 / 2 - 20, TITLE_ARGB);
        drawCentered(surface, stageLine, this.field_1231 / 2, STAGE_ARGB);
    }

    private void drawCentered(RenderSurface surface, Component text, int y, int color) {
        surface.text(this.field_1234, text, (this.field_1230 - this.field_1234.width(text.getString())) / 2, y, color);
    }

    private void onSkip() {
        this.gate.waive();
        Minecraft.getInstance().setScreen(this.gate.takeRemembered());
    }
}
