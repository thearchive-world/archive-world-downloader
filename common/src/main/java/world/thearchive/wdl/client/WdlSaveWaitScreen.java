// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.client;

import java.io.IOException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.resources.I18n;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentTranslation;
import org.jspecify.annotations.Nullable;
import org.lwjgl.input.Keyboard;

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
    public void initGui() {
        GuiButton button = new GuiButton(0, (this.width - SKIP_WIDTH) / 2, this.height / 2 + 20, SKIP_WIDTH,
                SKIP_HEIGHT, I18n.format("wdl.screen.save_wait.skip"));
        button.visible = false;
        this.skip = addButton(button);
    }

    @Override
    public void updateScreen() {
        if (!this.gate.holds(Wdl.state(), Wdl.saveStage())) {
            Minecraft minecraft = Minecraft.getMinecraft();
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
    protected void keyTyped(char typedChar, int keyCode) throws IOException {
        if (keyCode != Keyboard.KEY_ESCAPE) {
            super.keyTyped(typedChar, keyCode);
        }
    }

    @Override
    protected void actionPerformed(GuiButton button) {
        if (button == this.skip) {
            onSkip();
        }
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        this.drawDefaultBackground();
        super.drawScreen(mouseX, mouseY, partialTicks);
        RenderSurface surface = new RenderSurfaceImpl();
        int percent = Math.round(MathHelper.clamp(Wdl.saveProgress(), 0.0f, 1.0f) * 100.0f);
        ITextComponent stageLine = new TextComponentTranslation("wdl.hud.stage_percent",
                WdlHudOverlay.phaseLabel(Wdl.saveStage()), percent);
        drawCentered(surface, this.title, this.height / 2 - 20, TITLE_ARGB);
        drawCentered(surface, stageLine, this.height / 2, STAGE_ARGB);
        WdlToastOverlay.render();
    }

    private void drawCentered(RenderSurface surface, ITextComponent text, int y, int color) {
        surface.text(this.fontRendererObj, text,
                (this.width - this.fontRendererObj.getStringWidth(text.getUnformattedText())) / 2, y, color);
    }

    private void onSkip() {
        this.gate.waive();
        Minecraft.getMinecraft().displayGuiScreen(this.gate.takeRemembered());
    }
}
