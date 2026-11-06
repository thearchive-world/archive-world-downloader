// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.platform;

import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/** Decides, from facts the loader bridge reads, when the client has left a play connection. */
public final class LeaveEdge<L> {
    private @Nullable L firedFor;
    private @Nullable L previous;

    /** Returns true once per listener when the client's level clears with its channel closed and the entity live. */
    public boolean shouldFireAtUnload(L listener, boolean levelIsTheClients, boolean connected, boolean removed) {
        if (!levelIsTheClients || connected || removed || firedFor == listener) {
            return false;
        }
        firedFor = listener;
        return true;
    }

    /** Returns true when the last sampled listener left with its channel closed and the unload edge missed it. */
    public boolean shouldFireAtTickEnd(@Nullable L current, Predicate<L> connected) {
        L last = previous;
        boolean fire = last != null && last != current && !connected.test(last) && firedFor != last;
        previous = current;
        if (firedFor != current) {
            firedFor = null;
        }
        return fire;
    }
}
