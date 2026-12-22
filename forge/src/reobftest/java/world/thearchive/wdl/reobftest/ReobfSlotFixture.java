// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.reobftest;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiSlot;

// GuiSlot's mouseClicked(int, int, double, double) is a renamed method beside a mouseClicked of another descriptor, in
// the same hierarchy, whose real name is mouseClicked.
public abstract class ReobfSlotFixture extends GuiSlot {
    protected ReobfSlotFixture(Minecraft minecraft, int width, int height, int top, int bottom, int slotHeight) {
        super(minecraft, width, height, top, bottom, slotHeight);
    }

    protected boolean renamedOverload() {
        return super.mouseClicked(0, 0, 0.0, 0.0);
    }
}
