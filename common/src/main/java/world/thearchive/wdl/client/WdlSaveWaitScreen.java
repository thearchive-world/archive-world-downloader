// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TranslatableComponent;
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
    private @Nullable Button skip;

    public WdlSaveWaitScreen(SaveWaitGate<Screen> gate) {
        super(new TranslatableComponent("wdl.screen.save_wait.title"));
        this.gate = gate;
    }

    @Override
    protected void init() {
        Button button = new Button((this.width - SKIP_WIDTH) / 2, this.height / 2 + 20, SKIP_WIDTH, SKIP_HEIGHT,
                new TranslatableComponent("wdl.screen.save_wait.skip"), pressed -> onSkip());
        button.visible = false;
        this.skip = addRenderableWidget(button);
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
        Button button = this.skip;
        if (this.gate.skipOffered(Wdl.saveStage(), Wdl.saveProgress(), System.currentTimeMillis())
                && button != null) {
            button.visible = true;
        }
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    @Override
    public void render(PoseStack poseStack, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(poseStack);
        super.render(poseStack, mouseX, mouseY, partialTick);
        RenderSurface surface = new RenderSurfaceImpl(poseStack);
        int percent = Math.round(Mth.clamp(Wdl.saveProgress(), 0.0f, 1.0f) * 100.0f);
        Component stageLine = new TranslatableComponent("wdl.hud.stage_percent",
                WdlHudOverlay.phaseLabel(Wdl.saveStage()), percent);
        drawCentered(surface, this.title, this.height / 2 - 20, TITLE_ARGB);
        drawCentered(surface, stageLine, this.height / 2, STAGE_ARGB);
    }

    private void drawCentered(RenderSurface surface, Component text, int y, int color) {
        surface.text(this.font, text, (this.width - this.font.width(text)) / 2, y, color);
    }

    private void onSkip() {
        this.gate.waive();
        Minecraft.getInstance().setScreen(this.gate.takeRemembered());
    }
}
