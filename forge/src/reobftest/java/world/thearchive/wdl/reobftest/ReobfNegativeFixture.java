// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.reobftest;

import java.util.List;
import net.minecraft.wdlfixture.AbsentFieldType;
import net.minecraft.wdlfixture.AbsentReturnType;
import net.minecraft.wdlfixture.AbsentSignatureType;
import org.jspecify.annotations.Nullable;

// Each field and static method here is an offender the scan must report: the constant and the returned string are
// SRG-shaped but name no Minecraft member. The types of ANNOTATED_FIELD and annotatedReturn are net/minecraft classes
// the oracle lacks, and ANNOTATED_SIGNATURE_FIELD names one only in its generic signature.
public final class ReobfNegativeFixture {
    private ReobfNegativeFixture() {}

    public static final String BOGUS_FIELD_SEARGE_ID = "field_00000000_zz";

    public static final @Nullable AbsentFieldType ANNOTATED_FIELD = null;

    public static final @Nullable List<AbsentSignatureType> ANNOTATED_SIGNATURE_FIELD = null;

    public static @Nullable AbsentReturnType annotatedReturn() {
        return null;
    }

    public static String bogusMethodLiteral() {
        return "func_00000000_zz";
    }
}
