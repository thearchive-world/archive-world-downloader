// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static world.thearchive.wdl.testsupport.BlockEntityFixtures.blockEntity;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextComponent;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.impl.ChunkCodecImpl;
import world.thearchive.wdl.adapter.impl.LecternSinkImpl;
import world.thearchive.wdl.testsupport.SyntheticChunks;
import world.thearchive.wdl.testsupport.TestRegistries;

class LecternRecaptureSynergyTest {
    private static final int LECTERN_X = 4;
    private static final int LECTERN_Y = 65;
    private static final int LECTERN_Z = 6;

    private static RegistryAccess registries;
    private final ChunkCodec codec = new ChunkCodecImpl();
    private final LecternSink sink = new LecternSinkImpl();

    @BeforeAll
    static void bootstrapVanilla() {
        registries = TestRegistries.frozen();
    }

    private static ItemStack writtenBook(String title) {
        ItemStack book = new ItemStack(Items.WRITTEN_BOOK);
        CompoundTag tag = book.getOrCreateTag();
        tag.putString("title", title);
        tag.putString("author", "Author");
        tag.putInt("generation", 0);
        tag.putBoolean("resolved", true);
        ListTag pages = new ListTag();
        pages.add(StringTag.valueOf(Component.Serializer.toJson(new TextComponent("page"))));
        tag.put("pages", pages);
        return book;
    }

    private CompoundTag stashBook(String title, int page) {
        return sink.captureBook(writtenBook(title), page, registries);
    }

    private static String mergedTitle(CompoundTag chunkTag) {
        ListTag blockEntities = chunkTag.getCompound("Level").getList("TileEntities", Tag.TAG_COMPOUND);
        CompoundTag lectern = blockEntities.getCompound(0);
        ItemStack back = ItemStack.of(lectern.getCompound("Book"));
        assertTrue(!back.isEmpty(), "the re-captured lectern carries a decodable Book");
        return back.getTag().getString("title");
    }

    @Test
    void withoutRecaptureNothingMergesOntoTheMissingLectern() {
        // The chunk was captured before the lectern was placed, so its tag has none.
        CompoundTag snapshotOnceTag = codec.encode(SyntheticChunks.full(registries, false), registries, false,
                Level.OVERWORLD);

        Map<BlockPos, CompoundTag> stash = new LinkedHashMap<>();
        stash.put(new BlockPos(LECTERN_X, LECTERN_Y, LECTERN_Z), stashBook("Placed Late", 0));

        int merged = ContainerMerge.mergeLecternChunkStash(sink, snapshotOnceTag,
                new ChunkPos(new BlockPos(LECTERN_X, LECTERN_Y, LECTERN_Z)), stash).merged();

        assertEquals(0, merged, "with no re-captured lectern block entity there is nothing to merge onto");
    }

    @Test
    void reCapturingThePlacedLecternLetsTheStashMergeOntoIt() {
        ChunkSnapshotSource snapshot = SyntheticChunks.fullWithBlockEntities(registries, false,
                List.of(blockEntity("minecraft:lectern", LECTERN_X, LECTERN_Y, LECTERN_Z)));
        CompoundTag recapturedTag = codec.encode(snapshot, registries, false, Level.OVERWORLD);

        Map<BlockPos, CompoundTag> stash = new LinkedHashMap<>();
        stash.put(new BlockPos(LECTERN_X, LECTERN_Y, LECTERN_Z), stashBook("Recaptured", 2));

        int merged = ContainerMerge.mergeLecternChunkStash(sink, recapturedTag,
                new ChunkPos(new BlockPos(LECTERN_X, LECTERN_Y, LECTERN_Z)), stash).merged();

        assertEquals(1, merged, "the re-captured lectern block entity gives the stash something to merge onto");
        assertEquals("Recaptured", mergedTitle(recapturedTag), "the stashed book lands on the re-captured lectern");
    }

    @Test
    void repeatedRecaptureBeforeFlushMergesContentsExactlyOnce() {
        CompoundTag latestRecapture = null;
        for (int reencode = 0; reencode < 3; reencode++) {
            ChunkSnapshotSource snapshot = SyntheticChunks.fullWithBlockEntities(registries, false,
                    List.of(blockEntity("minecraft:lectern", LECTERN_X, LECTERN_Y, LECTERN_Z)));
            latestRecapture = codec.encode(snapshot, registries, false, Level.OVERWORLD);
        }

        Map<BlockPos, CompoundTag> stash = new LinkedHashMap<>();
        stash.put(new BlockPos(LECTERN_X, LECTERN_Y, LECTERN_Z), stashBook("Stable", 1));

        ChunkPos chunkPos = new ChunkPos(new BlockPos(LECTERN_X, LECTERN_Y, LECTERN_Z));
        int merged = ContainerMerge.mergeLecternChunkStash(sink, latestRecapture, chunkPos, stash).merged();
        assertEquals(1, merged, "the single flush merges the stash exactly once");
        assertTrue(stash.isEmpty(), "the stash entry is drained at flush, so it cannot merge again");

        int mergedAgain = ContainerMerge.mergeLecternChunkStash(sink, latestRecapture, chunkPos, stash).merged();
        assertEquals(0, mergedAgain, "a drained stash contributes no further merges, so the count cannot double");
        assertEquals("Stable", mergedTitle(latestRecapture), "the contents remain intact");
    }
}
