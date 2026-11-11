// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.ShoulderWatch.Side;
import world.thearchive.wdl.adapter.ShoulderWatch.Sighting;
import world.thearchive.wdl.testsupport.EntityFixtures;
import world.thearchive.wdl.testsupport.TestRegistries;

class ShoulderWatchTest {
    private static final UUID KIWI = UUID.fromString("3c5e8a14-27b9-4f60-9d13-a8e4f2b07c51");
    private static final UUID POLLY = UUID.fromString("91d0b6f2-4a3e-4c78-b5e9-0f62c1d7a384");
    private static final int GREEN = 2;
    private static final int BLUE = 1;
    private static final Object PLAYER_A = new Object();
    private static final Object PLAYER_B = new Object();
    private static final Object LEVEL_A = new Object();
    private static final Object LEVEL_B = new Object();
    private static final Predicate<UUID> NOTHING_IN_LEVEL = uuid -> false;

    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.frozen();
    }

    private static Sighting vanish(UUID uuid, int variant) {
        return new Sighting(uuid, variant, false, true, EntityFixtures.entity("minecraft:parrot", uuid),
                Level.OVERWORLD);
    }

    private static ShoulderWatch watch() {
        return new ShoulderWatch(ShoulderWatch.WINDOW_TICKS);
    }

    /** Past the start's window, so an unmatched fill is not taken for one set since before the download began. */
    private static ShoulderWatch started() {
        ShoulderWatch watch = watch();
        idle(watch, ShoulderWatch.WINDOW_TICKS + 1, null);
        return watch;
    }

    private static List<UUID> step(ShoulderWatch watch, @Nullable Integer left, Sighting... vanished) {
        return watch.tick(PLAYER_A, LEVEL_A, left, null, List.of(vanished), NOTHING_IN_LEVEL);
    }

    private static List<UUID> stepAs(ShoulderWatch watch, Object player, Object level, @Nullable Integer left,
            Sighting... vanished) {
        return watch.tick(player, level, left, null, List.of(vanished), NOTHING_IN_LEVEL);
    }

    private static List<UUID> stepWithPresent(ShoulderWatch watch, @Nullable Integer left, UUID present) {
        return watch.tick(PLAYER_A, LEVEL_A, left, null, List.of(), present::equals);
    }

    private static void idle(ShoulderWatch watch, int ticks, @Nullable Integer left) {
        for (int i = 0; i < ticks; i++) {
            step(watch, left);
        }
    }

    private static void idleAs(ShoulderWatch watch, Object player, int ticks, @Nullable Integer left) {
        for (int i = 0; i < ticks; i++) {
            stepAs(watch, player, LEVEL_A, left);
        }
    }

    private static UUID boundOn(ShoulderWatch watch, Side side) {
        ShoulderWatch.Bound bound = watch.bound(side);
        assertNotNull(bound, side + " is bound");
        return bound.uuid();
    }

    private static List<UUID> fallbackUuids(ShoulderWatch watch) {
        return watch.unwrittenFallbacks().stream().map(ShoulderWatch.Bound::uuid).toList();
    }

    private static ShoulderWatch boundToKiwi() {
        ShoulderWatch watch = started();
        assertEquals(List.of(KIWI), step(watch, GREEN, vanish(KIWI, GREEN)), "precondition: the fill binds");
        return watch;
    }

    @Test
    void aBindAfterTheSinceTheStartShoulderEmptiedCountsAsRebound() {
        ShoulderWatch watch = watch();
        step(watch, BLUE);
        step(watch, null);
        assertTrue(watch.sinceStartEmptied(BLUE), "precondition: the blue parrot set since the start hopped off");
        assertFalse(watch.reboundAfterEmpty(BLUE), "nothing has climbed back on yet");

        assertEquals(List.of(KIWI), step(watch, BLUE, vanish(KIWI, BLUE)));

        assertTrue(watch.reboundAfterEmpty(BLUE));
        assertFalse(watch.reboundAfterEmpty(GREEN));
    }

    @Test
    void aBindBeforeTheEmptyIsNoRebound() {
        ShoulderWatch watch = watch();
        watch.tick(PLAYER_A, LEVEL_A, BLUE, null, List.of(), NOTHING_IN_LEVEL);
        assertEquals(List.of(KIWI),
                watch.tick(PLAYER_A, LEVEL_A, BLUE, BLUE, List.of(vanish(KIWI, BLUE)), NOTHING_IN_LEVEL));
        watch.tick(PLAYER_A, LEVEL_A, null, BLUE, List.of(), NOTHING_IN_LEVEL);
        assertTrue(watch.sinceStartEmptied(BLUE), "precondition: the left parrot set since the start hopped off");

        assertFalse(watch.reboundAfterEmpty(BLUE), "Kiwi climbed on before that parrot left, so Kiwi is not it");
    }

    @Test
    void aBindOfAnotherColorAfterTheEmptyIsNoRebound() {
        ShoulderWatch watch = watch();
        step(watch, BLUE);
        step(watch, null);

        assertEquals(List.of(KIWI), step(watch, GREEN, vanish(KIWI, GREEN)));

        assertFalse(watch.reboundAfterEmpty(BLUE), "a green parrot is not the blue one that left");
        assertFalse(watch.reboundAfterEmpty(GREEN), "and no green shoulder set since the start ever emptied");
    }

    @Test
    void aFillInTheSameTickBinds() {
        ShoulderWatch watch = started();
        Sighting kiwi = vanish(KIWI, GREEN);

        assertEquals(List.of(KIWI), step(watch, GREEN, kiwi),
                "a removal and a fill the client applies in one tick still meet");
        ShoulderWatch.Bound bound = watch.bound(Side.LEFT);
        assertNotNull(bound);
        assertEquals(KIWI, bound.uuid());
        assertEquals(GREEN, bound.variant());
        assertSame(kiwi.tag(), bound.tag(), "the binding keeps the tag encoded as the parrot vanished");
        assertEquals(Level.OVERWORLD, bound.dimension());
        assertNull(watch.bound(Side.RIGHT), "the other shoulder never filled");
        assertTrue(watch.holds(KIWI), "a bound parrot is held out of every world write");
        assertTrue(watch.holdsAny());
        assertTrue(watch.everBound(KIWI));
        assertFalse(watch.everBound(POLLY));
    }

    @Test
    void aFillOneTickLaterBinds() {
        ShoulderWatch watch = started();
        assertEquals(List.of(), step(watch, null, vanish(KIWI, GREEN)));

        assertEquals(List.of(KIWI), step(watch, GREEN), "the server sends the fill in the tick after the removal");
        assertEquals(KIWI, boundOn(watch, Side.LEFT));
    }

    @Test
    void aFillNineteenTicksLaterBinds() {
        ShoulderWatch watch = started();
        step(watch, null, vanish(KIWI, GREEN));
        idle(watch, 18, null);

        assertEquals(List.of(KIWI), step(watch, GREEN));
        assertEquals(KIWI, boundOn(watch, Side.LEFT));
    }

    @Test
    void aFillPastTheWindowDoesNotBind() {
        ShoulderWatch watch = started();
        step(watch, null, vanish(KIWI, GREEN));
        idle(watch, ShoulderWatch.WINDOW_TICKS, null);

        assertEquals(List.of(), step(watch, GREEN), "twenty-one ticks on, the vanish is no longer this climb");
        assertNull(watch.bound(Side.LEFT));
        assertFalse(watch.holdsAny(), "nothing is held, so the parrot's ground copy is written as before");

        ShoulderWatch control = started();
        step(control, null, vanish(KIWI, GREEN));
        idle(control, ShoulderWatch.WINDOW_TICKS - 1, null);
        assertEquals(List.of(KIWI), step(control, GREEN), "twenty ticks on is still inside the window");
    }

    @Test
    void anotherColorDoesNotBind() {
        ShoulderWatch watch = started();

        assertEquals(List.of(), step(watch, BLUE, vanish(KIWI, GREEN)));
        assertNull(watch.bound(Side.LEFT), "a blue shoulder is never a green parrot that vanished");
        assertFalse(watch.holds(KIWI));

        ShoulderWatch control = started();
        assertEquals(List.of(KIWI), step(control, GREEN, vanish(KIWI, GREEN)));
    }

    @Test
    void aDyingParrotIsNotLogged() {
        ShoulderWatch watch = started();
        Sighting dying = new Sighting(KIWI, GREEN, true, true, EntityFixtures.entity("minecraft:parrot", KIWI),
                Level.OVERWORLD);

        assertEquals(List.of(), step(watch, GREEN, dying), "it died beside the player, it did not climb on");
        assertNull(watch.bound(Side.LEFT));

        ShoulderWatch control = started();
        assertEquals(List.of(KIWI), step(control, GREEN, vanish(KIWI, GREEN)));
    }

    @Test
    void aNotTouchingSightingIsNotLogged() {
        ShoulderWatch watch = started();
        Sighting away = new Sighting(KIWI, GREEN, false, false, EntityFixtures.entity("minecraft:parrot", KIWI),
                Level.OVERWORLD);

        assertEquals(List.of(), step(watch, GREEN, away), "a parrot that left tracking range far off stays put");
        assertNull(watch.bound(Side.LEFT));

        ShoulderWatch control = started();
        assertEquals(List.of(KIWI), step(control, GREEN, vanish(KIWI, GREEN)));
    }

    @Test
    void aFailedEncodeIsNotLogged() {
        ShoulderWatch watch = started();
        Sighting unencoded = new Sighting(KIWI, GREEN, false, true, null, Level.OVERWORLD);

        assertEquals(List.of(), step(watch, GREEN, unencoded), "there is no tag to put on the shoulder");
        assertNull(watch.bound(Side.LEFT));
        assertFalse(watch.holds(KIWI), "so its ground copy must not be held either");

        ShoulderWatch control = started();
        assertEquals(List.of(KIWI), step(control, GREEN, vanish(KIWI, GREEN)));
    }

    @Test
    void aShoulderSetOnTheFirstTickIsSetSinceTheStart() {
        ShoulderWatch watch = watch();

        assertEquals(List.of(), step(watch, BLUE));
        assertTrue(watch.setSinceStart(Side.LEFT), "the parrot climbed on before the download began");
        assertFalse(watch.setSinceStart(Side.RIGHT), "the empty shoulder carries no mark");
        assertEquals(BLUE, watch.lastSeen(Side.LEFT));
        assertNull(watch.lastSeen(Side.RIGHT));
        assertNull(watch.bound(Side.LEFT));
    }

    @Test
    void anUnmatchedFillWithinTheWindowOfTheStartIsSetSinceTheStart() {
        ShoulderWatch watch = watch();
        idle(watch, ShoulderWatch.WINDOW_TICKS, null);

        assertEquals(List.of(), step(watch, BLUE));
        assertTrue(watch.setSinceStart(Side.LEFT), "it climbed on just before the watch began to see removals");
    }

    @Test
    void anUnmatchedFillLaterIsNeitherBoundNorSetSinceTheStart() {
        ShoulderWatch watch = watch();
        idle(watch, ShoulderWatch.WINDOW_TICKS + 1, null);

        assertEquals(List.of(), step(watch, BLUE));
        assertFalse(watch.setSinceStart(Side.LEFT), "a climb the watch should have seen gets no stand-in");
        assertNull(watch.bound(Side.LEFT));
    }

    @Test
    void emptyingAloneKeepsTheBinding() {
        ShoulderWatch watch = boundToKiwi();

        step(watch, null);

        assertTrue(watch.holds(KIWI), "the shoulder emptied but the parrot never came back into view");
        assertEquals(List.of(KIWI), fallbackUuids(watch), "so its tag still goes somewhere at the finish");
    }

    @Test
    void reappearingEndsTheBindingAndLiftsTheHold() {
        ShoulderWatch watch = boundToKiwi();
        assertTrue(watch.holds(KIWI));

        stepWithPresent(watch, null, KIWI);

        assertFalse(watch.holds(KIWI), "the parrot hopped off and is a mob again, which the capture follows");
        assertFalse(watch.holdsAny());
        assertNull(watch.bound(Side.LEFT));
        assertTrue(watch.everBound(KIWI));
        assertEquals(List.of(KIWI), fallbackUuids(watch), "until a fresh copy is buffered the bound tag is kept");

        watch.noteBuffered(KIWI);

        assertEquals(List.of(), fallbackUuids(watch), "a copy buffered after the unbind is the parrot's copy now");
    }

    @Test
    void aReappearanceBeforeTheShoulderEmptiesUnbindsOnlyThatShoulder() {
        ShoulderWatch watch = started();
        watch.tick(PLAYER_A, LEVEL_A, GREEN, BLUE, List.of(vanish(KIWI, GREEN), vanish(POLLY, BLUE)),
                NOTHING_IN_LEVEL);

        watch.tick(PLAYER_A, LEVEL_A, GREEN, BLUE, List.of(), KIWI::equals);

        assertNull(watch.bound(Side.LEFT), "the shoulder value can trail the parrot hopping off by a tick");
        assertEquals(POLLY, boundOn(watch, Side.RIGHT), "and the other shoulder keeps its own parrot");
    }

    @Test
    void aCopyBufferedBeforeTheBindDoesNotEndTheFallback() {
        ShoulderWatch watch = started();
        watch.noteBuffered(KIWI);
        assertEquals(List.of(KIWI), step(watch, GREEN, vanish(KIWI, GREEN)));

        stepWithPresent(watch, null, KIWI);

        assertEquals(List.of(KIWI), fallbackUuids(watch), "the bind dropped that copy, so it saves nothing");
    }

    @Test
    void aRebindReplacesTheOlderFallback() {
        ShoulderWatch watch = boundToKiwi();
        stepWithPresent(watch, null, KIWI);
        Sighting again = vanish(KIWI, GREEN);

        assertEquals(List.of(KIWI), step(watch, GREEN, again), "it climbed back on");

        List<ShoulderWatch.Bound> fallbacks = watch.unwrittenFallbacks();
        assertEquals(1, fallbacks.size(), "one parrot is one fallback");
        assertSame(again.tag(), fallbacks.get(0).tag(), "and it is the newer tag");
    }

    @Test
    void aLoggedParrotThatComesBackLeavesTheLog() {
        ShoulderWatch watch = started();
        step(watch, null, vanish(KIWI, GREEN));
        stepWithPresent(watch, null, KIWI);

        assertEquals(List.of(), step(watch, GREEN), "a parrot back in view did not climb on");
        assertNull(watch.bound(Side.LEFT));

        ShoulderWatch control = started();
        step(control, null, vanish(KIWI, GREEN));
        step(control, null);
        assertEquals(List.of(KIWI), step(control, GREEN));
    }

    @Test
    void aSinceTheStartShoulderThatEmptiesOnTheSamePlayerLosesItsMark() {
        ShoulderWatch watch = watch();
        step(watch, BLUE);

        step(watch, null);

        assertFalse(watch.setSinceStart(Side.LEFT), "that parrot hopped off, and a later fill is a new climb");
        assertTrue(watch.sinceStartEmptied(BLUE));
        assertFalse(watch.sinceStartEmptied(GREEN));
    }

    /**
     * A respawn that resets the client player builds a new one whose shoulders read empty for a moment before the
     * server fills them again with the parrots it kept.
     */
    @Test
    void aMarkSurvivesNewPlayerForSameColorRefillThatBindsNothing() {
        ShoulderWatch watch = watch();
        stepAs(watch, PLAYER_A, LEVEL_A, BLUE);
        stepAs(watch, PLAYER_B, LEVEL_A, null);
        stepAs(watch, PLAYER_B, LEVEL_A, null, vanish(POLLY, BLUE));

        assertEquals(List.of(), stepAs(watch, PLAYER_B, LEVEL_A, BLUE), "the server's refill is not a climb");
        assertTrue(watch.setSinceStart(Side.LEFT));
        assertFalse(watch.sinceStartEmptied(BLUE));

        ShoulderWatch control = watch();
        idleAs(control, PLAYER_A, ShoulderWatch.WINDOW_TICKS + 1, null);
        stepAs(control, PLAYER_B, LEVEL_A, null);
        stepAs(control, PLAYER_B, LEVEL_A, null, vanish(POLLY, BLUE));
        assertEquals(List.of(POLLY), stepAs(control, PLAYER_B, LEVEL_A, BLUE),
                "with no shoulder state before the change, the same fill is a climb");
    }

    @Test
    void aBindingSurvivesNewPlayerForSameColorRefill() {
        ShoulderWatch watch = boundToKiwi();
        stepAs(watch, PLAYER_B, LEVEL_A, null);

        assertEquals(List.of(), stepAs(watch, PLAYER_B, LEVEL_A, GREEN));
        assertEquals(KIWI, boundOn(watch, Side.LEFT), "the refilled shoulder is still the parrot that climbed on");
    }

    @Test
    void aMarkWithNoRefillAfterNewPlayerEnds() {
        ShoulderWatch watch = watch();
        stepAs(watch, PLAYER_A, LEVEL_A, BLUE);
        stepAs(watch, PLAYER_B, LEVEL_A, null);
        idleAs(watch, PLAYER_B, ShoulderWatch.WINDOW_TICKS, null);
        assertTrue(watch.setSinceStart(Side.LEFT), "still inside the window after the change");
        assertFalse(watch.sinceStartEmptied(BLUE));

        idleAs(watch, PLAYER_B, 1, null);

        assertFalse(watch.setSinceStart(Side.LEFT), "the death emptied the shoulder on the server");
        assertTrue(watch.sinceStartEmptied(BLUE));
        stepAs(watch, PLAYER_B, LEVEL_A, null, vanish(POLLY, BLUE));
        assertEquals(List.of(POLLY), stepAs(watch, PLAYER_B, LEVEL_A, BLUE), "so a later fill is a climb");
    }

    @Test
    void aRefillPastTheWindowAfterNewPlayerBinds() {
        ShoulderWatch watch = watch();
        stepAs(watch, PLAYER_A, LEVEL_A, BLUE);
        stepAs(watch, PLAYER_B, LEVEL_A, null);
        idleAs(watch, PLAYER_B, ShoulderWatch.WINDOW_TICKS - 1, null);
        stepAs(watch, PLAYER_B, LEVEL_A, null, vanish(POLLY, BLUE));

        assertEquals(List.of(POLLY), stepAs(watch, PLAYER_B, LEVEL_A, BLUE));
        assertTrue(watch.sinceStartEmptied(BLUE), "the kept mark ended before this fill was read");
    }

    @Test
    void anotherColorAfterNewPlayerEndsTheKeptState() {
        ShoulderWatch watch = watch();
        stepAs(watch, PLAYER_A, LEVEL_A, BLUE);
        stepAs(watch, PLAYER_B, LEVEL_A, null, vanish(KIWI, GREEN));
        stepAs(watch, PLAYER_B, LEVEL_A, null, vanish(KIWI, GREEN));

        assertEquals(List.of(KIWI), stepAs(watch, PLAYER_B, LEVEL_A, GREEN));
        assertFalse(watch.setSinceStart(Side.LEFT));
        assertTrue(watch.sinceStartEmptied(BLUE));
    }

    @Test
    void aNewPlayerOrLevelClearsTheLogAndLogsNothingThatTick() {
        ShoulderWatch player = started();
        step(player, null, vanish(KIWI, GREEN));
        stepAs(player, PLAYER_B, LEVEL_A, null, vanish(POLLY, GREEN));
        assertEquals(List.of(), stepAs(player, PLAYER_B, LEVEL_A, GREEN),
                "a respawn makes every nearby parrot vanish at once");

        ShoulderWatch level = started();
        step(level, null, vanish(KIWI, GREEN));
        stepAs(level, PLAYER_A, LEVEL_B, null, vanish(POLLY, GREEN));
        assertEquals(List.of(), stepAs(level, PLAYER_A, LEVEL_B, GREEN), "and so does a world change");

        ShoulderWatch control = started();
        step(control, null, vanish(KIWI, GREEN));
        step(control, null, vanish(POLLY, GREEN));
        assertEquals(List.of(POLLY), step(control, GREEN), "the newest vanish of the color binds");
    }

    @Test
    void twoShouldersTakeOneEntryEach() {
        ShoulderWatch watch = started();

        List<UUID> bound = watch.tick(PLAYER_A, LEVEL_A, GREEN, GREEN,
                List.of(vanish(KIWI, GREEN), vanish(POLLY, GREEN)), NOTHING_IN_LEVEL);

        assertEquals(Set.of(KIWI, POLLY), Set.copyOf(bound));
        assertEquals(2, bound.size());
        assertEquals(Set.of(KIWI, POLLY), Set.of(boundOn(watch, Side.LEFT), boundOn(watch, Side.RIGHT)),
                "a bound entry leaves the log, so the second shoulder takes the other parrot");
    }

    @Test
    void theSidesNameTheirRecordKeys() {
        assertEquals("ShoulderEntityLeft", Side.LEFT.key());
        assertEquals("ShoulderEntityRight", Side.RIGHT.key());
    }

    @Test
    void aParrotThatEmptiedOffUnseenStaysHeldWhenAnotherTakesItsShoulder() {
        ShoulderWatch watch = boundToKiwi();
        step(watch, null);

        assertEquals(List.of(POLLY), step(watch, GREEN, vanish(POLLY, GREEN)));
        assertEquals(POLLY, boundOn(watch, Side.LEFT));
        assertTrue(watch.holds(KIWI), "nothing has shown where the first parrot went");
        assertEquals(Set.of(KIWI, POLLY), Set.copyOf(fallbackUuids(watch)));
    }
}
