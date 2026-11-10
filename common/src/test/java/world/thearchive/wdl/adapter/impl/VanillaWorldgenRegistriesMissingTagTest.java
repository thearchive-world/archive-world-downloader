// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter.impl;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.tags.TagLoader;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import world.thearchive.wdl.adapter.LevelDataWriter;
import world.thearchive.wdl.core.WorldOutputConfig;
import world.thearchive.wdl.testsupport.TestRegistries;

/** The worldgen rebuild on a client whose item tags are what a server sent, not the game's own. */
class VanillaWorldgenRegistriesMissingTagTest {
    private final LevelDataWriter writer = new LevelDataWriterImpl();

    @TempDir
    private Path saves;

    @BeforeAll
    static void primeTags() {
        TestRegistries.frozen();
    }

    @Test
    void defaultWorldSavesWithoutTheArmorEnchantableTag() throws IOException {
        withItemTags(tags -> tags.remove(ItemTags.ARMOR_ENCHANTABLE), () -> assertSaves("DEFAULT"));
    }

    @Test
    void flatWorldSavesWithoutTheArmorEnchantableTag() throws IOException {
        withItemTags(tags -> tags.remove(ItemTags.ARMOR_ENCHANTABLE), () -> assertSaves("FLAT"));
    }

    @Test
    void defaultWorldSavesWithNoItemTagsAtAll() throws IOException {
        withItemTags(Map::clear, () -> assertSaves("DEFAULT"));
    }

    @Test
    void theLoadLeavesTheItemTagsAsTheServerSentThem() throws IOException {
        withItemTags(tags -> tags.remove(ItemTags.ARMOR_ENCHANTABLE), () -> {
            VanillaWorldgenRegistries.get();
            assertTrue(BuiltInRegistries.ITEM.get(ItemTags.ARMOR_ENCHANTABLE).isEmpty(),
                    "the load reads the vanilla pack's tags and applies none of them to the client's registry");
        });
    }

    private void assertSaves(String worldType) throws IOException {
        Properties properties = new Properties();
        properties.setProperty("worldType", worldType);
        LevelDataWriter.LevelData built = writer.buildLevelData(TestRegistries.frozen(),
                WorldOutputConfig.parse(properties), null);
        LevelStorageSource source = LevelStorageSource.createDefault(saves);
        try (LevelStorageSource.LevelStorageAccess access = source.createAccess(worldType)) {
            writer.save(access, built, null);
        }
        assertTrue(Files.exists(saves.resolve(worldType).resolve("level.dat")));
    }

    private static void withItemTags(Consumer<Map<TagKey<Item>, List<Holder<Item>>>> change, Body body)
            throws IOException {
        Map<TagKey<Item>, List<Holder<Item>>> full = BuiltInRegistries.ITEM.getTags()
                .collect(Collectors.toMap(HolderSet.Named::key, named -> named.stream().toList()));
        assertTrue(full.containsKey(ItemTags.ARMOR_ENCHANTABLE),
                "the item registry holds the game's own tags before the test changes them");
        Map<TagKey<Item>, List<Holder<Item>>> reduced = new HashMap<>(full);
        change.accept(reduced);
        BuiltInRegistries.ITEM.prepareTagReload(new TagLoader.LoadResult<>(Registries.ITEM, reduced)).apply();
        try {
            VanillaWorldgenRegistries.resetForTesting();
            body.run();
        } finally {
            BuiltInRegistries.ITEM.prepareTagReload(new TagLoader.LoadResult<>(Registries.ITEM, full)).apply();
            VanillaWorldgenRegistries.resetForTesting();
        }
    }

    private interface Body {
        void run() throws IOException;
    }
}
