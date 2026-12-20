// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.reobftest;

import net.minecraft.wdlfixture.AbsentFieldType;
import net.minecraft.wdlfixture.AbsentReturnType;
import org.jspecify.annotations.Nullable;

// Each field and static method here is an offender the scan must report: the constant and the returned string are
// SRG-shaped but name no Minecraft member, and the annotated field's and method's types are net/minecraft classes the
// oracle lacks.
public final class ReobfNegativeFixture {
    private ReobfNegativeFixture() {}

    public static final String BOGUS_FIELD_SEARGE_ID = "field_00000000_zz";

    public static final @Nullable AbsentFieldType ANNOTATED_FIELD = null;

    public static @Nullable AbsentReturnType annotatedReturn() {
        return null;
    }

    public static String bogusMethodLiteral() {
        return "func_00000000_zz";
    }
}
