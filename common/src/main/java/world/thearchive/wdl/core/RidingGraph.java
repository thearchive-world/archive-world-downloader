// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Which entity rides which, as the passengers packets name them: a vehicle's packet seats the riders it names and
 * unseats its riders it no longer names. A vehicle's removal ends its riders' riding at the first time packet at least
 * {@link #CLEAR_TICKS} past the first one after the removal, unless a passengers packet seats or unseats the rider
 * first, so a rider removed together with its vehicle still rides at its own removal. The graph is read and written on
 * the network thread only.
 */
public final class RidingGraph {
    static final long CLEAR_TICKS = 20L;

    private final Map<Integer, Ride> rides = new HashMap<>();

    public void passengers(int vehicleId, int[] riderIds) {
        rides.values().removeIf(ride -> ride.vehicleId == vehicleId);
        for (int riderId : riderIds) {
            rides.put(riderId, new Ride(vehicleId));
        }
    }

    public void removed(int id) {
        rides.remove(id);
        for (Ride ride : rides.values()) {
            if (ride.vehicleId == id) {
                ride.clearPending = true;
            }
        }
    }

    public void time(long gameTime) {
        Iterator<Ride> all = rides.values().iterator();
        while (all.hasNext()) {
            Ride ride = all.next();
            if (!ride.clearPending) {
                continue;
            }
            if (!ride.based) {
                ride.based = true;
                ride.base = gameTime;
            } else if (gameTime - ride.base >= CLEAR_TICKS) {
                all.remove();
            }
        }
    }

    public boolean riding(int id) {
        return rides.containsKey(id);
    }

    private static final class Ride {
        final int vehicleId;
        boolean clearPending;
        boolean based;
        long base;

        Ride(int vehicleId) {
            this.vehicleId = vehicleId;
        }
    }
}
