// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

/**
 * Judges a removal by the entity's kind: a living one, which has health, is dropped as a death when the end signal came
 * with no health left, a thrown one is dropped when the end signal came, and a firework when the burst signal came.
 * With the pickup rules on, an item, an arrow or an experience orb taken right before its removal is dropped as a
 * pickup, and otherwise an item or an arrow taken late as a late pickup; {@link EntityStreamEvent} says what the two
 * take signs mean. An item no pickup rule dropped whose hopper verdict is {@link EntityStreamEvent#HOPPER_AT} is
 * dropped as a hopper drop, with the pickup rules on or off. Every other removal is kept.
 */
public final class RemovalRules {
    public enum Kind {
        LIVING, THROWN, FIREWORK, ITEM, ARROW, XP_ORB, OTHER
    }

    enum Verdict {
        KEEP, DEATH, PROJECTILE_END, PICKUP, LATE_PICKUP, HOPPER
    }

    private RemovalRules() {}

    static Verdict decide(Kind kind, EntityStreamEvent event, boolean pickupRules) {
        switch (kind) {
            case LIVING:
                return event.endSignal() && event.health() <= 0.0f ? Verdict.DEATH : Verdict.KEEP;
            case THROWN:
                return event.endSignal() ? Verdict.PROJECTILE_END : Verdict.KEEP;
            case FIREWORK:
                return event.burstSignal() ? Verdict.PROJECTILE_END : Verdict.KEEP;
            case ITEM:
                Verdict pickup = pickup(event, pickupRules);
                if (pickup != Verdict.KEEP) {
                    return pickup;
                }
                return event.hopper() == EntityStreamEvent.HOPPER_AT ? Verdict.HOPPER : Verdict.KEEP;
            case ARROW:
                return pickup(event, pickupRules);
            case XP_ORB:
                return pickupRules && event.takenRightBefore() ? Verdict.PICKUP : Verdict.KEEP;
            default:
                return Verdict.KEEP;
        }
    }

    private static Verdict pickup(EntityStreamEvent event, boolean pickupRules) {
        if (pickupRules && event.takenRightBefore()) {
            return Verdict.PICKUP;
        }
        return pickupRules && event.takenLate() ? Verdict.LATE_PICKUP : Verdict.KEEP;
    }
}
