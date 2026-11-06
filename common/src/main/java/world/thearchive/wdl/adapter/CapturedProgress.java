// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

final class CapturedProgress {
    private final UUID playerUuid;
    private final UUID singleplayerUuid;
    private final byte @Nullable [] statsJson;

    CapturedProgress(UUID playerUuid, UUID singleplayerUuid, byte @Nullable [] statsJson) {
        this.playerUuid = playerUuid;
        this.singleplayerUuid = singleplayerUuid;
        this.statsJson = statsJson;
    }

    UUID playerUuid() {
        return playerUuid;
    }

    UUID singleplayerUuid() {
        return singleplayerUuid;
    }

    byte @Nullable [] statsJson() {
        return statsJson;
    }
}
