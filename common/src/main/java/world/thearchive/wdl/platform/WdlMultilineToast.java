// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.platform;

import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.toasts.GuiToast;
import net.minecraft.client.gui.toasts.IToast;
import net.minecraft.client.renderer.GlStateManager;

final class WdlMultilineToast implements IToast {
    private static final int INNER_WIDTH = 160 - 18 - 8;
    private static final int LINE_STEP = 12;
    private static final long DISPLAY_MS = 5000L;

    private final String title;
    private final List<String> lines;
    private final int bodyColor;
    private final Object token;
    private final int frameHeight;

    WdlMultilineToast(String title, List<String> lines, int bodyColor, Object token) {
        this.title = title;
        this.lines = lines;
        this.bodyColor = bodyColor;
        this.token = token;
        this.frameHeight = 32 + Math.max(0, this.lines.size() - 1) * LINE_STEP;
    }

    static List<String> wrap(FontRenderer font, String body) {
        return font.listFormattedStringToWidth(body, INNER_WIDTH);
    }

    @Override
    public Object getType() {
        return token;
    }

    @Override
    public IToast.Visibility draw(GuiToast toastComponent, long elapsed) {
        Minecraft mc = toastComponent.getMinecraft();
        mc.getTextureManager().bindTexture(TEXTURE_TOASTS);
        GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
        // Keep the 16-pixel top and bottom caps of the frame sprite, which carry the borders, and tile a one-pixel
        // interior slice between them; at frameHeight 32 the two caps meet and reproduce the vanilla frame exactly.
        toastComponent.drawTexturedModalRect(0, 0, 0, 64, 160, 16);
        for (int y = 16; y < frameHeight - 16; y++) {
            toastComponent.drawTexturedModalRect(0, y, 0, 78, 160, 1);
        }
        toastComponent.drawTexturedModalRect(0, frameHeight - 16, 0, 80, 160, 16);

        FontRenderer font = mc.fontRenderer;
        font.drawString(this.title, 18.0F, 7.0F, -256, false);
        for (int i = 0; i < this.lines.size(); i++) {
            font.drawString(this.lines.get(i), 18.0F, 18.0F + i * LINE_STEP, this.bodyColor, false);
        }
        return elapsed < DISPLAY_MS ? IToast.Visibility.SHOW : IToast.Visibility.HIDE;
    }
}
