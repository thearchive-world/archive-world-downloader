// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.EnumSet;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class OpenClickIntentReadOnlyTest {
    private static final long WINDOW = 400L;
    private static final int STEPS = 10_000;
    private static final long[] BLOCK_KEYS = { 11L, 12L, 13L, 14L };
    private static final int[] ENTITY_IDS = { 21, 22, 23, 24 };

    @Test
    void accessorsChangeNoResolve() {
        OpenClickIntent untouched = new OpenClickIntent(WINDOW);
        OpenClickIntent read = new OpenClickIntent(WINDOW);
        Random random = new Random(114L);
        Set<OpenClickIntent.Target> outcomes = EnumSet.noneOf(OpenClickIntent.Target.class);
        long tick = 0L;
        for (int step = 0; step < STEPS; step++) {
            tick += random.nextInt(61);
            int key = random.nextInt(BLOCK_KEYS.length);
            switch (random.nextInt(6)) {
                case 0:
                    untouched.recordBlockClick(BLOCK_KEYS[key], tick);
                    read.recordBlockClick(BLOCK_KEYS[key], tick);
                    break;
                case 1:
                    boolean menuIncapable = random.nextBoolean();
                    untouched.recordEntityClick(ENTITY_IDS[key], tick, menuIncapable);
                    read.recordEntityClick(ENTITY_IDS[key], tick, menuIncapable);
                    break;
                case 2:
                    untouched.recordVehicleOpenIntent(ENTITY_IDS[key], tick);
                    read.recordVehicleOpenIntent(ENTITY_IDS[key], tick);
                    break;
                case 3:
                    untouched.dismissEntityClick(ENTITY_IDS[key]);
                    read.dismissEntityClick(ENTITY_IDS[key]);
                    break;
                case 4:
                    OpenClickIntent.Target expected = untouched.resolve(tick);
                    assertEquals(expected, read.resolve(tick), "resolve at step " + step);
                    outcomes.add(expected);
                    break;
                default:
                    untouched.clear();
                    read.clear();
                    break;
            }
            read.pendingTarget();
            read.lastClickTick();
            read.blockPosKey();
            read.vehicleId();
        }
        assertEquals(EnumSet.allOf(OpenClickIntent.Target.class), outcomes,
                "the stream reaches every resolve outcome, so the comparison covers each of them");
    }
}
