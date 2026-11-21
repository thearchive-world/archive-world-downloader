// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ItemFactsTest {
    @Test
    void factsCarryWhatTheyWereBuiltWith() {
        ItemFacts facts = new ItemFacts("home", 1.5, 64.25, -2.5, "pebble", 12);
        assertEquals("home", facts.dimension());
        assertEquals(1.5, facts.x());
        assertEquals(64.25, facts.y());
        assertEquals(-2.5, facts.z());
        assertEquals("pebble", facts.key());
        assertEquals(12, facts.count());
    }
}
