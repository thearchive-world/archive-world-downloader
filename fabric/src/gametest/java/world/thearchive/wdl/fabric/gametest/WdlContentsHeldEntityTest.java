// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.fabric.gametest;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.animal.equine.AbstractChestedHorse;
import net.minecraft.world.entity.vehicle.ContainerEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import world.thearchive.wdl.core.DownloadMode;
import world.thearchive.wdl.core.DownloadTarget;
import world.thearchive.wdl.core.WdlConfig;

@SuppressWarnings("UnstableApiUsage")
public class WdlContentsHeldEntityTest implements FabricClientGameTest {
    private record Cart(UUID id, Vec3 center, ChunkPos chunk) {}

    @Override
    public void runTest(ClientGameTestContext context) {
        try (MultiplayerFixture fixture = MultiplayerFixture.connect(context)) {
            TestServerContext server = fixture.server();
            BlockPos stand = context.computeOnClient(client -> client.player.blockPosition());
            aHeldEnderChestIsNotCounted(context, server, stand.offset(0, 0, -2));
            Cart cart = summonFilledCart(context, server, stand);
            aHeldFirstMinecartOpenIsNotCounted(context, cart);
            aHeldFirstDonkeyOpenIsNotCounted(context, server, stand);
            aHeldMinecartKeepsItsEarlierCapture(context, cart);
            aHeldVillagerStillCapturesItsTrades(context, server, stand);
        }
    }

    private static void aHeldEnderChestIsNotCounted(ClientGameTestContext context, TestServerContext server,
            BlockPos enderChest) {
        ContainerDriver.setBlock(server, enderChest, "minecraft:ender_chest[facing=north]");
        context.waitFor(client -> client.level.getBlockEntity(enderChest) instanceof EnderChestBlockEntity);
        ContainerDriver.aimEyesAt(context, ContainerDriver.center(enderChest));
        ContainerDriver.awaitCrosshair(context, client -> ContainerDriver.isLookingAt(client, enderChest),
                "ender chest " + enderChest);
        CaptureDriver run = start(context, "wdl-held-ender-count");
        int before = run.containerCount();

        try (ContentsHold hold = ContentsHold.install(context)) {
            context.runOnClient(client -> {
                client.hitResult = client.player.raycastHitResult(1.0f, client.getCameraEntity());
                Check.that(ContainerDriver.isLookingAt(client, enderChest),
                        "crosshair drifted off the ender chest before opening: " + client.hitResult);
                client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, (BlockHitResult) client.hitResult);
            });
            hold.awaitHeldForOpenMenu(context, run);
            run.tick(5);
            int after = run.containerCount();
            Check.that(after == before, "the ender chest was counted while its contents were held: " + before
                    + " containers before the open, " + after + " after");
            hold.release();
            hold.awaitPassed();
            run.tickUntil(() -> run.containerCount() == before + 1,
                    () -> "the ender chest was not counted once its contents arrived: " + before
                            + " containers before the open, " + run.containerCount() + " after");
            close(context);
        }
        run.stopAndAwaitSave();
    }

    private static Cart summonFilledCart(ClientGameTestContext context, TestServerContext server, BlockPos stand) {
        double cartX = stand.getX() + 0.5;
        double cartY = stand.getY();
        double cartZ = stand.getZ() + 2 + 0.5;
        server.runCommand("summon minecraft:chest_minecart " + cartX + " " + cartY + " " + cartZ);
        server.runCommand("item replace entity @e[type=minecraft:chest_minecart,limit=1] container.0 "
                + "with minecraft:diamond 7");
        context.waitFor(client -> nearbyCart(client).isPresent());
        return context.computeOnClient(client -> {
            Entity cart = nearbyCart(client).orElseThrow();
            return new Cart(cart.getUUID(), new Vec3(cartX, cartY + 0.35, cartZ), cart.chunkPosition());
        });
    }

    private static void aHeldFirstMinecartOpenIsNotCounted(ClientGameTestContext context, Cart cart) {
        aimAt(context, cart.center(), client -> isLookingAt(client, cart.id()), "chest minecart");
        CaptureDriver run = start(context, "wdl-held-cart-count");
        int before = run.containerCount();

        try (ContentsHold hold = ContentsHold.install(context)) {
            pressUse(context, client -> isLookingAt(client, cart.id()), "chest minecart");
            int heldId = hold.awaitHeldForOpenMenu(context, run);
            context.getInput().releaseKey(options -> options.keyUse);
            run.tick(5);
            checkStillOpen(context, heldId);
            int after = run.containerCount();
            Check.that(after == before, "the chest minecart was counted while its contents were held: " + before
                    + " containers before the open, " + after + " after");
            hold.release();
            hold.awaitPassed();
            run.tickUntil(() -> run.containerCount() == before + 1,
                    () -> "the chest minecart was not counted once its contents arrived: " + before
                            + " containers before the open, " + run.containerCount() + " after");
            close(context);
        }
        run.stopAndAwaitSave();
    }

    private static void aHeldFirstDonkeyOpenIsNotCounted(ClientGameTestContext context, TestServerContext server,
            BlockPos stand) {
        double donkeyX = stand.getX() + 2 + 0.5;
        double donkeyY = stand.getY();
        double donkeyZ = stand.getZ() + 2 + 0.5;
        server.runCommand("summon minecraft:donkey " + donkeyX + " " + donkeyY + " " + donkeyZ
                + " {Tame:1b,ChestedHorse:1b,NoAI:1b}");
        context.waitFor(client -> client.level.getEntities((Entity) null,
                client.player.getBoundingBox().inflate(8)).stream()
                .anyMatch(AbstractChestedHorse.class::isInstance));

        context.runOnClient(client -> client.gui.setScreen(null));
        context.getInput().holdKey(options -> options.keyShift);
        context.waitFor(client -> client.player.getPose() == Pose.CROUCHING);
        aimAt(context, new Vec3(donkeyX, donkeyY + 0.75, donkeyZ), WdlContentsHeldEntityTest::isLookingAtDonkey,
                "donkey");
        CaptureDriver run = start(context, "wdl-held-donkey-count");
        int before = run.containerCount();

        try (ContentsHold hold = ContentsHold.install(context)) {
            context.runOnClient(client -> {
                client.hitResult = client.player.raycastHitResult(1.0f, client.getCameraEntity());
                Check.that(isLookingAtDonkey(client),
                        "crosshair drifted off the donkey before opening: " + client.hitResult);
                EntityHitResult hit = (EntityHitResult) client.hitResult;
                client.gameMode.interact(client.player, hit.getEntity(), hit, InteractionHand.MAIN_HAND);
            });
            hold.awaitHeldForOpenMenu(context, run);
            context.getInput().releaseKey(options -> options.keyShift);
            run.tick(5);
            int after = run.containerCount();
            Check.that(after == before, "the donkey's chest was counted while its contents were held: " + before
                    + " containers before the open, " + after + " after");
            hold.release();
            hold.awaitPassed();
            run.tickUntil(() -> run.containerCount() == before + 1,
                    () -> "the donkey's chest was not counted once its contents arrived: " + before
                            + " containers before the open, " + run.containerCount() + " after");
            close(context);
        }
        run.stopAndAwaitSave();
        context.waitFor(client -> client.player.getPose() == Pose.STANDING);
    }

    private static void aHeldMinecartKeepsItsEarlierCapture(ClientGameTestContext context, Cart cart) {
        aimAt(context, cart.center(), client -> isLookingAt(client, cart.id()), "chest minecart");
        CaptureDriver run = start(context, "wdl-held-cart-reopen");

        pressUse(context, client -> isLookingAt(client, cart.id()), "chest minecart");
        ContainerDriver.awaitMenuSlotItem(context, run, Items.DIAMOND);
        context.getInput().releaseKey(options -> options.keyUse);
        run.tickUntil(() -> run.isCaptured(captured -> captured.containsEntity(cart.id())),
                "the chest minecart was not captured on its first open");
        close(context);

        try (ContentsHold hold = ContentsHold.install(context)) {
            ContainerDriver.awaitCrosshair(context, client -> isLookingAt(client, cart.id()), "chest minecart");
            pressUse(context, client -> isLookingAt(client, cart.id()), "chest minecart");
            int heldId = hold.awaitHeldForOpenMenu(context, run);
            context.getInput().releaseKey(options -> options.keyUse);
            run.tick(5);
            checkStillOpen(context, heldId);
            close(context);
            hold.drop();
            run.tick(3);
        }
        Path save = run.stopAndAwaitSave();

        CompoundTag entityChunk = CaptureReadback.readEntityChunk(save, cart.chunk())
                .orElseThrow(() -> new AssertionError("entity chunk " + cart.chunk() + " is missing from the save"));
        List<String> cartItems = CaptureReadback.entities(entityChunk).stream()
                .filter(entity -> CaptureReadback.entityUuid(entity).filter(cart.id()::equals).isPresent())
                .findFirst()
                .map(CaptureReadback::itemIds)
                .orElseThrow(() -> new AssertionError("the chest minecart is absent from the entities region"));
        Check.that(cartItems.contains("minecraft:diamond"),
                "a re-open whose contents were held lost the chest minecart's earlier capture: " + cartItems);
    }

    private static void aHeldVillagerStillCapturesItsTrades(ClientGameTestContext context, TestServerContext server,
            BlockPos stand) {
        double villagerX = stand.getX() - 2 + 0.5;
        double villagerY = stand.getY();
        double villagerZ = stand.getZ() + 2 + 0.5;
        server.runCommand("summon minecraft:villager " + villagerX + " " + villagerY + " " + villagerZ + " {NoAI:1b,"
                + "VillagerData:{type:\"minecraft:plains\",profession:\"minecraft:farmer\",level:1},"
                + "Offers:{Recipes:[{buy:{id:\"minecraft:emerald\",count:1},sell:{id:\"minecraft:bread\",count:6},"
                + "maxUses:12,uses:0,rewardExp:1b,priceMultiplier:0.05f,demand:0,specialPrice:0,xp:2}]}}");
        context.waitFor(client -> nearbyVillager(client).isPresent());
        aimAt(context, new Vec3(villagerX, villagerY + 1.3, villagerZ), WdlContentsHeldEntityTest::isLookingAtVillager,
                "villager");
        UUID villagerId = context.computeOnClient(client -> nearbyVillager(client).orElseThrow().getUUID());
        CaptureDriver run = start(context, "wdl-held-villager");

        try (ContentsHold hold = ContentsHold.install(context)) {
            pressUse(context, WdlContentsHeldEntityTest::isLookingAtVillager, "villager");
            int heldId = hold.awaitHeldForOpenMenu(context, run);
            context.getInput().releaseKey(options -> options.keyUse);
            run.tickUntil(() -> run.isCaptured(captured -> captured.containsEntity(villagerId)),
                    "the villager's trades were not captured while the merchant menu's contents were held");
            checkStillOpen(context, heldId);
            close(context);
            hold.drop();
        }
        run.stopAndAwaitSave();
    }

    private static CaptureDriver start(ClientGameTestContext context, String folder) {
        CaptureDriver run = CaptureDriver.start(context, new DownloadTarget(folder, folder, DownloadMode.NEW),
                WdlConfig.DEFAULTS);
        run.tick(5);
        return run;
    }

    private static void aimAt(ClientGameTestContext context, Vec3 target, Predicate<Minecraft> onTarget,
            String description) {
        ContainerDriver.aimEyesAt(context, target);
        ContainerDriver.awaitCrosshair(context, onTarget, description);
    }

    private static void pressUse(ClientGameTestContext context, Predicate<Minecraft> onTarget, String description) {
        // The use key, not a direct interact: only its path latches the clicked entity a minecart or villager open
        // binds to.
        context.runOnClient(client -> {
            client.hitResult = client.player.raycastHitResult(1.0f, client.getCameraEntity());
            Check.that(onTarget.test(client), "crosshair drifted off the " + description + " before opening: "
                    + client.hitResult);
            client.gui.setScreen(null);
        });
        context.getInput().holdKey(options -> options.keyUse);
    }

    private static void checkStillOpen(ClientGameTestContext context, int heldId) {
        int openId = context.computeOnClient(client -> client.player.containerMenu.containerId);
        Check.that(openId == heldId, "the open menu is container " + openId + ", not the held " + heldId
                + ": a second open (the held use key repeats) would let its contents past the one-shot hold");
    }

    private static void close(ClientGameTestContext context) {
        context.runOnClient(client -> {
            client.player.closeContainer();
            client.gui.setScreen(null);
        });
    }

    private static Optional<Entity> nearbyCart(Minecraft client) {
        return client.level.getEntities((Entity) null, client.player.getBoundingBox().inflate(8)).stream()
                .filter(ContainerEntity.class::isInstance)
                .findFirst();
    }

    private static Optional<Entity> nearbyVillager(Minecraft client) {
        return client.level.getEntities((Entity) null, client.player.getBoundingBox().inflate(8)).stream()
                .filter(entity -> entity.getType() == EntityTypes.VILLAGER)
                .findFirst();
    }

    private static boolean isLookingAt(Minecraft client, UUID uuid) {
        return client.hitResult instanceof EntityHitResult entityHit
                && entityHit.getType() == HitResult.Type.ENTITY
                && entityHit.getEntity().getUUID().equals(uuid);
    }

    private static boolean isLookingAtDonkey(Minecraft client) {
        return client.hitResult instanceof EntityHitResult entityHit
                && entityHit.getType() == HitResult.Type.ENTITY
                && entityHit.getEntity() instanceof AbstractChestedHorse;
    }

    private static boolean isLookingAtVillager(Minecraft client) {
        return client.hitResult instanceof EntityHitResult entityHit
                && entityHit.getType() == HitResult.Type.ENTITY
                && entityHit.getEntity().getType() == EntityTypes.VILLAGER;
    }
}
