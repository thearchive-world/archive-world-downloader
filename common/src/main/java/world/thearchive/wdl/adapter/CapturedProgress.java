// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

record CapturedProgress(
        UUID playerUuid, UUID singleplayerUuid, byte @Nullable [] advancementsJson, byte @Nullable [] statsJson) {}
