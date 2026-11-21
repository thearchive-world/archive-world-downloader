// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/**
 * The hopper carts in view by id, and the cart waits of item removals open on each. The network thread and the client
 * thread both write, so every write is one atomic step on a concurrent map of records that never change: a seed goes in
 * only where no cart is, and a move or a drop acts only on the cart with the spawn number it names. A wait closes at
 * most once, and at a hopper only when a move no longer than the lookahead on any axis swept the cart's reach over the
 * item.
 */
public final class HopperCarts {
    /** The spawn number of a cart seeded from what was already in view; the stream's spawn numbers start at 1. */
    public static final long SEEDED = 0L;

    private static final double WIRE_STEP = 1.0 / 4096.0;
    private static final Wait[] NO_WAITS = new Wait[0];

    private final ConcurrentHashMap<Integer, Cart> carts = new ConcurrentHashMap<>();

    public void spawned(int id, long spawnNumber, String dimension, double x, double y, double z) {
        Cart replaced = carts.put(id, new Cart(spawnNumber, dimension, x, y, z, false, NO_WAITS));
        if (replaced != null) {
            closeWaits(replaced);
        }
    }

    public void seeded(int id, String dimension, double x, double y, double z) {
        carts.putIfAbsent(id, new Cart(SEEDED, dimension, x, y, z, false, NO_WAITS));
    }

    /** The {@code {x, y, z}} of the cart held under {@code id} with {@code spawnNumber}, or {@code null}. */
    public double @Nullable [] position(int id, long spawnNumber) {
        Cart cart = carts.get(id);
        return cart != null && cart.spawnNumber == spawnNumber ? new double[] { cart.x, cart.y, cart.z } : null;
    }

    /** Moves the cart along {@code path}, its {@code x, y, z} triples in order with the new position last. */
    public void moved(int id, long spawnNumber, double[] path, HopperRule rule) {
        Cart[] replaced = new Cart[1];
        carts.computeIfPresent(id, (key, cart) -> {
            if (cart.spawnNumber != spawnNumber) {
                return cart;
            }
            replaced[0] = cart;
            int end = path.length - 3;
            return movedTo(cart, path[end], path[end + 1], path[end + 2]);
        });
        Cart old = replaced[0];
        if (old != null) {
            closeWaitsAlong(old, path, rule);
        }
    }

    public void drop(int id, long spawnNumber) {
        Cart[] removed = new Cart[1];
        carts.computeIfPresent(id, (key, cart) -> {
            if (cart.spawnNumber != spawnNumber) {
                return cart;
            }
            removed[0] = cart;
            return null;
        });
        Cart old = removed[0];
        if (old != null) {
            closeWaits(old);
        }
    }

    public void dropSeeded() {
        for (Map.Entry<Integer, Cart> entry : carts.entrySet()) {
            Cart cart = entry.getValue();
            if (cart.spawnNumber == SEEDED && carts.remove(entry.getKey(), cart)) {
                closeWaits(cart);
            }
        }
    }

    /**
     * Opens a wait on {@code event} for every moving cart of {@code dimension} whose reach grown by the lookahead holds
     * the item at {@code x, y, z}.
     */
    public void openWaits(EntityStreamEvent event, String dimension, double x, double y, double z, HopperRule rule) {
        for (Integer id : carts.keySet()) {
            carts.computeIfPresent(id, (key, cart) -> {
                if (!cart.moving || !cart.dimension.equals(dimension)
                        || !rule.inCartLookahead(x, y, z, cart.x, cart.y, cart.z)) {
                    return cart;
                }
                // Opened in the step that puts the record holding it, so a racing drop either misses it or closes it.
                event.openCartWait();
                return withWait(cart, new Wait(event, x, y, z));
            });
        }
    }

    public boolean reaches(String dimension, double x, double y, double z, HopperRule rule) {
        for (Cart cart : carts.values()) {
            if (cart.dimension.equals(dimension) && rule.inCartReach(x, y, z, cart.x, cart.y, cart.z)) {
                return true;
            }
        }
        return false;
    }

    private static Cart movedTo(Cart cart, double x, double y, double z) {
        boolean moved = Math.abs(x - cart.x) > WIRE_STEP || Math.abs(y - cart.y) > WIRE_STEP
                || Math.abs(z - cart.z) > WIRE_STEP;
        return new Cart(cart.spawnNumber, cart.dimension, x, y, z, moved, NO_WAITS);
    }

    private static Cart withWait(Cart cart, Wait wait) {
        Wait[] waits = Arrays.copyOf(cart.waits, cart.waits.length + 1);
        waits[cart.waits.length] = wait;
        return new Cart(cart.spawnNumber, cart.dimension, cart.x, cart.y, cart.z, cart.moving, waits);
    }

    private static void closeWaits(Cart cart) {
        for (Wait wait : cart.waits) {
            wait.event.closeCartWait(false);
        }
    }

    private static void closeWaitsAlong(Cart cart, double[] path, HopperRule rule) {
        int end = path.length - 3;
        boolean jumped = rule.pastLookahead(cart.x, cart.y, cart.z, path[end], path[end + 1], path[end + 2]);
        for (Wait wait : cart.waits) {
            wait.event.closeCartWait(!jumped && swept(cart, wait, path, rule));
        }
    }

    private static boolean swept(Cart cart, Wait wait, double[] path, HopperRule rule) {
        double fromX = cart.x;
        double fromY = cart.y;
        double fromZ = cart.z;
        for (int i = 0; i < path.length; i += 3) {
            if (rule.inCartSweep(wait.x, wait.y, wait.z, fromX, fromY, fromZ, path[i], path[i + 1], path[i + 2])) {
                return true;
            }
            fromX = path[i];
            fromY = path[i + 1];
            fromZ = path[i + 2];
        }
        return false;
    }

    private static final class Cart {
        final long spawnNumber;
        final String dimension;
        final double x;
        final double y;
        final double z;
        final boolean moving;
        final Wait[] waits;

        Cart(long spawnNumber, String dimension, double x, double y, double z, boolean moving, Wait[] waits) {
            this.spawnNumber = spawnNumber;
            this.dimension = dimension;
            this.x = x;
            this.y = y;
            this.z = z;
            this.moving = moving;
            this.waits = waits;
        }
    }

    private static final class Wait {
        final EntityStreamEvent event;
        final double x;
        final double y;
        final double z;

        Wait(EntityStreamEvent event, double x, double y, double z) {
            this.event = event;
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }
}
