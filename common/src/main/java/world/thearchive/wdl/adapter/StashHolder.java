// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import org.jspecify.annotations.Nullable;

final class StashHolder {
    private @Nullable CompoundTag tag;
    private byte @Nullable [] packed;
    private boolean packFailed;
    private final @Nullable String recordedTypeId;

    private StashHolder(CompoundTag tag, @Nullable String recordedTypeId) {
        this.tag = tag;
        this.recordedTypeId = recordedTypeId;
    }

    static StashHolder of(CompoundTag tag) {
        return of(tag, null);
    }

    static StashHolder of(CompoundTag tag, @Nullable String recordedTypeId) {
        return new StashHolder(tag, recordedTypeId);
    }

    @Nullable
    String recordedTypeId() {
        return recordedTypeId;
    }

    boolean isPacked() {
        return packed != null;
    }

    boolean shouldCompact() {
        return tag != null && !packFailed;
    }

    /**
     * A failed pack keeps the live tree (the data stays intact) and retires this holder from packing, so a failure
     * cannot be retried every tick against the same bytes.
     */
    void compact() throws IOException {
        CompoundTag live = tag;
        if (live == null) {
            return;
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try {
            NbtIo.writeCompressed(live, bytes);
        } catch (IOException e) {
            packFailed = true;
            throw e;
        }
        packed = bytes.toByteArray();
        tag = null;
    }

    CompoundTag unpack() throws IOException {
        CompoundTag live = tag;
        if (live != null) {
            return live;
        }
        byte[] bytes = packed;
        if (bytes == null) {
            throw new IOException("stash holder holds neither a tag nor packed bytes");
        }
        return NbtIo.readCompressed(new ByteArrayInputStream(bytes), NbtAccounter.unlimitedHeap());
    }
}
