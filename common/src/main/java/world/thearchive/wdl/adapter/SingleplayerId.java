// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;

/** The id this client's own singleplayer gives a login, chosen the way the integrated server's login chooses it. */
final class SingleplayerId {
    private SingleplayerId() {}

    static UUID of(GameProfile profile, String loginName) {
        return loginName.equalsIgnoreCase(profile.getName()) ? profile.getId()
                : UUIDUtil.createOfflinePlayerUUID(loginName);
    }
}
