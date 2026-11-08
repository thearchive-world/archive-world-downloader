// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.testsupport.TestRegistries;

/**
 * The two heightmap block lists come from the game jar's own data files, resolved through their nested tags, and
 * neither the walk nor the loader reads the client's tag bindings, which a version-translating connection can leave
 * empty for these two lists: the source guard names the textual forms through which a binding could be read.
 */
class VanillaBlockTagsTest {
    private static final Path WALK = Path.of("src/main/java/world/thearchive/wdl/adapter/impl/ChunkHeightmaps.java");
    private static final Path LOADER = Path.of("src/main/java/world/thearchive/wdl/adapter/impl/VanillaBlockTags.java");

    @Test
    void theJarsOwnListsResolveThroughTheirNestedTags() {
        TestRegistries.frozen();
        VanillaBlockTags tags = VanillaBlockTags.get();

        assertTrue(tags.motionBlocking().contains(Blocks.STONE), "stone is in #blocks_motion");
        assertTrue(tags.motionBlockingNoLeaves().contains(Blocks.STONE), "stone is in #blocks_motion_no_leaves");
        assertTrue(tags.motionBlocking().contains(Blocks.OAK_LEAVES), "#blocks_motion adds #leaves");
        assertFalse(tags.motionBlockingNoLeaves().contains(Blocks.OAK_LEAVES), "the no-leaves list has no leaves");
        assertFalse(tags.motionBlocking().contains(Blocks.SHORT_GRASS), "short grass blocks nothing");
        assertFalse(tags.motionBlockingNoLeaves().contains(Blocks.SHORT_GRASS), "short grass blocks nothing");
    }

    @Test
    void theWalkNeverReadsTheClientsTagBindings() throws IOException {
        String walk = Files.readString(WALK);
        for (String form : List.of("tags.BlockTags", "TagKey", "HolderSet", ".is(", ".tags()", "getTagOrEmpty(",
                "getOrThrow(", "getTags(", "listTags(", "listTagIds(")) {
            assertFalse(walk.contains(form), "ChunkHeightmaps must not contain " + form);
        }
        String loader = Files.readString(LOADER);
        for (String form : List.of("HolderSet", ".is(", ".tags()", "getTagOrEmpty(", "getOrThrow(",
                "BuiltInRegistries.BLOCK.get", "getTags(", "listTags(", "listTagIds(")) {
            assertFalse(loader.contains(form), "VanillaBlockTags must not contain " + form);
        }
    }
}
