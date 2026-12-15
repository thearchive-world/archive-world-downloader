// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.testsupport;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class LyingZips {
    private static final int CENTRAL_HEADER_SIGNATURE = 0x02014b50;
    private static final int CENTRAL_HEADER_LENGTH = 46;
    private static final int UNCOMPRESSED_SIZE_OFFSET = 24;

    private LyingZips() {}

    /**
     * Rewrites the uncompressed size the central directory records for {@code entryName}, leaving the entry's data as
     * written, so the zip claims a size its stream does not deliver.
     */
    public static void claimUncompressedSize(Path zip, String entryName, int claimedSize) throws IOException {
        byte[] bytes = Files.readAllBytes(zip);
        // The central directory follows every entry's data, so the name's last occurrence is its central record.
        int header = new String(bytes, StandardCharsets.ISO_8859_1).lastIndexOf(entryName) - CENTRAL_HEADER_LENGTH;
        ByteBuffer fields = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        if (header < 0 || fields.getInt(header) != CENTRAL_HEADER_SIGNATURE) {
            throw new IllegalStateException("no central directory record for " + entryName + " in " + zip);
        }
        fields.putInt(header + UNCOMPRESSED_SIZE_OFFSET, claimedSize);
        Files.write(zip, bytes);
    }
}
