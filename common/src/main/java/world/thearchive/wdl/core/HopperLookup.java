// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import org.jspecify.annotations.Nullable;

/** The blocks as the hopper rule reads them, called on the client thread. */
public interface HopperLookup {
    enum Block {
        /**
         * Not known: the chunk is not loaded or is one the lookup knows another mod cached, or the position is outside
         * the world's height.
         */
        UNLOADED,
        /** A hopper whose state lets it take items. */
        HOPPER_ENABLED,
        /** A hopper whose state stops it. */
        HOPPER_DISABLED,
        /**
         * A block the rule takes to stop a hopper below it from taking loose items, such as one with a block entity or
         * a full cube.
         */
        BLOCKING,
        /** A block with an empty collision shape, which an item falls through. */
        EMPTY,
        /** Any other block: a hopper below it takes only the items inside its own area. */
        OTHER
    }

    Block at(int x, int y, int z);

    /** The client world's dimension id, spelled as the entity stream spells it; {@code null} without a world. */
    @Nullable
    String dimension();

    /** Whether an entity a hopper below would pull from, such as a chest or hopper minecart, is in that block space. */
    boolean containerEntityIn(int x, int y, int z);
}
