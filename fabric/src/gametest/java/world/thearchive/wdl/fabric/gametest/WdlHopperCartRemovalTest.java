// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.WdlConfig;

/**
 * Hopper minecart axis: every item a hopper minecart takes is left out of the save, whether its cart ran on a powered
 * loop from before the download started or was placed on one after the start, stood parked from before or from after
 * the start, or ran on a loop seen only through a spectated camera far from the parked player, while items on a floor
 * with no cart are written.
 */
@SuppressWarnings("UnstableApiUsage")
public class WdlHopperCartRemovalTest implements FabricClientGameTest {
    private static final String SESSION_LOGGER = "world.thearchive.wdl.adapter.LiveCaptureSession";
    private static final String FOLDER = "wdl-hopper-cart-removal";
    private static final Pattern AT_HOPPER = Pattern.compile("(\\d+) at a hopper \\+");
    private static final String ITEM_ID = "minecraft:item";
    private static final String HOPPER_MINECART_ID = "minecraft:hopper_minecart";
    private static final double CART_SPEED = 0.4;
    private static final double GRID_OFFSET = 0.4;
    private static final int LOOP_WAVES = 3;
    private static final int PARKED_WAVES = 6;
    private static final int RUN_UP_TICKS = 100;
    private static final int WAVE_GAP_TICKS = 10;
    private static final double TRACK_OFFSET = 0.125;
    private static final String CAMERA_TAG = "wdl_cart_camera";
    private static final String CAMERA_ID = "minecraft:pig";
    private static final int ITEM_VIEW_BLOCKS = 96;
    private static final int TRAVEL_BLOCKS = 240;
    // Short enough that each hop stays inside the range the server tracks the pig in for its player.
    private static final int STEP_BLOCKS = 40;

    private record Loop(int west, int east, int north, int south) {}

    private record Area(String name, AABB box, int carts) {}

    @Override
    public void runTest(ClientGameTestContext context) {
        try (LogCapture sessionLog = new LogCapture(SESSION_LOGGER);
                MultiplayerFixture fixture = MultiplayerFixture.connect(context)) {
            TestServerContext server = fixture.server();
            SaveFixture.reset(context.computeOnClient(client -> client.getLevelSource().getBaseDir()), FOLDER);

            BlockPos playerPos = context.computeOnClient(client -> client.player.blockPosition());
            int playerX = playerPos.getX();
            int playerZ = playerPos.getZ();
            int groundY = playerPos.getY();
            int railY = groundY + 1;
            int floorY = groundY + 2;
            double itemY = groundY + 3.0;

            Loop seededLoop = new Loop(playerX + 4, playerX + 13, playerZ - 16, playerZ - 11);
            Loop waitedLoop = new Loop(playerX + 4, playerX + 13, playerZ + 11, playerZ + 16);
            BlockPos earlyRail = new BlockPos(playerX - 8, railY, playerZ - 12);
            BlockPos lateRail = new BlockPos(playerX - 8, railY, playerZ + 12);
            BlockPos controlFloor = new BlockPos(playerX - 8, floorY, playerZ);
            Area seeded = new Area("the loop whose two carts ran from before the start", loopBox(seededLoop, groundY),
                    2);
            Area waited = new Area("the loop whose cart was placed after the start", loopBox(waitedLoop, groundY), 1);
            Area parkedEarly = new Area("the cart parked from before the start", cellBox(earlyRail, groundY), 1);
            Area parkedLate = new Area("the cart parked after the start", cellBox(lateRail, groundY), 1);
            Area control = new Area("the floor with no cart", cellBox(controlFloor, groundY), 0);
            List<Area> cartAreas = List.of(seeded, waited, parkedEarly, parkedLate);

            buildLoop(server, seededLoop, groundY);
            buildLoop(server, waitedLoop, groundY);
            buildPark(server, earlyRail, groundY);
            buildPark(server, lateRail, groundY);
            buildControl(server, controlFloor, groundY);
            context.waitFor(client -> client.level.getBlockState(new BlockPos(seededLoop.west(), railY,
                    seededLoop.north())).is(Blocks.RAIL)
                    && client.level.getBlockState(new BlockPos(waitedLoop.east(), floorY, waitedLoop.south()))
                            .is(Blocks.STONE)
                    && client.level.getBlockState(earlyRail).is(Blocks.RAIL)
                    && client.level.getBlockState(lateRail.above()).is(Blocks.STONE)
                    && client.level.getBlockState(controlFloor).is(Blocks.STONE));

            summonCart(server, seededLoop.west() + 3.5, railY, seededLoop.north() + 0.5, CART_SPEED);
            summonCart(server, seededLoop.east() - 2.5, railY, seededLoop.south() + 0.5, -CART_SPEED);
            summonCart(server, earlyRail.getX() + 0.5, railY, earlyRail.getZ() + 0.5, 0.0);
            context.waitFor(client -> carts(client.level, seeded).size() == seeded.carts()
                    && carts(client.level, parkedEarly).size() == parkedEarly.carts());
            context.waitTicks(RUN_UP_TICKS);

            CaptureDriver run = CaptureDriver.start(context, new DownloadTarget(FOLDER, FOLDER, DownloadMode.NEW),
                    WdlConfig.DEFAULTS);
            run.tick(5);

            summonCart(server, waitedLoop.west() + 3.5, railY, waitedLoop.north() + 0.5, CART_SPEED);
            summonCart(server, lateRail.getX() + 0.5, railY, lateRail.getZ() + 0.5, 0.0);
            run.tickUntil(() -> context.computeOnClient(client -> carts(client.level, waited).size() == waited.carts()
                    && carts(client.level, parkedLate).size() == parkedLate.carts()),
                    "the client never held the carts placed after the start");
            run.tick(RUN_UP_TICKS);
            List<String> wrongCarts = new ArrayList<>();
            for (Area area : cartAreas) {
                int held = serverCarts(server, area);
                if (held != area.carts()) {
                    wrongCarts.add(area.name() + " holds " + held + " carts on the server, not " + area.carts());
                }
            }
            Check.that(wrongCarts.isEmpty(), String.join("; ", wrongCarts));

            int controlItems = summonGrid(server, controlFloor, itemY);
            run.tickUntil(() -> context.computeOnClient(client -> client.level
                    .getEntitiesOfClass(ItemEntity.class, control.box()).size() == controlItems),
                    "the client never held the items on " + control.name());

            Map<Area, Integer> summoned = new LinkedHashMap<>();
            for (int wave = 0; wave < Math.max(LOOP_WAVES, PARKED_WAVES); wave++) {
                if (wave < LOOP_WAVES) {
                    summoned.merge(seeded, summonLoopItems(server, seededLoop, itemY), Integer::sum);
                    summoned.merge(waited, summonLoopItems(server, waitedLoop, itemY), Integer::sum);
                }
                summoned.merge(parkedEarly, summonGrid(server, earlyRail.above(), itemY), Integer::sum);
                summoned.merge(parkedLate, summonGrid(server, lateRail.above(), itemY), Integer::sum);
                run.tickUntil(() -> cartAreas.stream().allMatch(area -> serverItems(server, area) == 0),
                        () -> "the carts never took every item: left " + leftItems(server, cartAreas));
                run.tickUntil(() -> context.computeOnClient(client -> cartAreas.stream().allMatch(area -> client.level
                        .getEntitiesOfClass(ItemEntity.class, area.box()).isEmpty())),
                        "the client kept holding items the carts took");
                run.tick(WAVE_GAP_TICKS);
            }

            // Read before the camera leaves: the server may unload these areas once its player follows the camera.
            Map<Area, Integer> taken = new LinkedHashMap<>();
            for (Area area : cartAreas) {
                taken.put(area, takenBy(server, area));
            }

            server.runCommand("summon minecraft:pig " + (playerX + 0.5) + " " + groundY + " " + (playerZ + 0.5)
                    + " {Tags:[\"" + CAMERA_TAG + "\"],NoAI:1b}");
            run.tickUntil(() -> context.computeOnClient(client -> client.level
                    .getEntities((Entity) null, new AABB(playerPos).inflate(2), WdlHopperCartRemovalTest::isCamera)
                    .size() == 1), "the client never held the pig to spectate");
            server.runCommand("gamemode spectator @a");
            server.runCommand("spectate @e[tag=" + CAMERA_TAG + ",limit=1] @p");
            run.tickUntil(() -> context.computeOnClient(client -> isCamera(client.getCameraEntity())),
                    "the client's camera never became the spectated pig");
            for (int traveled = STEP_BLOCKS; traveled <= TRAVEL_BLOCKS; traveled += STEP_BLOCKS) {
                double cameraX = playerX + traveled + 0.5;
                // The server shows no entity in a chunk it has not sent, and the client keeps a removed pig as its
                // camera, so each hop first waits until the client holds the destination's chunk.
                run.tickUntil(() -> context.computeOnClient(client -> holdsChunk(client, cameraX, playerZ + 0.5)),
                        () -> "the client never held the chunk at x " + cameraX + " before the hop: "
                                + cameraState(context, server));
                // A hop before the server has handled the client's acceptance of a teleport sends the player back to
                // its old place every tick after, so the player never reaches the camera.
                run.tickUntil(() -> server.computeOnServer(minecraftServer -> minecraftServer.getPlayerList()
                        .getPlayers().stream().noneMatch(WdlHopperCartRemovalTest::awaitsTeleportAcceptance)),
                        "the server never handled the client's acceptance of its last teleport");
                server.runCommand("tp @e[tag=" + CAMERA_TAG + ",limit=1] " + cameraX + " " + groundY + " "
                        + (playerZ + 0.5));
                run.tickUntil(() -> server.computeOnServer(minecraftServer -> minecraftServer.getPlayerList()
                        .getPlayers().stream().allMatch(player -> Math.abs(player.getX() - cameraX) < 0.5))
                        && context.computeOnClient(client -> isCamera(client.getCameraEntity())
                                && !client.getCameraEntity().isRemoved()
                                && Math.abs(client.getCameraEntity().getX() - cameraX) < 0.5
                                && holdsChunk(client, client.getCameraEntity().getX(),
                                        client.getCameraEntity().getZ())),
                        () -> "the camera never reached x " + cameraX + ": " + cameraState(context, server));
            }

            Loop spectatedLoop = new Loop(playerX + TRAVEL_BLOCKS + 4, playerX + TRAVEL_BLOCKS + 13, playerZ - 16,
                    playerZ - 11);
            Area spectated = new Area("the loop seen only through the spectated camera",
                    loopBox(spectatedLoop, groundY), 1);
            run.tickUntil(() -> context.computeOnClient(client -> holdsChunk(client, spectatedLoop.west() - 1,
                    spectatedLoop.north() - 1)
                    && holdsChunk(client, spectatedLoop.east() + 1, spectatedLoop.south() + 1)),
                    "the client never held the chunks around the camera");
            buildLoop(server, spectatedLoop, groundY);
            run.tickUntil(() -> context.computeOnClient(client -> client.level.getBlockState(new BlockPos(
                    spectatedLoop.west(), railY, spectatedLoop.north())).is(Blocks.RAIL)
                    && client.level.getBlockState(new BlockPos(spectatedLoop.east(), floorY, spectatedLoop.south()))
                            .is(Blocks.STONE)),
                    "the client never saw the loop built at the camera");
            double spawnX = spectatedLoop.west() + 3.5;
            double spawnZ = spectatedLoop.north() + 0.5;
            summonCart(server, spawnX, railY, spawnZ, CART_SPEED);
            run.tickUntil(() -> context.computeOnClient(client -> carts(client.level, spectated).size() == 1
                    && carts(client.level, spectated).get(0).distanceToSqr(spawnX, railY, spawnZ) > 1.0),
                    "the client never saw the cart at the camera run");
            for (int wave = 0; wave < LOOP_WAVES; wave++) {
                summoned.merge(spectated, summonLoopItems(server, spectatedLoop, itemY), Integer::sum);
                run.tickUntil(() -> serverItems(server, spectated) == 0,
                        () -> "the cart never took every item: left " + leftItems(server, List.of(spectated)));
                run.tickUntil(() -> context.computeOnClient(client -> client.level
                        .getEntitiesOfClass(ItemEntity.class, spectated.box()).isEmpty()),
                        "the client kept holding items the cart at the camera took");
                run.tick(WAVE_GAP_TICKS);
            }
            taken.put(spectated, takenBy(server, spectated));
            Check.that(context.computeOnClient(client -> isCamera(client.getCameraEntity())
                    && !client.getCameraEntity().isRemoved()), "the client's camera left the spectated pig");
            double parkedBlocks = context.computeOnClient(client -> spectatedLoop.west() - 1 - client.player.getX());
            Check.that(parkedBlocks > ITEM_VIEW_BLOCKS, "the client player is " + parkedBlocks + " blocks from "
                    + spectated.name() + ", not more than " + ITEM_VIEW_BLOCKS + ", so it cannot tell the camera "
                    + "from the player");
            Path saveRoot = run.stopAndAwaitSave();

            List<CompoundTag> savedItems = CaptureReadback.overworldEntityChunks(saveRoot).stream()
                    .flatMap(chunk -> CaptureReadback.entities(chunk).stream())
                    .filter(entity -> ITEM_ID.equals(entity.getString("id").orElse("")))
                    .toList();
            int controlSaved = savedIn(savedItems, control);
            Check.that(controlSaved == controlItems, "the save holds " + controlSaved + " of the " + controlItems
                    + " items on " + control.name() + ", so the absences below prove nothing: " + savedItems);
            List<String> missedTakes = new ArrayList<>();
            List<String> kept = new ArrayList<>();
            for (Area area : taken.keySet()) {
                int areaTaken = taken.get(area);
                int areaSummoned = summoned.get(area);
                if (areaTaken != areaSummoned) {
                    missedTakes.add("the carts of " + area.name() + " took " + areaTaken + " of the " + areaSummoned
                            + " items summoned there");
                }
                int saved = savedIn(savedItems, area);
                if (saved > 0) {
                    kept.add(area.name() + " kept " + saved + " of the " + areaTaken + " items its carts took");
                }
            }
            Check.that(missedTakes.isEmpty(), String.join("; ", missedTakes));
            Check.that(kept.isEmpty(), "items a hopper minecart took were written: " + String.join("; ", kept));

            List<String> finishLines = sessionLog.events().stream()
                    .map(event -> event.getMessage().getFormattedMessage())
                    .filter(message -> message.startsWith("entity capture: received"))
                    .toList();
            Check.that(finishLines.size() == 1, "expected one entity capture finish line, got " + finishLines);
            Matcher atHopper = AT_HOPPER.matcher(finishLines.get(0));
            Check.that(atHopper.find(), "the finish line has no hopper count: " + finishLines.get(0));
            int allTaken = taken.values().stream().mapToInt(Integer::intValue).sum();
            Check.that(Long.parseLong(atHopper.group(1)) == allTaken, "the finish line counts " + atHopper.group(1)
                    + " at a hopper, not the " + allTaken + " items the carts took: " + finishLines.get(0));
        }
    }

    private static AABB loopBox(Loop loop, int groundY) {
        return new AABB(loop.west() - 1, groundY, loop.north() - 1, loop.east() + 2, groundY + 6, loop.south() + 2);
    }

    private static AABB cellBox(BlockPos cell, int groundY) {
        return new AABB(cell.getX() - 2, groundY, cell.getZ() - 2, cell.getX() + 3, groundY + 6, cell.getZ() + 3);
    }

    private static void buildLoop(TestServerContext server, Loop loop, int groundY) {
        int railY = groundY + 1;
        int floorY = groundY + 2;
        fill(server, loop.west() - 1, groundY, loop.north() - 1, loop.east() + 1, groundY + 5, loop.south() + 1,
                "minecraft:air");
        fill(server, loop.west(), groundY, loop.north(), loop.east(), groundY, loop.south(), "minecraft:stone");
        for (int z : new int[] { loop.north(), loop.south() }) {
            fill(server, loop.west() + 1, groundY, z, loop.east() - 1, groundY, z, "minecraft:redstone_block");
            fill(server, loop.west() + 1, railY, z, loop.east() - 1, railY, z,
                    "minecraft:powered_rail[shape=east_west,powered=true]");
        }
        for (int x : new int[] { loop.west(), loop.east() }) {
            fill(server, x, groundY, loop.north() + 1, x, groundY, loop.south() - 1, "minecraft:redstone_block");
            fill(server, x, railY, loop.north() + 1, x, railY, loop.south() - 1,
                    "minecraft:powered_rail[shape=north_south,powered=true]");
        }
        setBlock(server, loop.west(), railY, loop.north(), "minecraft:rail[shape=south_east]");
        setBlock(server, loop.east(), railY, loop.north(), "minecraft:rail[shape=south_west]");
        setBlock(server, loop.east(), railY, loop.south(), "minecraft:rail[shape=north_west]");
        setBlock(server, loop.west(), railY, loop.south(), "minecraft:rail[shape=north_east]");
        fill(server, loop.west(), floorY, loop.north(), loop.east(), floorY, loop.south(), "minecraft:stone");
    }

    private static void buildPark(TestServerContext server, BlockPos rail, int groundY) {
        fill(server, rail.getX() - 2, groundY, rail.getZ() - 2, rail.getX() + 2, groundY + 5, rail.getZ() + 2,
                "minecraft:air");
        fill(server, rail.getX() - 1, groundY, rail.getZ() - 1, rail.getX() + 1, groundY, rail.getZ() + 1,
                "minecraft:stone");
        setBlock(server, rail.getX(), rail.getY(), rail.getZ(), "minecraft:rail[shape=north_south]");
        fill(server, rail.getX() - 1, rail.getY() + 1, rail.getZ() - 1, rail.getX() + 1, rail.getY() + 1,
                rail.getZ() + 1, "minecraft:stone");
    }

    private static void buildControl(TestServerContext server, BlockPos floor, int groundY) {
        fill(server, floor.getX() - 2, groundY, floor.getZ() - 2, floor.getX() + 2, groundY + 5, floor.getZ() + 2,
                "minecraft:air");
        fill(server, floor.getX() - 1, floor.getY(), floor.getZ() - 1, floor.getX() + 1, floor.getY(),
                floor.getZ() + 1, "minecraft:stone");
    }

    private static void fill(TestServerContext server, int fromX, int fromY, int fromZ, int toX, int toY, int toZ,
            String state) {
        server.runCommand(String.format(Locale.ROOT, "fill %d %d %d %d %d %d %s strict", fromX, fromY, fromZ, toX, toY,
                toZ, state));
    }

    private static void setBlock(TestServerContext server, int x, int y, int z, String state) {
        server.runCommand(String.format(Locale.ROOT, "setblock %d %d %d %s strict", x, y, z, state));
    }

    private static void summonCart(TestServerContext server, double x, int railY, double z, double motionX) {
        server.runCommand(String.format(Locale.ROOT,
                "summon minecraft:hopper_minecart %.4f %.4f %.4f {Motion:[%.4fd,0.0d,0.0d]}", x, railY + 0.1, z,
                motionX));
    }

    /**
     * The carts run clockwise at 0.4 a tick on the straights, so on each straight their positions keep one offset from
     * the cell grid, which settles within a few laps. An item on a straight sits {@link #TRACK_OFFSET} ahead of its
     * cell's center, which keeps it at least 0.04 from the edge of a cart's reach at each of those positions. On the
     * edge itself the server's take and a strict test of the rounded position it sends can disagree.
     */
    private static int summonLoopItems(TestServerContext server, Loop loop, double itemY) {
        int summoned = 0;
        for (int x = loop.west(); x <= loop.east(); x++) {
            for (int z = loop.north(); z <= loop.south(); z++) {
                boolean westOrEast = x == loop.west() || x == loop.east();
                boolean northOrSouth = z == loop.north() || z == loop.south();
                if (!westOrEast && !northOrSouth) {
                    continue;
                }
                double alongX = 0.0;
                double alongZ = 0.0;
                if (!westOrEast) {
                    alongX = z == loop.north() ? TRACK_OFFSET : -TRACK_OFFSET;
                } else if (!northOrSouth) {
                    alongZ = x == loop.east() ? TRACK_OFFSET : -TRACK_OFFSET;
                }
                summonItem(server, x + 0.5 + alongX, itemY, z + 0.5 + alongZ);
                summoned++;
            }
        }
        return summoned;
    }

    /**
     * The items lie 0.8 apart, farther than an item reaches to merge with another.
     */
    private static int summonGrid(TestServerContext server, BlockPos floor, double itemY) {
        int summoned = 0;
        for (double offsetX : new double[] { -GRID_OFFSET, GRID_OFFSET }) {
            for (double offsetZ : new double[] { -GRID_OFFSET, GRID_OFFSET }) {
                summonItem(server, floor.getX() + 0.5 + offsetX, itemY, floor.getZ() + 0.5 + offsetZ);
                summoned++;
            }
        }
        return summoned;
    }

    private static void summonItem(TestServerContext server, double x, double y, double z) {
        server.runCommand(String.format(Locale.ROOT,
                "summon " + ITEM_ID + " %.4f %.4f %.4f {Item:{id:\"minecraft:cobblestone\",count:1}}", x, y, z));
    }

    private static String cameraState(ClientGameTestContext context, TestServerContext server) {
        String client = context.computeOnClient(minecraft -> {
            Entity camera = minecraft.getCameraEntity();
            if (camera == null) {
                return "the client has no camera";
            }
            String chunk = holdsChunk(minecraft, camera.getX(), camera.getZ()) ? "loaded" : "not loaded";
            return "the client's camera is " + EntityType.getKey(camera.getType()) + (camera.isRemoved() ? ", removed"
                    : "") + ", at " + camera.position() + ", its chunk " + chunk + "; the client player at "
                    + minecraft.player.position();
        });
        String serverSide = server.computeOnServer(minecraftServer -> {
            List<String> parts = new ArrayList<>();
            minecraftServer.getPlayerList().getPlayers().forEach(player -> {
                Entity camera = player.getCamera();
                parts.add("the player at " + player.position() + " spectating " + EntityType.getKey(camera.getType())
                        + " at " + camera.position() + (camera.isAlive() ? "" : ", dead"));
            });
            return String.join(", ", parts);
        });
        return client + "; the server holds " + serverSide;
    }

    private static boolean holdsChunk(Minecraft client, double x, double z) {
        return client.level.getChunkSource().hasChunk(SectionPos.blockToSectionCoord(x),
                SectionPos.blockToSectionCoord(z));
    }

    private static boolean isCamera(@Nullable Entity entity) {
        return entity != null && CAMERA_ID.equals(EntityType.getKey(entity.getType()).toString());
    }

    private static boolean awaitsTeleportAcceptance(ServerPlayer player) {
        try {
            Field awaiting = ServerGamePacketListenerImpl.class.getDeclaredField("awaitingPositionFromClient");
            awaiting.setAccessible(true);
            return awaiting.get(player.connection) != null;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("could not read whether the server awaits a teleport's acceptance", e);
        }
    }

    private static boolean isHopperCart(Entity entity) {
        return HOPPER_MINECART_ID.equals(EntityType.getKey(entity.getType()).toString());
    }

    private static List<Entity> carts(Level level, Area area) {
        return level.getEntities((Entity) null, area.box(), WdlHopperCartRemovalTest::isHopperCart);
    }

    private static int serverCarts(TestServerContext server, Area area) {
        return server.computeOnServer(minecraftServer -> carts(minecraftServer.overworld(), area).size());
    }

    private static int serverItems(TestServerContext server, Area area) {
        return server.computeOnServer(minecraftServer -> minecraftServer.overworld()
                .getEntitiesOfClass(ItemEntity.class, area.box()).size());
    }

    private static String leftItems(TestServerContext server, List<Area> areas) {
        List<String> left = new ArrayList<>();
        for (Area area : areas) {
            left.add(serverItems(server, area) + " on " + area.name());
        }
        return String.join(", ", left);
    }

    private static int takenBy(TestServerContext server, Area area) {
        return server.computeOnServer(minecraftServer -> {
            int taken = 0;
            for (Entity cart : carts(minecraftServer.overworld(), area)) {
                if (!(cart instanceof Container inventory)) {
                    throw new AssertionError("the hopper minecart on " + area.name() + " is no container");
                }
                for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
                    taken += inventory.getItem(slot).getCount();
                }
            }
            return taken;
        });
    }

    private static int savedIn(List<CompoundTag> savedItems, Area area) {
        int saved = 0;
        for (CompoundTag item : savedItems) {
            ListTag position = item.getListOrEmpty("Pos");
            if (area.box().contains(position.getDoubleOr(0, 0), position.getDoubleOr(1, 0),
                    position.getDoubleOr(2, 0))) {
                saved++;
            }
        }
        return saved;
    }
}
