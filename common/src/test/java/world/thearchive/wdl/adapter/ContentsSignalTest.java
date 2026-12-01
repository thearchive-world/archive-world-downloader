// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.inventory.AbstractContainerMenu;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.testsupport.Accepts;
import world.thearchive.wdl.testsupport.MenuFixtures;
import world.thearchive.wdl.testsupport.TestRegistries;

class ContentsSignalTest {
    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.frozen();
    }

    @Test
    void aMarkerRecordsTheOpenMenuItsContentsFilled() {
        OpenMenu reads = new OpenMenu();
        ContentsSignal signal = new ContentsSignal(reads);
        AbstractContainerMenu menu = MenuFixtures.menu(7);
        reads.menu = menu;

        signal.onMarker(new Accepts(true), 7);

        assertTrue(signal.isFilled(menu), "the marker behind the menu's contents records it");
    }

    @Test
    void aMarkerForAnotherContainerRecordsNothing() {
        OpenMenu reads = new OpenMenu();
        ContentsSignal signal = new ContentsSignal(reads);
        AbstractContainerMenu menu = MenuFixtures.menu(7);
        reads.menu = menu;

        signal.onMarker(new Accepts(true), 8);

        assertFalse(signal.isFilled(menu), "contents for another container did not fill the open menu");
    }

    @Test
    void aMarkerOnConnectionNoLongerAcceptingRecordsNothing() {
        OpenMenu reads = new OpenMenu();
        ContentsSignal signal = new ContentsSignal(reads);
        AbstractContainerMenu menu = MenuFixtures.menu(7);
        reads.menu = menu;

        signal.onMarker(new Accepts(false), 7);

        assertFalse(signal.isFilled(menu), "a connection that no longer accepts packets handled no contents");
    }

    @Test
    void aMarkerWithNoOpenMenuRecordsNothing() {
        OpenMenu reads = new OpenMenu();
        ContentsSignal signal = new ContentsSignal(reads);

        assertDoesNotThrow(() -> signal.onMarker(new Accepts(true), 7), "with no player there is no open menu to read");

        assertFalse(signal.isFilled(MenuFixtures.menu(7)), "and nothing is recorded");
    }

    @Test
    void aMarkerQueuedUnderAnEarlierSignalLeavesTheNewOneUnfilled() {
        OpenMenu reads = new OpenMenu();
        ContentsSignal earlier = new ContentsSignal(reads);
        ContentsSignal current = new ContentsSignal(reads);
        AbstractContainerMenu menu = MenuFixtures.menu(7);
        reads.menu = menu;
        ContentsSignal.activate(earlier);
        try {
            ContentsSignal.activate(current);

            earlier.onMarker(new Accepts(true), 7);

            assertFalse(current.isFilled(menu), "a marker the earlier download queued fills only its own signal");

            current.onMarker(new Accepts(true), 7);

            assertTrue(current.isFilled(menu), "the same marker queued under the current signal fills it");
        } finally {
            ContentsSignal.deactivate(current);
            ContentsSignal.deactivate(earlier);
        }
    }

    @Test
    void aNewMenuWithTheSameIdIsNotFilled() {
        OpenMenu reads = new OpenMenu();
        ContentsSignal signal = new ContentsSignal(reads);
        AbstractContainerMenu first = MenuFixtures.menu(7);
        AbstractContainerMenu next = MenuFixtures.menu(7);
        reads.menu = first;

        signal.onMarker(new Accepts(true), 7);
        reads.menu = next;

        assertTrue(signal.isFilled(first), "precondition: the first menu was recorded");
        assertFalse(signal.isFilled(next), "a later open that reuses the id waits for its own contents");
    }

    @Test
    void deactivatingAnotherSignalLeavesTheActiveOneOn() {
        ContentsSignal active = new ContentsSignal(new OpenMenu());
        ContentsSignal other = new ContentsSignal(new OpenMenu());

        whileActive(active, () -> {
            ContentsSignal.deactivate(other);

            assertSame(active, ContentsSignal.active(), "only the signal that is on can switch itself off");
        });
    }

    static void whileActive(ContentsSignal signal, Runnable body) {
        ContentsSignal.activate(signal);
        try {
            body.run();
        } finally {
            ContentsSignal.deactivate(signal);
        }
    }

    static final class OpenMenu implements ContentsSignal.Reads {
        @Nullable
        AbstractContainerMenu menu;

        @Override
        public @Nullable AbstractContainerMenu openMenu() {
            return menu;
        }
    }
}
