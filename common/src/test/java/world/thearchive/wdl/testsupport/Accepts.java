// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.testsupport;

import java.util.function.BooleanSupplier;

public final class Accepts implements BooleanSupplier {
    private final boolean answer;
    private int calls;

    public Accepts(boolean answer) {
        this.answer = answer;
    }

    public int calls() {
        return calls;
    }

    @Override
    public boolean getAsBoolean() {
        calls++;
        return answer;
    }
}
