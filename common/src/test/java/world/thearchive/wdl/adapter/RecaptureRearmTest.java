// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.testsupport.HeadlessLevel;

class RecaptureRearmTest {
    /** Vanilla's entity arm fires once the game time reaches the chunk's last save time plus this. */
    private static final long ENTITY_TIMER_TICKS = 600L;

    /** Far past the entity timer, as any world more than thirty seconds old is. */
    private static final long WORLD_AGE_TICKS = 10_000L;

    /** A column's worth of biome cells, which the chunk constructor takes and this gate never reads. */
    private static final int BIOME_CELLS = 256;

    private final World level = HeadlessLevel.get();

    private Chunk entityBearingChunk() {
        level.setGameTime(WORLD_AGE_TICKS);
        Chunk chunk = new Chunk(level, 0, 0, new Biome[BIOME_CELLS]);
        // Having held an entity at the last save is what arms the entity timer.
        chunk.setHasEntities(true);
        return chunk;
    }

    @Test
    void clearingTheUnsavedFlagAloneLeavesTheShouldSaveQueryTrue() {
        Chunk chunk = entityBearingChunk();

        chunk.setModified(false);

        assertTrue(chunk.needsSaving(false),
                "nothing writes a client chunk's last save time, so the entity arm alone holds the query true");
    }

    @Test
    void theRearmLeavesTheQueryReadingTheUnsavedFlagAlone() {
        Chunk chunk = entityBearingChunk();

        LiveCaptureSession.rearmUnsaved(chunk);

        assertFalse(chunk.needsSaving(false), "the stamped last save time silences the entity arm");
    }

    @Test
    void anUnchangedChunkReentersTheQueryOnceTheEntityTimerExpires() {
        Chunk chunk = entityBearingChunk();
        LiveCaptureSession.rearmUnsaved(chunk);

        level.setGameTime(WORLD_AGE_TICKS + ENTITY_TIMER_TICKS - 1L);
        assertFalse(chunk.needsSaving(false), "the entity arm stays quiet for the whole 600-tick window");

        level.setGameTime(WORLD_AGE_TICKS + ENTITY_TIMER_TICKS);
        assertTrue(chunk.needsSaving(false), "at 600 ticks the chunk re-enters the dirty set for one re-encode");
    }
}
