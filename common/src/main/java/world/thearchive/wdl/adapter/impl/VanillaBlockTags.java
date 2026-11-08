// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.CloseableResourceManager;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.tags.TagLoader;
import net.minecraft.tags.TagLoader.ElementLookup;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.validation.DirectoryValidator;
import org.jspecify.annotations.Nullable;

/**
 * The two heightmap block lists as the game jar's own data files define them, resolved once and never read from the
 * client's tag bindings, which a version-translating connection can leave empty for these two lists. Throws when either
 * list is missing or empty rather than computing heightmaps from nothing.
 */
final class VanillaBlockTags {
    private static final String VANILLA_PACK_ID = "vanilla";

    private static @Nullable VanillaBlockTags loaded;

    private final Set<Block> motionBlocking;
    private final Set<Block> motionBlockingNoLeaves;

    private VanillaBlockTags(Set<Block> motionBlocking, Set<Block> motionBlockingNoLeaves) {
        this.motionBlocking = motionBlocking;
        this.motionBlockingNoLeaves = motionBlockingNoLeaves;
    }

    static synchronized VanillaBlockTags get() {
        VanillaBlockTags cached = loaded;
        if (cached == null) {
            cached = load();
            loaded = cached;
        }
        return cached;
    }

    Set<Block> motionBlocking() {
        return motionBlocking;
    }

    Set<Block> motionBlockingNoLeaves() {
        return motionBlockingNoLeaves;
    }

    private static VanillaBlockTags load() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();

        PackRepository packs = new PackRepository(new ServerPacksSource(new DirectoryValidator(path -> true)));
        packs.reload();
        packs.setSelected(List.of(VANILLA_PACK_ID));
        List<PackResources> openPacks = packs.openAllSelected();
        try (CloseableResourceManager resources = new MultiPackResourceManager(PackType.SERVER_DATA, openPacks)) {
            @SuppressWarnings("unchecked")
            ElementLookup<Holder<Block>> lookup = (ElementLookup<Holder<Block>>) ElementLookup
                    .fromFrozenRegistry(BuiltInRegistries.BLOCK);
            Map<TagKey<Block>, List<Holder<Block>>> tags = TagLoader.loadTagsForRegistry(resources, Registries.BLOCK,
                    lookup);
            return new VanillaBlockTags(blocks(tags, BlockTags.BLOCKS_MOTION_IN_HEIGHTMAP),
                    blocks(tags, BlockTags.BLOCKS_MOTION_IN_HEIGHTMAP_NO_LEAVES));
        }
    }

    private static Set<Block> blocks(Map<TagKey<Block>, List<Holder<Block>>> tags, TagKey<Block> key) {
        List<Holder<Block>> holders = tags.get(key);
        if (holders == null || holders.isEmpty()) {
            throw new IllegalStateException("the game jar's data files define no " + key.location() + " block tag");
        }
        return holders.stream().map(Holder::value).collect(Collectors.toUnmodifiableSet());
    }
}
