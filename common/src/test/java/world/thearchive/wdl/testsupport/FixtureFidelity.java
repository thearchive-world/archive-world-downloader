// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.testsupport;

import com.google.common.collect.ImmutableList;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.block.Block;
import net.minecraft.block.ITileEntityProvider;
import net.minecraft.block.state.IBlockState;
import net.minecraft.inventory.ItemStackHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.INBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityType;
import net.minecraft.util.NonNullList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.registry.IRegistry;
import org.jspecify.annotations.Nullable;

public final class FixtureFidelity {
    public static final String KEEP_PACKED = "keepPacked";

    private static @Nullable Map<ResourceLocation, IBlockState> representativeStates;

    private FixtureFidelity() {}

    public static TileEntity newBlockEntity(String blockEntityId, int x, int y, int z) {
        BlockPos pos = new BlockPos(x, y, z);
        IBlockState state = representativeState(blockEntityId);
        ITileEntityProvider block = (ITileEntityProvider) state.getBlock();
        TileEntity blockEntity = block.createNewTileEntity(null);
        if (blockEntity == null) {
            throw new AssertionError("Fixture fidelity: " + state.getBlock() + " hosts no block entity at " + pos);
        }
        blockEntity.setPos(pos);
        return blockEntity;
    }

    static List<String> chestIds() {
        TestRegistries.bootstrap();
        return ImmutableList.of(IRegistry.BLOCK_ENTITY_TYPE.getKey(TileEntityType.CHEST).toString(),
                IRegistry.BLOCK_ENTITY_TYPE.getKey(TileEntityType.TRAPPED_CHEST).toString());
    }

    public static NBTTagCompound save(TileEntity blockEntity) {
        return blockEntity.write(new NBTTagCompound());
    }

    public static NBTTagCompound blockEntityShape(String blockEntityId, int x, int y, int z) {
        return save(newBlockEntity(blockEntityId, x, y, z));
    }

    public static void assertBlockEntityShape(NBTTagCompound blockEntityTag) {
        NBTTagCompound subject = blockEntityTag.copy();
        subject.remove(KEEP_PACKED);

        String id = subject.getString("id");
        BlockPos pos = new BlockPos(subject.getInt("x"), subject.getInt("y"), subject.getInt("z"));
        IBlockState state = representativeState(id);

        TileEntity blockEntity = TileEntity.create(subject);
        if (blockEntity == null) {
            throw new AssertionError("Fixture fidelity: the fixture at " + pos
                    + " does not load as a block entity: " + subject);
        }

        NBTTagCompound produced = blockEntity.write(new NBTTagCompound());
        if (!subject.contains("Items")
                && chestIds().contains(IRegistry.BLOCK_ENTITY_TYPE.getKey(blockEntity.getType()).toString())) {
            produced.remove("Items");
        }
        List<String> divergences = new ArrayList<>();
        diff("", produced, subject, divergences);
        if (!divergences.isEmpty()) {
            throw new AssertionError(message("block entity " + id + " at " + pos, divergences, produced, subject));
        }
    }

    public static void assertItemsHolderShape(NBTTagCompound holderTag) {
        INBTBase rawItems = holderTag.get("Items");
        if (rawItems != null && !(rawItems instanceof NBTTagList)) {
            throw new AssertionError("Fixture fidelity: the holder's Items is " + rawItems
                    + ", which no producer writes; an empty read of it would pass this check silently");
        }
        NBTTagList items = holderTag.getList("Items", 10);

        NonNullList<ItemStack> stacks = NonNullList.withSize(containerSize(items), ItemStack.EMPTY);
        ItemStackHelper.loadAllItems(holderTag, stacks);

        NBTTagCompound output = ItemStackHelper.saveAllItems(new NBTTagCompound(), stacks);

        List<String> divergences = new ArrayList<>();
        diff("Items", output.getList("Items", 10), items, divergences);
        if (!divergences.isEmpty()) {
            throw new AssertionError(message("items holder", divergences, output, holderTag));
        }
    }

    private static int containerSize(NBTTagList items) {
        int highest = -1;
        for (int i = 0; i < items.size(); i++) {
            highest = Math.max(highest, items.getCompound(i).getByte("Slot"));
            highest = Math.max(highest, i);
        }
        return highest + 1;
    }

    private static IBlockState representativeState(String blockEntityId) {
        ResourceLocation id = new ResourceLocation(blockEntityId);
        IBlockState state = representativeStates().get(id);
        if (state == null) {
            throw new AssertionError("Fixture fidelity: no block hosts block-entity type " + blockEntityId
                    + "; a fixture naming a type vanilla does not register cannot carry a producer's shape");
        }
        return state;
    }

    private static synchronized Map<ResourceLocation, IBlockState> representativeStates() {
        if (representativeStates != null) {
            return representativeStates;
        }
        TestRegistries.bootstrap();
        Map<ResourceLocation, IBlockState> states = new HashMap<>();
        for (Object registered : IRegistry.BLOCK) {
            Block block = (Block) registered;
            if (!(block instanceof ITileEntityProvider)) {
                continue;
            }
            ITileEntityProvider entityBlock = (ITileEntityProvider) block;
            IBlockState state = block.getDefaultState();
            TileEntity blockEntity = entityBlock.createNewTileEntity(null);
            if (blockEntity == null) {
                continue;
            }
            TileEntityType<?> type = blockEntity.getType();
            states.putIfAbsent(IRegistry.BLOCK_ENTITY_TYPE.getKey(type), state);
        }
        representativeStates = states;
        return states;
    }

    private static void diff(String path, INBTBase produced, @Nullable INBTBase fixture, List<String> divergences) {
        if (fixture == null) {
            divergences.add(path + ": the producer writes " + produced + ", the fixture omits it");
            return;
        }
        if (produced instanceof NBTTagCompound && fixture instanceof NBTTagCompound) {
            NBTTagCompound producedCompound = (NBTTagCompound) produced;
            NBTTagCompound fixtureCompound = (NBTTagCompound) fixture;
            for (String key : producedCompound.keySet()) {
                diff(child(path, key), producedCompound.get(key), fixtureCompound.get(key), divergences);
            }
            for (String key : fixtureCompound.keySet()) {
                if (!producedCompound.contains(key)) {
                    divergences.add(child(path, key) + ": the fixture carries " + fixtureCompound.get(key)
                            + ", the producer writes no such key");
                }
            }
            return;
        }
        if (produced instanceof NBTTagList && fixture instanceof NBTTagList) {
            NBTTagList producedList = (NBTTagList) produced;
            NBTTagList fixtureList = (NBTTagList) fixture;
            if (producedList.size() != fixtureList.size()) {
                divergences.add(path + ": the producer writes " + producedList.size() + " element(s), the fixture "
                        + fixtureList.size());
                return;
            }
            for (int i = 0; i < producedList.size(); i++) {
                diff(path + "[" + i + "]", producedList.get(i), fixtureList.get(i), divergences);
            }
            return;
        }
        if (!produced.equals(fixture)) {
            divergences.add(path + ": the producer writes " + produced + ", the fixture " + fixture);
        }
    }

    private static String child(String path, String key) {
        return path.isEmpty() ? key : path + "." + key;
    }

    private static String message(String subject, List<String> divergences, NBTTagCompound produced,
            NBTTagCompound fixture) {
        StringBuilder text = new StringBuilder();
        text.append("Fixture fidelity: the ").append(subject)
                .append(" fixture is not the shape its vanilla producer emits.\n")
                .append("A fixture that omits a key the producer always writes collapses the cases the test means\n")
                .append("to distinguish, so the test can pass for a reason unrelated to the behavior it names.\n")
                .append("Build the fixture from the producer (BlockEntityFixtures / ItemFixtures), not by hand.\n");
        for (String divergence : divergences) {
            text.append("  - ").append(divergence).append('\n');
        }
        text.append("producer: ").append(produced).append('\n');
        text.append("fixture:  ").append(fixture);
        return text.toString();
    }
}
