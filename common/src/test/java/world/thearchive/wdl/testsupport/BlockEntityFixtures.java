// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.testsupport;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.NonNullList;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.adapter.impl.ContainerSinkImpl;

public final class BlockEntityFixtures {
    private BlockEntityFixtures() {}

    /**
     * The tag vanilla writes for a freshly placed block entity of type {@code id} at {@code x/y/z}: its metadata and
     * every key its own save writes unconditionally.
     */
    public static NBTTagCompound blockEntity(String id, int x, int y, int z) {
        return FixtureFidelity.blockEntityShape(id, x, y, z);
    }

    /**
     * As {@link #blockEntity} for the chest type {@code id}, without its {@code Items}, which vanilla loads as an empty
     * chest.
     */
    public static NBTTagCompound seenEmptyChest(String id, int x, int y, int z) {
        NBTTagCompound tag = blockEntity(id, x, y, z);
        tag.remove("Items");
        return tag;
    }

    /**
     * As {@link #blockEntity}, carrying a custom name.
     */
    public static NBTTagCompound namedBlockEntity(String id, int x, int y, int z, String customName) {
        NBTTagCompound tag = blockEntity(id, x, y, z);
        tag.putString("CustomName", ITextComponent.Serializer.toJson(new TextComponentString(customName)));
        return tag;
    }

    /** The custom name a {@link #namedBlockEntity} tag carries, or {@code ""} when it carries none. */
    public static String customNameOf(NBTTagCompound blockEntityTag) {
        if (!blockEntityTag.contains("CustomName", 8)) {
            return "";
        }
        ITextComponent name = ITextComponent.Serializer.fromJson(blockEntityTag.getString("CustomName"));
        return name == null ? "" : name.getString();
    }

    /**
     * A block entity of a type no block on this band hosts.
     */
    public static NBTTagCompound unhostedBlockEntity(String id, int x, int y, int z) {
        NBTTagCompound tag = new NBTTagCompound();
        tag.putString("id", id);
        tag.putInt("x", x);
        tag.putInt("y", y);
        tag.putInt("z", z);
        return tag;
    }

    /**
     * A block entity carrying a key no vanilla writer emits.
     */
    public static NBTTagCompound blockEntityWithForeignKey(String id, int x, int y, int z, String key,
            String value) {
        NBTTagCompound tag = blockEntity(id, x, y, z);
        tag.putString(key, value);
        return tag;
    }

    /**
     * The open-time holder the band sink produces for a container of {@code containerSize} whose every slot is empty,
     * stamped with {@code blockEntityId} as the open-time write stamps it so a fold's type gate is exercised rather
     * than bypassed.
     */
    public static NBTTagCompound emptyContainerHolder(int containerSize, String blockEntityId) {
        TestRegistries.bootstrap();
        NBTTagCompound holder = new ContainerSinkImpl()
                .captureItems(NonNullList.withSize(containerSize, ItemStack.EMPTY));
        holder.putString("wdl_block_entity_id", blockEntityId);
        return holder;
    }

    /**
     * A {@code "Bees"}-shaped list of one occupant per named {@code ticksInHive}, the pre-component
     * {@code {EntityData, TicksInHive, MinOccupationTicks}} entry.
     */
    public static NBTTagList bees(int... ticksInHive) {
        NBTTagList list = new NBTTagList();
        for (int ticks : ticksInHive) {
            NBTTagCompound entityData = new NBTTagCompound();
            entityData.putString("id", "minecraft:bee");
            NBTTagCompound occupant = new NBTTagCompound();
            occupant.put("EntityData", entityData);
            occupant.putInt("TicksInHive", ticks);
            occupant.putInt("MinOccupationTicks", 600);
            list.add(occupant);
        }
        return list;
    }

    /**
     * A chunk tag whose {@code Level.TileEntities} list holds {@code blockEntities}, the pre-1.18 layout, each carrying
     * the {@code keepPacked} the chunk layer writes around a live block entity.
     *
     * <p>Every tag is checked against its producer's shape first, so an omitted key fails the build at the test that
     * would otherwise have passed over it. The one omission accepted is a chest's {@code Items}, which vanilla loads as
     * an empty chest.
     */
    public static NBTTagCompound chunkTagWith(NBTTagCompound... blockEntities) {
        NBTTagCompound chunkTag = new NBTTagCompound();
        NBTTagList list = new NBTTagList();
        for (NBTTagCompound blockEntity : blockEntities) {
            list.add(savedBlockEntity(blockEntity));
        }
        NBTTagCompound level = new NBTTagCompound();
        level.put("TileEntities", list);
        chunkTag.put("Level", level);
        return chunkTag;
    }

    /**
     * A chunk tag whose block entities are NOT checked against their producers.
     */
    public static NBTTagCompound malformedChunkTagWith(NBTTagCompound... blockEntities) {
        NBTTagCompound chunkTag = new NBTTagCompound();
        NBTTagList list = new NBTTagList();
        for (NBTTagCompound blockEntity : blockEntities) {
            NBTTagCompound saved = blockEntity.copy();
            saved.putBoolean(FixtureFidelity.KEEP_PACKED, false);
            list.add(saved);
        }
        NBTTagCompound level = new NBTTagCompound();
        level.put("TileEntities", list);
        chunkTag.put("Level", level);
        return chunkTag;
    }

    public static NBTTagCompound savedBlockEntity(NBTTagCompound blockEntityTag) {
        FixtureFidelity.assertBlockEntityShape(blockEntityTag);
        NBTTagCompound saved = blockEntityTag.copy();
        saved.putBoolean(FixtureFidelity.KEEP_PACKED, false);
        return saved;
    }

    /** The block-entity tag in {@code list} at {@code x/y/z}, or an {@link AssertionError} when none matches. */
    public static NBTTagCompound findByPos(NBTTagList list, int x, int y, int z) {
        for (int i = 0; i < list.size(); i++) {
            NBTTagCompound tag = list.getCompound(i);
            if (tag.getInt("x") == x && tag.getInt("y") == y && tag.getInt("z") == z) {
                return tag;
            }
        }
        throw new AssertionError("no block entity at " + x + "," + y + "," + z);
    }

    /** The block-entity tag in {@code chunkTag} at {@code x/y/z}, or an {@link AssertionError} when none matches. */
    public static NBTTagCompound findByPos(NBTTagCompound chunkTag, int x, int y, int z) {
        return findByPos(chunkTag.getCompound("Level").getList("TileEntities", 10), x, y, z);
    }

    /** The block-entity tag in {@code chunkTag} at {@code x/y/z}, or {@code null} when none matches. */
    public static @Nullable NBTTagCompound findByPosOrNull(NBTTagCompound chunkTag, int x, int y, int z) {
        NBTTagList list = chunkTag.getCompound("Level").getList("TileEntities", 10);
        for (int i = 0; i < list.size(); i++) {
            NBTTagCompound tag = list.getCompound(i);
            if (tag.getInt("x") == x && tag.getInt("y") == y && tag.getInt("z") == z) {
                return tag;
            }
        }
        return null;
    }
}
