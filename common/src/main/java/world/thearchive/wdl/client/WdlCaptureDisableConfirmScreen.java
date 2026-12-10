// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.client;

import it.unimi.dsi.fastutil.booleans.BooleanConsumer;
import net.minecraft.client.gui.GuiYesNo;
import net.minecraft.util.text.ITextComponent;

/**
 * Unlike a plain {@link GuiYesNo} it holds the exit choices inert for a moment, so the consequence-naming prompt cannot
 * be clicked through on reflex.
 */
final class WdlCaptureDisableConfirmScreen extends GuiYesNo {
    private static final int DANGER_DELAY_TICKS = 20;

    WdlCaptureDisableConfirmScreen(BooleanConsumer callback, ITextComponent title, ITextComponent message,
            ITextComponent disableButton, ITextComponent keepButton) {
        // This band's GuiYesNo draws the title in a fixed white, so the amber name in the title rides the legacy
        // section codes getFormattedText emits (getString would strip them).
        super((confirmed, dialogId) -> callback.accept(confirmed), title.getFormattedText(), message.getString(),
                disableButton.getString(), keepButton.getString(), 0);
    }

    @Override
    protected void initGui() {
        super.initGui();
        setButtonDelay(DANGER_DELAY_TICKS);
    }
}
