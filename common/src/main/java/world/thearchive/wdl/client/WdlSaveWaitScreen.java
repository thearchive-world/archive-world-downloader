// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.resources.I18n;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentTranslation;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.Wdl;
import world.thearchive.wdl.adapter.RenderSurface;
import world.thearchive.wdl.adapter.impl.RenderSurfaceImpl;
import world.thearchive.wdl.core.BrandColors;

/** Holds the menus after a leave until the download has finished writing its world. */
public final class WdlSaveWaitScreen extends GuiScreen {
    private static final int TITLE_ARGB = BrandColors.opaque(BrandColors.IVORY);
    private static final int STAGE_ARGB = BrandColors.opaque(BrandColors.SAVING_GRAY);
    private static final int SKIP_WIDTH = 200;
    private static final int SKIP_HEIGHT = 20;

    private final SaveWaitGate<GuiScreen> gate;
    private final ITextComponent title;
    private @Nullable GuiButton skip;

    public WdlSaveWaitScreen(SaveWaitGate<GuiScreen> gate) {
        this.gate = gate;
        this.title = new TextComponentTranslation("wdl.screen.save_wait.title");
    }

    @Override
    protected void initGui() {
        GuiButton button = new GuiButton(0, (this.width - SKIP_WIDTH) / 2, this.height / 2 + 20, SKIP_WIDTH,
                SKIP_HEIGHT, I18n.format("wdl.screen.save_wait.skip")) {
            @Override
            public void onClick(double mouseX, double mouseY) {
                onSkip();
            }
        };
        button.visible = false;
        this.skip = addButton(button);
    }

    @Override
    public void tick() {
        if (!this.gate.holds(Wdl.state(), Wdl.saveStage())) {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.currentScreen == this) {
                minecraft.displayGuiScreen(this.gate.takeRemembered());
            }
            return;
        }
        GuiButton button = this.skip;
        if (this.gate.skipOffered(Wdl.saveStage(), Wdl.saveProgress(), System.currentTimeMillis())
                && button != null) {
            button.visible = true;
        }
    }

    @Override
    public boolean allowCloseWithEscape() {
        return false;
    }

    @Override
    public void render(int mouseX, int mouseY, float partialTick) {
        this.drawDefaultBackground();
        super.render(mouseX, mouseY, partialTick);
        RenderSurface surface = new RenderSurfaceImpl();
        int percent = Math.round(MathHelper.clamp(Wdl.saveProgress(), 0.0f, 1.0f) * 100.0f);
        ITextComponent stageLine = new TextComponentTranslation("wdl.hud.stage_percent",
                WdlHudOverlay.phaseLabel(Wdl.saveStage()), percent);
        drawCentered(surface, this.title, this.height / 2 - 20, TITLE_ARGB);
        drawCentered(surface, stageLine, this.height / 2, STAGE_ARGB);
    }

    private void drawCentered(RenderSurface surface, ITextComponent text, int y, int color) {
        surface.text(this.fontRenderer, text, (this.width - this.fontRenderer.getStringWidth(text.getString())) / 2, y,
                color);
    }

    private void onSkip() {
        this.gate.waive();
        Minecraft.getInstance().displayGuiScreen(this.gate.takeRemembered());
    }
}
