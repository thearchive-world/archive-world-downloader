// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

/**
 * Judges a removal by the entity's kind: a living one, which has health, is dropped as a death when the end signal came
 * with no health left, a thrown one is dropped when the end signal came, a firework when the burst signal came, and any
 * other kind is kept.
 */
public final class RemovalRules {
    public enum Kind {
        LIVING, THROWN, FIREWORK, OTHER
    }

    enum Verdict {
        KEEP, DEATH, PROJECTILE_END
    }

    private RemovalRules() {}

    static Verdict decide(Kind kind, EntityStreamEvent event) {
        switch (kind) {
            case LIVING:
                return event.endSignal() && event.health() <= 0.0f ? Verdict.DEATH : Verdict.KEEP;
            case THROWN:
                return event.endSignal() ? Verdict.PROJECTILE_END : Verdict.KEEP;
            case FIREWORK:
                return event.burstSignal() ? Verdict.PROJECTILE_END : Verdict.KEEP;
            default:
                return Verdict.KEEP;
        }
    }
}
