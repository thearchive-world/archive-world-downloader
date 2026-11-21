// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CountedGameTimeTest {
    private final CountedGameTime gameTime = new CountedGameTime();

    @Test
    void theFirstTimePacketCounts() {
        assertEquals(0L, gameTime.count());
        gameTime.time(1000L);
        assertEquals(1L, gameTime.count());
    }

    @Test
    void aPacketTwentyTicksLaterCounts() {
        gameTime.time(1000L);
        gameTime.time(1020L);
        assertEquals(2L, gameTime.count());
    }

    @Test
    void aCountedPacketIsTheBaseTheNextIsMeasuredFrom() {
        gameTime.time(1000L);
        gameTime.time(1020L);
        gameTime.time(1030L);
        assertEquals(2L, gameTime.count());
        gameTime.time(1040L);
        assertEquals(3L, gameTime.count());
    }

    @Test
    void aPacketNineteenTicksLaterDoesNot() {
        gameTime.time(1000L);
        gameTime.time(1019L);
        assertEquals(1L, gameTime.count());
        gameTime.time(1020L);
        assertEquals(2L, gameTime.count());
    }

    @Test
    void aMarkIsLiveUntilTheSecondCountedPacket() {
        long mark = gameTime.count();
        assertEquals(0L, mark);
        assertTrue(gameTime.live(mark));
        gameTime.time(1000L);
        assertTrue(gameTime.live(mark));
        gameTime.time(1020L);
        assertFalse(gameTime.live(mark));
    }

    @Test
    void aStepBackEndsEveryMark() {
        gameTime.time(1000L);
        long mark = gameTime.count();
        assertEquals(1L, mark);
        gameTime.time(900L);
        assertFalse(gameTime.live(mark));
        long countAfterStepBack = gameTime.count();
        gameTime.time(920L);
        assertEquals(countAfterStepBack + 1L, gameTime.count());
    }

    @Test
    void aJumpOfMoreThanTwoHundredTicksEndsEveryMark() {
        gameTime.time(1000L);
        long mark = gameTime.count();
        gameTime.time(1201L);
        assertFalse(gameTime.live(mark));

        CountedGameTime noJump = new CountedGameTime();
        noJump.time(1000L);
        long noJumpMark = noJump.count();
        noJump.time(1200L);
        assertEquals(2L, noJump.count());
        assertTrue(noJump.live(noJumpMark));
    }

    @Test
    void aStepBackDoesNotCountItself() {
        gameTime.time(1000L);
        gameTime.time(900L);
        long countAfterStepBack = gameTime.count();
        gameTime.time(919L);
        assertEquals(countAfterStepBack, gameTime.count());
        gameTime.time(920L);
        assertEquals(countAfterStepBack + 1L, gameTime.count());
    }

    @Test
    void anEqualGameTimeIsNoStepBack() {
        gameTime.time(1000L);
        gameTime.time(1000L);
        assertEquals(1L, gameTime.count());
        assertTrue(gameTime.live(1L));
    }

    @Test
    void aStepBackIsMeasuredFromThePreviousPacket() {
        gameTime.time(1000L);
        long mark = gameTime.count();
        gameTime.time(1019L);
        assertTrue(gameTime.live(mark));
        gameTime.time(1010L);
        assertFalse(gameTime.live(mark));
    }

    @Test
    void aMarkMadeAfterStepBackEndsTwoCountedPacketsLater() {
        gameTime.time(1000L);
        gameTime.time(900L);
        long mark = gameTime.count();
        gameTime.time(920L);
        assertTrue(gameTime.live(mark));
        gameTime.time(940L);
        assertFalse(gameTime.live(mark));
    }

    @Test
    void aJumpIsMeasuredFromThePreviousPacket() {
        gameTime.time(1000L);
        long mark = gameTime.count();
        assertEquals(1L, mark);
        gameTime.time(1019L);
        gameTime.time(1210L);
        assertEquals(2L, gameTime.count());
        assertTrue(gameTime.live(mark));
    }

    @Test
    void theStaticLiveAgreesWithTheInstanceLive() {
        for (int count = 0; count <= 4; count++) {
            assertEquals(count, gameTime.count());
            for (long mark = 0L; mark <= 3L; mark++) {
                assertEquals(gameTime.live(mark), CountedGameTime.live(mark, gameTime.count()), count + "/" + mark);
            }
            gameTime.time(1000L + 20L * count);
        }
        assertTrue(CountedGameTime.live(3L, 4L));
        assertFalse(CountedGameTime.live(2L, 4L));
    }
}
