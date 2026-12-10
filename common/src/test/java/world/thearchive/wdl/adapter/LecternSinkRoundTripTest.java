// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static world.thearchive.wdl.testsupport.BlockEntityFixtures.customNameOf;
import static world.thearchive.wdl.testsupport.BlockEntityFixtures.namedBlockEntity;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import world.thearchive.wdl.adapter.impl.LecternSinkImpl;
import world.thearchive.wdl.testsupport.TestRegistries;

class LecternSinkRoundTripTest {
    private static final String LECTERN_ABSENT = "lecterns absent at 1.13.2 (1.14 block entity, documented limit)";

    private final LecternSink sink = new LecternSinkImpl();

    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.bootstrap();
    }

    private static NBTTagCompound lecternTag(int x, int y, int z) {
        return namedBlockEntity("minecraft:lectern", x, y, z, "keep-me");
    }

    /**
     * Vanilla's own {@code ItemWrittenBook} reads {@code title}/{@code author}/{@code generation}/{@code resolved} and
     * a {@code "pages"} list of JSON-component strings straight off the item tag.
     */
    private static ItemStack writtenBook() {
        ItemStack book = new ItemStack(Items.WRITTEN_BOOK);
        NBTTagCompound tag = book.getOrCreateTag();
        tag.putString("title", "The Title");
        tag.putString("author", "An Author");
        tag.putInt("generation", 0);
        tag.putBoolean("resolved", true);
        NBTTagList pages = new NBTTagList();
        pages.add(new NBTTagString(ITextComponent.Serializer.toJson(new TextComponentString("Page one"))));
        pages.add(new NBTTagString(ITextComponent.Serializer.toJson(new TextComponentString("Page two"))));
        tag.put("pages", pages);
        return book;
    }

    /**
     * Vanilla's own {@code ItemWritableBook} reads a {@code "pages"} list of plain (non-JSON) strings.
     */
    private static ItemStack writableBook() {
        ItemStack book = new ItemStack(Items.WRITABLE_BOOK);
        NBTTagList pages = new NBTTagList();
        pages.add(new NBTTagString("draft page one"));
        pages.add(new NBTTagString("draft page two"));
        book.getOrCreateTag().put("pages", pages);
        return book;
    }

    private static ItemStack readBackBook(NBTTagCompound merged) {
        ItemStack back = ItemStack.read(merged.getCompound("Book"));
        assertTrue(!back.isEmpty(), "the merged Book must decode via vanilla ItemStack.read");
        return back;
    }

    @Test
    void captureBookProducesBookCompoundAndPageInt() {
        NBTTagCompound holder = sink.captureBook(writtenBook(), 1);

        assertInstanceOf(NBTTagCompound.class, holder.get("Book"),
                "ItemStack#write serializes a stack to a compound under Book");
        assertEquals(1, (holder.contains("Page") ? holder.getInt("Page") : -1),
                "the reading page is stored as a plain int under Page");
    }

    @Test
    @Disabled(LECTERN_ABSENT)
    void writtenBookRoundTripsThroughMergeAndVanillaCodec() {
        NBTTagCompound holder = sink.captureBook(writtenBook(), 1);
        NBTTagCompound merged = sink.merge(lecternTag(10, 64, -7), holder);

        assertEquals("minecraft:lectern", merged.getString("id"));
        assertEquals(10, merged.getInt("x"));
        assertEquals(64, merged.getInt("y"));
        assertEquals(-7, merged.getInt("z"));
        assertEquals("keep-me", customNameOf(merged));
        assertEquals(1, (merged.contains("Page") ? merged.getInt("Page") : -1), "the reading page survives the merge");

        ItemStack back = readBackBook(merged);
        assertEquals(Items.WRITTEN_BOOK, back.getItem());
        NBTTagCompound content = back.getTag();
        assertEquals("The Title", content.getString("title"), "the book title survives the round-trip");
        assertEquals("An Author", content.getString("author"));
        NBTTagList pages = content.getList("pages", 8);
        assertEquals(2, pages.size(), "both pages survive");
        assertEquals("Page one", ITextComponent.Serializer.fromJson(pages.getString(0)).getString());
        assertEquals("Page two", ITextComponent.Serializer.fromJson(pages.getString(1)).getString());
    }

    @Test
    @Disabled(LECTERN_ABSENT)
    void writableBookRoundTripsThroughMergeAndVanillaCodec() {
        NBTTagCompound holder = sink.captureBook(writableBook(), 0);
        NBTTagCompound merged = sink.merge(lecternTag(1, 1, 1), holder);

        assertEquals(0, (merged.contains("Page") ? merged.getInt("Page") : -1));
        ItemStack back = readBackBook(merged);
        assertEquals(Items.WRITABLE_BOOK, back.getItem(), "an unsigned writable book is a valid lectern content");
        NBTTagList pages = back.getTag().getList("pages", 8);
        assertEquals(2, pages.size());
        assertEquals("draft page one", pages.getString(0));
        assertEquals("draft page two", pages.getString(1));
    }

    @Test
    @Disabled(LECTERN_ABSENT)
    void mergeDoesNotMutateTheCapturedBlockEntityTag() {
        NBTTagCompound holder = sink.captureBook(writtenBook(), 0);

        NBTTagCompound blockEntity = lecternTag(0, 0, 0);
        sink.merge(blockEntity, holder);

        assertFalse(blockEntity.contains("Book"), "merge must write a copy, never mutate the input BE tag");
    }
}
