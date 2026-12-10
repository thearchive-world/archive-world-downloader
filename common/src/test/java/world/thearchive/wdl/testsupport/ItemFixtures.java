// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.testsupport;

import net.minecraft.init.Items;
import net.minecraft.inventory.ItemStackHelper;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.util.NonNullList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.registry.IRegistry;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;

public final class ItemFixtures {
    private ItemFixtures() {}

    /**
     * The stack for {@code itemId}, count 1.
     *
     * <p>An unregistered id is rejected rather than resolved. {@code IRegistry.get} returns null for an id the registry
     * does not hold, a stack of a null item is empty, and the vanilla writer skips empty stacks: the fixture would come
     * back as an empty list that {@link FixtureFidelity} then accepts, since an empty list is its own round trip.
     */
    public static ItemStack stack(String itemId) {
        ResourceLocation id = new ResourceLocation(itemId);
        Item item = IRegistry.ITEM.get(id);
        if (item == null) {
            throw new AssertionError(
                    itemId + " is not a registered item, so this fixture would be silently empty");
        }
        return new ItemStack(item);
    }

    /** The stack for {@code itemId} carrying {@code customName}, count 1. */
    public static ItemStack namedStack(String itemId, String customName) {
        ItemStack stack = stack(itemId);
        stack.setDisplayName(new TextComponentString(customName));
        return stack;
    }

    /** The {@code "Items"} list vanilla writes for {@code itemIds} at ascending slots from 0. */
    public static NBTTagList items(String... itemIds) {
        return items(stacks(itemIds));
    }

    /** The {@code "Items"} list vanilla writes for {@code stacks} at ascending slots from 0. */
    public static NBTTagList items(ItemStack... stacks) {
        return itemsAtSlots(ascending(stacks.length), stacks);
    }

    /** The {@code "Items"} list vanilla writes for one {@code itemId} per named slot. */
    public static NBTTagList itemsAtSlots(int[] slots, String... itemIds) {
        return itemsAtSlots(slots, stacks(itemIds));
    }

    /** The {@code "Items"} list vanilla writes for one stack per named slot. */
    public static NBTTagList itemsAtSlots(int[] slots, ItemStack... stacks) {
        return holder(slots, stacks).getList("Items", 10);
    }

    public static NBTTagCompound itemsHolder(String... itemIds) {
        return itemsHolder(stacks(itemIds));
    }

    public static NBTTagCompound itemsHolder(ItemStack... stacks) {
        return holder(ascending(stacks.length), stacks);
    }

    /** The single {@code "Items"} entry vanilla writes for {@code itemId} at {@code slot}. */
    public static NBTTagCompound entryAtSlot(int slot, String itemId) {
        return itemsAtSlots(new int[] { slot }, itemId).getCompound(0);
    }

    /**
     * An {@code "Items"} entry with no {@code "Slot"}, which vanilla never writes but a corrupted or foreign save can
     * hold, and which its decode silently lands on slot 0.
     */
    public static NBTTagCompound malformedEntryWithoutSlot(String itemId) {
        NBTTagCompound entry = entryAtSlot(0, itemId);
        entry.remove("Slot");
        return entry;
    }

    /** The tag vanilla writes for a single stored stack. */
    public static NBTTagCompound itemTag(String itemId) {
        return itemTag(stack(itemId));
    }

    /**
     * The tag vanilla writes for {@code stack}, as a jukebox's {@code "RecordItem"} carries it.
     */
    public static NBTTagCompound itemTag(ItemStack stack) {
        return stack.write(new NBTTagCompound());
    }

    /**
     * A written book of {@code pageCount} pages. Below 1.20.5 a written book has no {@code WrittenBookContent}
     * component; vanilla's own {@code ItemWrittenBook} reads
     * {@code title}/{@code author}/{@code generation}/{@code resolved} and a {@code "pages"} list of JSON-component
     * strings straight off the item tag.
     */
    public static ItemStack writtenBook(int pageCount) {
        NBTTagList pages = new NBTTagList();
        for (int page = 0; page < pageCount; page++) {
            pages.add(new NBTTagString(ITextComponent.Serializer.toJson(new TextComponentString("page " + page))));
        }
        ItemStack book = new ItemStack(Items.WRITTEN_BOOK);
        NBTTagCompound tag = book.getOrCreateTag();
        tag.putString("title", "title");
        tag.putString("author", "author");
        tag.putInt("generation", 0);
        tag.putBoolean("resolved", true);
        tag.put("pages", pages);
        return book;
    }

    private static ItemStack[] stacks(String[] itemIds) {
        ItemStack[] stacks = new ItemStack[itemIds.length];
        for (int i = 0; i < itemIds.length; i++) {
            stacks[i] = stack(itemIds[i]);
        }
        return stacks;
    }

    private static int[] ascending(int length) {
        int[] slots = new int[length];
        for (int i = 0; i < length; i++) {
            slots[i] = i;
        }
        return slots;
    }

    private static NBTTagCompound holder(int[] slots, ItemStack[] contents) {
        if (slots.length != contents.length) {
            throw new IllegalArgumentException("slots and contents differ in length");
        }
        int size = 0;
        for (int slot : slots) {
            size = Math.max(size, slot + 1);
        }
        NonNullList<ItemStack> stacks = NonNullList.withSize(size, ItemStack.EMPTY);
        for (int i = 0; i < slots.length; i++) {
            stacks.set(slots[i], contents[i]);
        }
        return ItemStackHelper.saveAllItems(new NBTTagCompound(), stacks);
    }
}
