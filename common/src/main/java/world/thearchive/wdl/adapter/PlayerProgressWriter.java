// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.core.AtomicFileWrite;

/**
 * Each file is written fail-soft and per file: a throw is logged and swallowed, never propagated, because this runs
 * inside the {@link AsyncSaveWriter} finalizer where a throw would mark the whole save FAILED. Each file goes through
 * {@link AtomicFileWrite} so a swallowed failure cannot also destroy the copy a resume found on disk.
 */
final class PlayerProgressWriter {
    private static final Logger LOGGER = LogManager.getLogger(PlayerProgressWriter.class);

    private PlayerProgressWriter() {}

    static void write(Path saveRoot, @Nullable CapturedProgress progress) {
        if (progress == null) {
            return;
        }
        List<UUID> ids = progress.playerUuid().equals(progress.singleplayerUuid())
                ? Collections.singletonList(progress.playerUuid())
                : Arrays.asList(progress.playerUuid(), progress.singleplayerUuid());
        for (UUID id : ids) {
            String fileName = id + ".json";
            if (progress.advancementsJson() != null) {
                writeFile(saveRoot.resolve("advancements"), fileName, progress.advancementsJson());
            }
            if (progress.statsJson() != null) {
                writeFile(saveRoot.resolve("stats"), fileName, progress.statsJson());
            }
        }
    }

    private static void writeFile(Path directory, String fileName, byte[] bytes) {
        try {
            AtomicFileWrite.write(directory.resolve(fileName), bytes);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("failed to write the player progress file {}", directory.resolve(fileName), e);
        }
    }
}
