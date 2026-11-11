// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

/** Binds each shoulder the client sees fill to the owned parrot it saw vanish beside the player just before. */
final class ShoulderWatch {
    static final int WINDOW_TICKS = 20;

    enum Side {
        LEFT("ShoulderEntityLeft"),
        RIGHT("ShoulderEntityRight");

        private final String key;

        Side(String key) {
            this.key = key;
        }

        String key() {
            return key;
        }
    }

    record Sighting(UUID uuid, int variant, boolean dying, boolean touching, @Nullable CompoundTag tag,
            ResourceKey<Level> dimension) {}

    record Bound(UUID uuid, int variant, CompoundTag tag, ResourceKey<Level> dimension) {}

    private record Logged(Bound parrot, long tick) {}

    private static final class SideState {
        private @Nullable Integer variant;
        private @Nullable Bound bound;
        private @Nullable Integer markedVariant;
        private @Nullable Integer keptVariant;
        private long keptUntil;
    }

    private final int windowTicks;
    private long now = -1;
    private @Nullable Object lastPlayer;
    private @Nullable Object lastLevel;
    private final List<Logged> log = new ArrayList<>();
    private final SideState leftShoulder = new SideState();
    private final SideState rightShoulder = new SideState();
    private final Map<UUID, Bound> bindings = new LinkedHashMap<>();
    private final Map<UUID, Bound> pendingFallbacks = new LinkedHashMap<>();
    private final Set<UUID> everBound = new HashSet<>();
    private final Set<Integer> sinceStartEmptied = new HashSet<>();
    private final Set<Integer> reboundAfterEmpty = new HashSet<>();

    ShoulderWatch(int windowTicks) {
        this.windowTicks = windowTicks;
    }

    /**
     * Identity is the signal for a respawn or a world change, which make every nearby parrot vanish at once, so a tick
     * whose {@code player} or {@code level} object differs from the last one logs none of {@code vanished}. Returns the
     * parrots bound this tick.
     */
    List<UUID> tick(Object player, Object level, @Nullable Integer left, @Nullable Integer right,
            List<Sighting> vanished, Predicate<UUID> inLevel) {
        now++;
        boolean newPlayer = player != lastPlayer;
        if (newPlayer || level != lastLevel) {
            log.clear();
        } else {
            logVanished(vanished);
        }
        if (newPlayer) {
            keepSidesForRefill();
        }
        lastPlayer = player;
        lastLevel = level;
        log.removeIf(entry -> inLevel.test(entry.parrot().uuid()));
        unbindReappeared(inLevel);
        log.removeIf(entry -> now - entry.tick() > windowTicks);
        List<UUID> bound = new ArrayList<>();
        applySide(leftShoulder, left, bound);
        applySide(rightShoulder, right, bound);
        return bound;
    }

    private void logVanished(List<Sighting> vanished) {
        for (Sighting sighting : vanished) {
            CompoundTag tag = sighting.tag();
            if (sighting.touching() && !sighting.dying() && tag != null) {
                log.add(new Logged(new Bound(sighting.uuid(), sighting.variant(), tag, sighting.dimension()), now));
            }
        }
    }

    private void keepSidesForRefill() {
        for (SideState state : List.of(leftShoulder, rightShoulder)) {
            if (state.variant != null) {
                state.keptVariant = state.variant;
                state.keptUntil = now + windowTicks;
            }
        }
    }

    private void unbindReappeared(Predicate<UUID> inLevel) {
        Iterator<Bound> held = bindings.values().iterator();
        while (held.hasNext()) {
            Bound parrot = held.next();
            if (inLevel.test(parrot.uuid())) {
                held.remove();
                pendingFallbacks.put(parrot.uuid(), parrot);
                for (SideState state : List.of(leftShoulder, rightShoulder)) {
                    if (parrot.equals(state.bound)) {
                        state.bound = null;
                    }
                }
            }
        }
    }

    private void applySide(SideState state, @Nullable Integer reading, List<UUID> bound) {
        Integer kept = state.keptVariant;
        if (kept != null) {
            boolean waiting = now <= state.keptUntil;
            if (waiting && kept.equals(reading)) {
                state.keptVariant = null;
                return;
            }
            if (waiting && reading == null) {
                return;
            }
            state.keptVariant = null;
            empty(state);
        }
        if (Objects.equals(state.variant, reading)) {
            return;
        }
        if (state.variant != null) {
            empty(state);
        }
        if (reading != null) {
            fill(state, reading, bound);
        }
    }

    private void empty(SideState state) {
        Integer marked = state.markedVariant;
        if (marked != null) {
            sinceStartEmptied.add(marked);
            state.markedVariant = null;
        }
        state.bound = null;
        state.variant = null;
    }

    private void fill(SideState state, int variant, List<UUID> bound) {
        state.variant = variant;
        Logged match = newestOf(variant);
        if (match != null) {
            Bound parrot = match.parrot();
            UUID uuid = parrot.uuid();
            log.removeIf(entry -> entry.parrot().uuid().equals(uuid));
            bindings.put(uuid, parrot);
            pendingFallbacks.remove(uuid);
            everBound.add(uuid);
            if (sinceStartEmptied.contains(variant)) {
                reboundAfterEmpty.add(variant);
            }
            state.bound = parrot;
            bound.add(uuid);
        } else if (now <= windowTicks) {
            state.markedVariant = variant;
        }
    }

    private @Nullable Logged newestOf(int variant) {
        for (int i = log.size() - 1; i >= 0; i--) {
            Logged entry = log.get(i);
            if (entry.parrot().variant() == variant) {
                return entry;
            }
        }
        return null;
    }

    boolean holds(UUID uuid) {
        return bindings.containsKey(uuid);
    }

    boolean holdsAny() {
        return !bindings.isEmpty();
    }

    boolean everBound(UUID uuid) {
        return everBound.contains(uuid);
    }

    void noteBuffered(UUID uuid) {
        pendingFallbacks.remove(uuid);
    }

    @Nullable
    Bound bound(Side side) {
        return state(side).bound;
    }

    @Nullable
    Integer lastSeen(Side side) {
        return state(side).variant;
    }

    boolean setSinceStart(Side side) {
        return state(side).markedVariant != null;
    }

    private SideState state(Side side) {
        return side == Side.LEFT ? leftShoulder : rightShoulder;
    }

    boolean sinceStartEmptied(int variant) {
        return sinceStartEmptied.contains(variant);
    }

    boolean reboundAfterEmpty(int variant) {
        return reboundAfterEmpty.contains(variant);
    }

    /**
     * Every bound tag that has no other copy: each binding still held, and each binding ended by a reappearance whose
     * fresh copy has not reached the entity buffer since.
     */
    List<Bound> unwrittenFallbacks() {
        List<Bound> unwritten = new ArrayList<>(bindings.values());
        unwritten.addAll(pendingFallbacks.values());
        return unwritten;
    }
}
