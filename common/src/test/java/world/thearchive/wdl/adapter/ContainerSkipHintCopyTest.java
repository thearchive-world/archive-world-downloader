// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ContainerSkipHintCopyTest {
    private static final Path LANG_DIRECTORY = Paths.get("src/main/resources/assets/wdl/lang");
    private static final int SHIPPED_LOCALES = 33;
    private static final String BODY_KEY = "wdl.toast.container_skipped.body";
    private static final List<String> HINT_KEYS = Arrays.asList("wdl.toast.container_skipped.title", BODY_KEY,
            "wdl.settings.option.skipped_color", "wdl.settings.option.skipped_color.tooltip");

    @Test
    void theWindowIsTwentySeconds() {
        assertEquals(400L, OpenClickTracker.freshWindowTicks(), "the toast tells the player to wait 20 seconds");
    }

    @Test
    void everyLocaleBodySaysTwenty() {
        List<Path> files = langFiles();
        assertEquals(SHIPPED_LOCALES, files.size());
        for (Path file : files) {
            String body = load(file).get(BODY_KEY);
            assertNotNull(body, file + " lacks " + BODY_KEY);
            assertTrue(body.contains("20"), file + " must say 20 seconds: " + body);
        }
    }

    @Test
    void everyLocaleHasTheFourKeys() {
        List<Path> files = langFiles();
        assertEquals(SHIPPED_LOCALES, files.size());
        for (Path file : files) {
            Map<String, String> catalog = load(file);
            for (String key : HINT_KEYS) {
                assertTrue(catalog.containsKey(key), file + " lacks " + key);
            }
        }
    }

    private static List<Path> langFiles() {
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(LANG_DIRECTORY, "*.json")) {
            for (Path entry : entries) {
                files.add(entry);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot list " + LANG_DIRECTORY.toAbsolutePath(), e);
        }
        return files;
    }

    private static Map<String, String> load(Path file) {
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            return new Gson().fromJson(reader, new TypeToken<Map<String, String>>() {}.getType());
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + file.toAbsolutePath(), e);
        }
    }
}
