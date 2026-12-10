// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import java.util.UUID;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.Session;

/** The id singleplayer gives the account's player, which names that player's advancements and statistics files. */
final class SingleplayerId {
    private SingleplayerId() {}

    /** The account's profile id, or the id derived from its name when the account carries none. */
    static UUID of(Session user) {
        return EntityPlayer.getUUID(user.getProfile());
    }
}
