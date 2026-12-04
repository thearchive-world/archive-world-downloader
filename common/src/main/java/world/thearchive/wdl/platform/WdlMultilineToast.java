// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.platform;

import com.mojang.blaze3d.platform.GlStateManager;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.client.gui.components.toasts.ToastComponent;

final class WdlMultilineToast implements Toast {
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

    static List<String> wrap(Font font, String body) {
        return font.split(body, INNER_WIDTH);
    }

    @Override
    public Object getToken() {
        return token;
    }

    @Override
    public Toast.Visibility render(ToastComponent toastComponent, long elapsed) {
        Minecraft mc = toastComponent.getMinecraft();
        mc.getTextureManager().bind(TEXTURE);
        GlStateManager.method_9825(1.0F, 1.0F, 1.0F, 1.0F);
        // Keep the 16-pixel top and bottom caps of the frame sprite, which carry the borders, and tile a one-pixel
        // interior slice between them; at frameHeight 32 the two caps meet and reproduce the vanilla frame exactly.
        toastComponent.method_992(0, 0, 0, 64, 160, 16);
        for (int y = 16; y < frameHeight - 16; y++) {
            toastComponent.method_992(0, y, 0, 78, 160, 1);
        }
        toastComponent.method_992(0, frameHeight - 16, 0, 80, 160, 16);

        Font font = mc.font;
        font.draw(this.title, 18.0F, 7.0F, -256);
        for (int i = 0; i < this.lines.size(); i++) {
            font.draw(this.lines.get(i), 18.0F, 18.0F + i * LINE_STEP, this.bodyColor);
        }
        return elapsed < DISPLAY_MS ? Toast.Visibility.SHOW : Toast.Visibility.HIDE;
    }
}
