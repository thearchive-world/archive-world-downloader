// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core.report;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

public final class DownloadCountsBuilder {
    private final Set<UUID> entities = new HashSet<>();
    private final Set<String> containers = new LinkedHashSet<>();

    /** Observe one captured entity, deduplicated by UUID. */
    public void addEntity(UUID uuid) {
        entities.add(uuid);
    }

    public void addContainer(String containerId) {
        containers.add(containerId);
    }

    public void removeContainer(String containerId) {
        containers.remove(containerId);
    }

    public int containerCount() {
        return containers.size();
    }

    /** The live deduplicated entity count. */
    public int entityCount() {
        return entities.size();
    }
}
