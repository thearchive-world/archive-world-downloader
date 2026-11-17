// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.locale.Language;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.ChunkPos;

import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.EntityBudget;
import world.thearchive.wdl.core.WdlConfig;
import world.thearchive.wdl.core.report.DownloadReportLog;
import world.thearchive.wdl.core.report.DownloadSession;

/**
 * Entity budget axis: with the budget already reached, a new entity is skipped and the player is told in chat while the
 * download runs, the finish says the download is incomplete and records the skip as a loss, and an entity held before
 * the budget was reached still saves.
 */
@SuppressWarnings("UnstableApiUsage")
public class WdlEntityBudgetNoticeTest implements FabricClientGameTest {
    private static final String BRIDGE_LOGGER = "world.thearchive.wdl.platform.AbstractPlatformBridge";
    private static final String FOLDER = "wdl-entity-budget-notice";
    private static final String COUNT_MARK = "@count@";
    private static final String HELD = "Held";
    private static final String SKIPPED = "Skipped";

    @Override
    public void runTest(ClientGameTestContext context) {
        try (MultiplayerFixture fixture = MultiplayerFixture.connect(context);
                LogCapture chat = new LogCapture(BRIDGE_LOGGER)) {
            TestServerContext server = fixture.server();
            SaveFixture.reset(context.computeOnClient(client -> client.getLevelSource().getBaseDir()), FOLDER);
            Pattern skippedNotice = context.computeOnClient(client -> chatPattern("wdl.chat.entities_skipped"));
            Pattern incompleteNotice = context.computeOnClient(client -> chatPattern("wdl.chat.download_incomplete"));

            ChunkPos startChunk = context.computeOnClient(client -> client.player.chunkPosition());
            BlockPos playerPos = context.computeOnClient(client -> client.player.blockPosition());
            int groundY = playerPos.getY();
            int minX = startChunk.getMinBlockX();
            int minZ = startChunk.getMinBlockZ();

            CaptureDriver run = CaptureDriver.start(context, new DownloadTarget(FOLDER, FOLDER, DownloadMode.NEW),
                    WdlConfig.DEFAULTS);
            run.tick(5);

            EntityFixture.summonNamedCow(server, minX + 3.5, groundY, minZ + 3.5, HELD);
            run.tickUntil(() -> context.computeOnClient(client -> EntityFixture.holdsNamed(client, HELD)),
                    "the client never held the cow summoned before the budget was reached");

            run.replaceEntityBudget(EntityBudget.ofBytes(0));
            EntityFixture.summonNamedCow(server, minX + 12.5, groundY, minZ + 12.5, SKIPPED);
            run.tickUntil(() -> context.computeOnClient(client -> EntityFixture.holdsNamed(client, SKIPPED)),
                    "the client never held the cow summoned after the budget was reached");
            run.tickUntil(() -> chatMatches(chat, skippedNotice),
                    "the chat never told the player that new entities are skipped");

            Path saveRoot = run.stopAndAwaitSave();

            Check.that(chatMatches(chat, incompleteNotice),
                    "the finish did not tell the player the download is incomplete: " + chatLines(chat));
            List<DownloadSession> downloads;
            try {
                downloads = DownloadReportLog.readDownloads(saveRoot);
            } catch (IOException e) {
                throw new AssertionError("the download report under " + saveRoot + " could not be read", e);
            }
            Check.that(downloads.size() == 1, "expected one download record, got " + downloads.size());
            DownloadSession recorded = downloads.get(0);
            Check.that(recorded.isComplete(), "the download left no completion record");
            Check.that(recorded.losses().getOrDefault("skipped_entities", 0) >= 1,
                    "the report records no skipped entities among its losses: " + recorded.losses());

            List<CompoundTag> saved = CaptureReadback.overworldEntityChunks(saveRoot).stream()
                    .flatMap(chunk -> CaptureReadback.entities(chunk).stream())
                    .toList();
            Check.that(EntityFixture.namedCount(saved, HELD) > 0,
                    "the cow held before the budget was reached is missing from the save, "
                            + "so the absence below proves nothing");
            Check.that(EntityFixture.namedCount(saved, SKIPPED) == 0,
                    "the cow skipped at the budget was written to the save");
        }
    }

    private static Pattern chatPattern(String key) {
        Check.that(Language.getInstance().has(key), "no catalog entry for " + key);
        String rendered = Component.translatable(key, COUNT_MARK).getString();
        int mark = rendered.indexOf(COUNT_MARK);
        Check.that(mark >= 0, "the line for " + key + " does not show its count: " + rendered);
        return Pattern.compile(Pattern.quote(rendered.substring(0, mark)) + "\\d+"
                + Pattern.quote(rendered.substring(mark + COUNT_MARK.length())));
    }

    private static boolean chatMatches(LogCapture chat, Pattern line) {
        return chatLines(chat).stream().anyMatch(message -> line.matcher(message).matches());
    }

    private static List<String> chatLines(LogCapture chat) {
        return chat.events().stream().map(event -> event.getMessage().getFormattedMessage()).toList();
    }
}
