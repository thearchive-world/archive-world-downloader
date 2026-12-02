// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import org.apache.logging.log4j.LogManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import world.thearchive.wdl.testsupport.LogCapture;
import world.thearchive.wdl.testsupport.TestRegistries;

class MapWriteTaskTest {
    @BeforeAll
    static void bootstrapVanilla() {
        TestRegistries.bootstrap();
    }

    private static CaptureLossLog lossLog() {
        return new CaptureLossLog(LogManager.getLogger(MapWriteTaskTest.class),
                "failed to write map data {}", "it renders blank in the reopened world");
    }

    private static NBTTagCompound mapData() {
        NBTTagCompound data = new NBTTagCompound();
        data.setString("dimension", "minecraft:overworld");
        data.setByteArray("colors", new byte[16384]);
        return data;
    }

    @Test
    void writesTheCallersTagAndLeavesTheFailureCountAlone(@TempDir Path save) throws Exception {
        Path dataDirectory = save.resolve("data");
        AtomicInteger failures = new AtomicInteger();

        LiveCaptureSession.mapWriteTask(dataDirectory, "map_7", mapData(), failures, lossLog()).run();

        assertEquals(0, failures.get(), "a successful write counts no failure");
        NBTTagCompound envelope;
        try (InputStream in = Files.newInputStream(dataDirectory.resolve("map_7.dat"))) {
            envelope = CompressedStreamTools.readCompressed(in);
        }
        assertEquals("minecraft:overworld", envelope.getCompoundTag("data").getString("dimension"),
                "the map reached disk under its key carrying the caller's own tag");
    }

    @Test
    void countsEveryFailedWriteAndNeverThrows(@TempDir Path save) throws Exception {
        // createDirectories throws FileAlreadyExistsException when a regular file sits at the directory path.
        Path dataDirectory = save.resolve("data");
        Files.write(dataDirectory, "not a directory".getBytes(StandardCharsets.UTF_8));
        AtomicInteger failures = new AtomicInteger();
        CaptureLossLog loss = lossLog();

        LiveCaptureSession.mapWriteTask(dataDirectory, "map_7", mapData(), failures, loss).run();
        LiveCaptureSession.mapWriteTask(dataDirectory, "map_8", mapData(), failures, loss).run();

        assertEquals(2, failures.get(), "the tally accumulates, so it carries the loss magnitude the chat reports");
    }

    @Test
    void namesEveryLostMapThroughTheVoiceItWasHanded(@TempDir Path save) throws Exception {
        Path dataDirectory = save.resolve("data");
        Files.write(dataDirectory, "not a directory".getBytes(StandardCharsets.UTF_8));
        AtomicInteger failures = new AtomicInteger();
        try (LogCapture captured = LogCapture.attach(MapWriteTaskTest.class.getName())) {
            CaptureLossLog loss = lossLog();

            LiveCaptureSession.mapWriteTask(dataDirectory, "map_7", mapData(), failures, loss).run();
            LiveCaptureSession.mapWriteTask(dataDirectory, "map_8", mapData(), failures, loss).run();

            assertEquals(2, captured.count(),
                    "the task speaks only through the voice it is handed, so a caller can bound the stacks");
            assertEquals("INFO", captured.level(1), "a lost map is a soft failure and logs at INFO");
            assertTrue(captured.rendered(1).contains("map_8"), "each line names the map that particular write lost");
            assertNotNull(captured.thrown(0), "the first loss of a cause type carries its stack");
            assertNull(captured.thrown(1),
                    "the handed voice is what bounds the stacks; a task logging on its own would repeat them");
        }
    }

    @Test
    void countsAnUnexpectedRuntimeFailure(@TempDir Path save) throws Exception {
        // A NUL byte is rejected by the Unix path parser the suite runs on, so resolving the target file name throws
        // InvalidPathException before any directory is created.
        Path dataDirectory = save.resolve("data");
        AtomicInteger failures = new AtomicInteger();

        LiveCaptureSession.mapWriteTask(dataDirectory, "map_\u0000", mapData(), failures, lossLog()).run();

        assertEquals(1, failures.get(), "a runtime failure is counted, not merely logged");
        if (Files.isDirectory(dataDirectory)) {
            try (Stream<Path> written = Files.list(dataDirectory)) {
                assertFalse(written.findAny().isPresent(), "nothing was written");
            }
        }
    }

    @Test
    void aRewriteBlockedAtItsStagedFileIsCountedAndKeepsTheEarlierPicture(@TempDir Path save) throws Exception {
        Path dataDirectory = save.resolve("data");
        AtomicInteger failures = new AtomicInteger();
        NBTTagCompound later = mapData();
        later.setString("dimension", "minecraft:the_nether");
        try (LogCapture captured = LogCapture.attach(MapWriteTaskTest.class.getName())) {
            CaptureLossLog loss = lossLog();
            LiveCaptureSession.mapWriteTask(dataDirectory, "map_7", mapData(), failures, loss).run();
            Files.createDirectory(dataDirectory.resolve("map_7.dat.tmp"));

            LiveCaptureSession.mapWriteTask(dataDirectory, "map_7", later, failures, loss).run();

            assertEquals(1, failures.get(), "the blocked rewrite is counted as a lost map");
            assertEquals(1, captured.count(), "the loss log takes one line for the blocked rewrite");
            assertTrue(captured.rendered(0).contains("map_7"), "the line names the map the rewrite lost");
        }
        NBTTagCompound envelope;
        try (InputStream in = Files.newInputStream(dataDirectory.resolve("map_7.dat"))) {
            envelope = CompressedStreamTools.readCompressed(in);
        }
        assertEquals("minecraft:overworld", envelope.getCompoundTag("data").getString("dimension"),
                "the blocked rewrite left the earlier picture on disk");
    }
}
