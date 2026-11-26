// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import com.mojang.datafixers.util.Pair;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundAddExperienceOrbPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundMoveMinecartPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSetCameraPacket;
import net.minecraft.network.protocol.game.ClientboundSetChunkCacheRadiusPacket;
import net.minecraft.network.protocol.game.ClientboundSetCursorItemPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityLinkPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.network.protocol.game.ClientboundTakeItemEntityPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityEvent;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.entity.vehicle.NewMinecartBehavior;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import world.thearchive.wdl.adapter.impl.DespawningMobs;
import world.thearchive.wdl.adapter.impl.EntityKinds;
import world.thearchive.wdl.adapter.impl.GameReads;
import world.thearchive.wdl.adapter.impl.HopperGeometry;
import world.thearchive.wdl.adapter.impl.HopperLookupImpl;
import world.thearchive.wdl.adapter.impl.ItemKeys;
import world.thearchive.wdl.adapter.impl.MobDataIds;
import world.thearchive.wdl.core.EntityBudget;
import world.thearchive.wdl.core.EntityStreamEvent;
import world.thearchive.wdl.core.HopperLookup;
import world.thearchive.wdl.core.HopperRule;
import world.thearchive.wdl.core.PlayerEntityIds;
import world.thearchive.wdl.core.SendRangeEstimator;
import world.thearchive.wdl.core.SendRangeSampler;

/**
 * {@code Respawn} and {@code Login} are the two inbound packets that announce the world the stream has moved to, so
 * both are routed to the accumulator's dimension marker and to the sampler, whose id book the rebuilt level invalidates
 * either way. Reading the client's live level here instead would be wrong by a tick: the tee sees the packet on the
 * Netty thread before the main thread applies it, so the entity spawns that follow it on the wire would be stamped with
 * the world the player has left.
 */
final class EntityPacketCapture
        extends
        EntityPacketAccumulator<Packet<?>, SynchedEntityData.DataValue<?>, EquipmentEntry> {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static final HopperRule HOPPER_RULE = new HopperRule(HopperGeometry.AREA);

    private static volatile @Nullable EntityPacketCapture active;

    private static final View NO_VIEW = new View("", 0.0, 0.0, 0);

    private static final Set<EntityType<?>> DECORATION_TYPES = Set.of(
            EntityType.ITEM_FRAME, EntityType.GLOW_ITEM_FRAME, EntityType.PAINTING, EntityType.ARMOR_STAND);

    /**
     * The player-mountables: a riding player raises their broadcast range to the player's own (vanilla's tracked range
     * takes the max over indirect passengers), and outside a bundle passenger state is not visible at spawn time, so a
     * boosted sample would over-claim the range. The Display types, where the version has them: category-configured
     * servers commonly track their display category farther than the decorations' categories (a plugin hologram near
     * the player would over-claim teal). Interaction, where the version has it, is range 10, non-mountable, and absent
     * from vanilla worlds; its real-world use is plugin frameworks that teleport interaction and display pairs to
     * follow players, the hazard profile that excluded the Displays.
     */
    private static final Set<EntityType<?>> RANGE_SAMPLING_EXCLUSIONS = Set.of(
            EntityType.OAK_BOAT, EntityType.SPRUCE_BOAT, EntityType.BIRCH_BOAT, EntityType.JUNGLE_BOAT,
            EntityType.ACACIA_BOAT, EntityType.DARK_OAK_BOAT, EntityType.MANGROVE_BOAT, EntityType.CHERRY_BOAT,
            EntityType.PALE_OAK_BOAT, EntityType.BAMBOO_RAFT,
            EntityType.OAK_CHEST_BOAT, EntityType.SPRUCE_CHEST_BOAT, EntityType.BIRCH_CHEST_BOAT,
            EntityType.JUNGLE_CHEST_BOAT, EntityType.ACACIA_CHEST_BOAT, EntityType.DARK_OAK_CHEST_BOAT,
            EntityType.MANGROVE_CHEST_BOAT, EntityType.CHERRY_CHEST_BOAT, EntityType.PALE_OAK_CHEST_BOAT,
            EntityType.BAMBOO_CHEST_RAFT,
            EntityType.HORSE, EntityType.DONKEY, EntityType.SKELETON_HORSE, EntityType.ZOMBIE_HORSE,
            EntityType.CAMEL, EntityType.LLAMA, EntityType.TRADER_LLAMA,
            EntityType.PIG, EntityType.STRIDER,
            EntityType.BLOCK_DISPLAY, EntityType.ITEM_DISPLAY, EntityType.TEXT_DISPLAY,
            EntityType.INTERACTION);

    private final Set<String> receivedFrames = ConcurrentHashMap.newKeySet();

    private final boolean dumpReceivedFrames;

    private final SendRangeEstimator sendRange;

    private final SendRangeSampler sampler;

    private final HopperLookup hopperLookup;

    private final boolean cartWaits;

    private volatile View view = NO_VIEW;

    EntityPacketCapture(boolean dumpReceivedFrames, SendRangeEstimator sendRange, SendRangeSampler sampler,
            String dimensionId, EntityBudget budget, PlayerEntityIds players, boolean pickupRules, boolean cartWaits,
            HopperLookup hopperLookup) {
        super(dimensionId, EntityKinds::of, EntityKinds::isItem, EntityKinds::isHopperMinecart, HOPPER_RULE,
                SynchedEntityData.DataValue::value, ItemKeys::value, ItemKeys::emptied,
                EntityPacketCapture::mobFacts, budget, players, pickupRules);
        this.dumpReceivedFrames = dumpReceivedFrames;
        this.sendRange = sendRange;
        this.sampler = sampler;
        this.hopperLookup = hopperLookup;
        this.cartWaits = cartWaits;
    }

    private record View(String dimension, double x, double z, int blocks) {}

    private static int mobFacts(Packet<?> spawn, Map<Integer, SynchedEntityData.DataValue<?>> synced,
            Map<Integer, EquipmentEntry> equipment, Object ids) {
        return DespawningMobs.facts(spawn, id -> {
            SynchedEntityData.DataValue<?> value = synced.get(id);
            return value != null ? value.value() : null;
        }, slot -> {
            EquipmentEntry entry = equipment.get(slot.ordinal());
            return entry != null ? entry.stack() : ItemStack.EMPTY;
        }, (MobDataIds) ids);
    }

    SendRangeSampler sampler() {
        return sampler;
    }

    static void activate(EntityPacketCapture capture) {
        active = capture;
    }

    static void deactivate(EntityPacketCapture capture) {
        if (active == capture) {
            active = null;
        }
    }

    public static @Nullable EntityPacketCapture active() {
        return active;
    }

    public void accept(Packet<?> packet, IntSet bundleNamedIds) {
        if (packet instanceof ClientboundAddEntityPacket add) {
            onAdd(add, bundleNamedIds);
        } else if (packet instanceof ClientboundAddExperienceOrbPacket orb) {
            onAddExperienceOrb(orb);
        } else if (packet instanceof ClientboundRemoveEntitiesPacket remove) {
            onRemove(remove);
        } else if (packet instanceof ClientboundPlayerPositionPacket) {
            sampler.onAnomalyPacket();
        } else if (packet instanceof ClientboundRespawnPacket respawn) {
            enterDimension(HopperLookupImpl.dimensionId(respawn.commonPlayerSpawnInfo().dimension()));
            noteRespawn();
            sampler.onRespawn();
        } else if (packet instanceof ClientboundLoginPacket login) {
            enterDimension(HopperLookupImpl.dimensionId(login.commonPlayerSpawnInfo().dimension()));
            noteLogin(login.playerId());
            sampler.onRespawn();
        } else if (packet instanceof ClientboundSetCameraPacket) {
            sampler.onSetCamera();
        } else if (packet instanceof ClientboundSetEntityDataPacket synced) {
            onSetData(synced);
        } else if (packet instanceof ClientboundSetEquipmentPacket equip) {
            onSetEquipment(equip);
        } else if (packet instanceof ClientboundSetPassengersPacket passengers) {
            onSetPassengers(passengers);
        } else if (packet instanceof ClientboundSetEntityLinkPacket link) {
            onSetLink(link);
        } else if (packet instanceof ClientboundTeleportEntityPacket teleport) {
            onTeleport(teleport);
        } else if (packet instanceof ClientboundEntityPositionSyncPacket sync) {
            onPositionSync(sync);
        } else if (packet instanceof ClientboundMoveMinecartPacket minecart) {
            onMinecartMove(minecart);
        } else if (packet instanceof ClientboundTakeItemEntityPacket take) {
            noteTake(take.getItemId(), take.getPlayerId(), take.getAmount());
        } else if (packet instanceof ClientboundSetTimePacket time) {
            noteGameTime(time.gameTime());
        } else if (packet instanceof ClientboundGameEventPacket event) {
            if (event.getEvent() == ClientboundGameEventPacket.WIN_GAME) {
                noteRestart();
            }
        } else if (packet instanceof ClientboundSetChunkCacheRadiusPacket) {
            noteRestart();
        }
    }

    public void noteAdjacency(Packet<?> packet) {
        if (!(packet instanceof ClientboundTakeItemEntityPacket || packet instanceof ClientboundRemoveEntitiesPacket
                || packet instanceof ClientboundContainerSetSlotPacket
                || packet instanceof ClientboundContainerSetContentPacket
                || packet instanceof ClientboundSetCursorItemPacket)) {
            noteOtherPacket();
        }
    }

    public void onServerCount(ClientboundSetEntityDataPacket packet, int itemDataId) {
        for (SynchedEntityData.DataValue<?> value : packet.packedItems()) {
            if (value.id() == itemDataId && value.value() instanceof ItemStack stack) {
                recordServerCount(packet.id(), stack.getCount(), ItemKeys.of(stack), itemDataId);
            }
        }
    }

    private void onAdd(ClientboundAddEntityPacket add, IntSet bundleNamedIds) {
        observeSendRange(add, bundleNamedIds);
        if (add.getType() == EntityType.PLAYER) {
            notePlayerSpawn(add.getId());
            return; // the client builds a RemotePlayer for PLAYER, and players are not saved as entities
        }
        EntityPos pos = new EntityPos(add.getX(), add.getY(), add.getZ(), add.getYRot(), add.getXRot());
        spawn(add.getId(), add.getUUID(), chunkKey(add.getX(), add.getZ()), pos, add);
        if (dumpReceivedFrames
                && (add.getType() == EntityType.ITEM_FRAME || add.getType() == EntityType.GLOW_ITEM_FRAME)) {
            receivedFrames.add(Mth.floor(add.getX()) + " " + Mth.floor(add.getY()) + " " + Mth.floor(add.getZ())
                    + " " + add.getData());
        }
    }

    private void onAddExperienceOrb(ClientboundAddExperienceOrbPacket orb) {
        EntityPos pos = new EntityPos(orb.getX(), orb.getY(), orb.getZ(), 0.0F, 0.0F);
        spawn(orb.getId(), syntheticUuid(orb.getId()), chunkKey(orb.getX(), orb.getZ()), pos, orb);
    }

    /**
     * Looks up a live entity by the UUID its record carries: an orb's is made from its entity id, since the client
     * gives its own orb another.
     */
    boolean isDropped(Entity entity) {
        return dropped().contains(entity instanceof ExperienceOrb ? syntheticUuid(entity.getId()) : entity.getUUID());
    }

    private static UUID syntheticUuid(int id) {
        return new UUID(0L, id & 0xFFFFFFFFL);
    }

    static @Nullable Entity createSpawnEntity(Packet<?> spawn, Level level) {
        if (spawn instanceof ClientboundAddEntityPacket add) {
            Entity entity = add.getType().create(level, EntitySpawnReason.LOAD);
            if (entity != null) {
                entity.recreateFromPacket(add);
            }
            return entity;
        }
        if (spawn instanceof ClientboundAddExperienceOrbPacket orb) {
            return new ExperienceOrb(level, orb.getX(), orb.getY(), orb.getZ(), orb.getValue());
        }
        return null;
    }

    static boolean qualifies(EntityType<?> type) {
        return DECORATION_TYPES.contains(type)
                || (type.clientTrackingRange() == 10 && !RANGE_SAMPLING_EXCLUSIONS.contains(type));
    }

    /**
     * The commit rule drops an arrival any same-bundle {@code SetPassengers} names anywhere: a ridden vehicle pairs at
     * its passenger's boosted range, so its arrival distance over-claims. Reads the player and dimension from the
     * client singleton at netty time; the render-distance bound caps what a stale read can commit.
     */
    private void observeSendRange(ClientboundAddEntityPacket add, IntSet bundleNamedIds) {
        if (!qualifies(add.getType())) {
            return;
        }
        int id = add.getId();
        sampler.registerArrival(id, add.getX(), add.getZ());
        if (bundleNamedIds.contains(id)) {
            sampler.markRidden(id);
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        ClientLevel level = minecraft.level;
        if (player == null || level == null) {
            return;
        }
        int distanceBlocks = sampler.arrivalSample(player.getX(), player.getZ(), add.getX(), add.getZ());
        if (distanceBlocks == SendRangeSampler.NO_SAMPLE) {
            return;
        }
        int plausibleMaxBlocks = SendRangeSampler.plausibleMaxBlocks(minecraft.options.getEffectiveRenderDistance());
        if (distanceBlocks > plausibleMaxBlocks) {
            return;
        }
        sendRange.observe(level.dimension().location().toString(), distanceBlocks);
    }

    /**
     * The live passenger-chain check gates SAMPLING AND REGISTRATION both (a pre-start mount is invisible to the packet
     * stream, so a frozen boarding position must never enter the book). The anchor is the position codec base, the
     * packet-visible position, not the lerped render position: a lerped read would bake a permanent offset into the
     * moved-bit compare.
     */
    void primeSeed(Entity entity, double playerX, double playerZ, int plausibleMaxBlocks, String dimensionId) {
        if (!qualifies(entity.getType())) {
            return;
        }
        if (entity.isPassenger() || entity.isVehicle()) {
            return;
        }
        Vec3 base = entity.getPositionCodec().getBase();
        int id = entity.getId();
        sampler.registerSeed(id, base.x, base.z);
        int distanceBlocks = sampler.seedSample(id, playerX, playerZ);
        if (distanceBlocks != SendRangeSampler.NO_SAMPLE && distanceBlocks <= plausibleMaxBlocks) {
            sendRange.observe(dimensionId, distanceBlocks);
        }
    }

    /** The seed task, run on the client thread. */
    void readSeeds() {
        readSeeds(EntityPacketCapture::readCarts, () -> GameReads.mobsInView(Minecraft.getInstance()));
    }

    /**
     * Reads the carts, which {@code cartsRead} adds to the list it is handed, and then the mobs, and publishes both
     * even when a read fails: the carts read so far, and no mob list when the mob read failed.
     */
    void readSeeds(Consumer<List<Seed>> cartsRead, Supplier<List<SeededMob>> mobsRead) {
        List<Seed> seeds = new ArrayList<>();
        List<SeededMob> mobs = null;
        try {
            try {
                cartsRead.accept(seeds);
            } catch (Throwable e) {
                LOGGER.warn("reading the hopper minecarts in view failed (the ones read so far are seeded)", e);
            }
            try {
                mobs = mobsRead.get();
            } catch (Throwable e) {
                LOGGER.warn("reading the mobs in view failed (the stay-put cleanup stays off for this download)", e);
            }
        } finally {
            publishSeeds(seeds, mobs);
        }
    }

    private static void readCarts(List<Seed> seeds) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level != null) {
            String dimension = HopperLookupImpl.dimensionId(level.dimension());
            for (Entity entity : level.entitiesForRendering()) {
                if (EntityKinds.isHopperMinecart(entity) && !entity.isPassenger()) {
                    Vec3 position = seedPosition(entity);
                    seeds.add(new Seed(entity.getId(), dimension, position.x, position.y, position.z));
                }
            }
        }
    }

    private static Vec3 seedPosition(Entity entity) {
        // The minecart experiment's minecart packet sets no position codec base.
        if (entity instanceof AbstractMinecart cart && cart.getBehavior() instanceof NewMinecartBehavior behavior) {
            if (!behavior.lerpSteps.isEmpty()) {
                return behavior.lerpSteps.getLast().position();
            }
            if (!behavior.currentLerpSteps.isEmpty()) {
                return behavior.currentLerpSteps.getLast().position();
            }
            return entity.position();
        }
        return entity.getPositionCodec().getBase();
    }

    public void onEntityEvent(int id, byte eventId) {
        if (eventId == EntityEvent.DEATH) {
            recordEndSignal(id);
        } else if (eventId == EntityEvent.FIREWORKS_EXPLODE) {
            recordBurstSignal(id);
        }
    }

    /**
     * Publishes, from the client thread, the point the removals' view test measures from, with its dimension in the
     * stream's spelling and the view distance in blocks.
     */
    void publishView(String dimension, double x, double z, int viewBlocks) {
        view = new View(dimension, x, z, viewBlocks);
    }

    List<EntityStreamEvent> onRemoval(ClientboundRemoveEntitiesPacket packet, int healthDataId, MobDataIds mobDataIds,
            @Nullable BooleanSupplier accepting) {
        View published = view;
        int viewBlocks = cartWaits && published.dimension().equals(streamDimension()) ? published.blocks() : 0;
        IntList ids = packet.getEntityIds();
        List<EntityStreamEvent> events = new ArrayList<>(ids.size());
        try {
            for (int i = 0; i < ids.size(); i++) {
                int id = ids.getInt(i);
                try {
                    SynchedEntityData.DataValue<?> synced = syncedValue(id, healthDataId);
                    float health = synced != null && synced.value() instanceof Float value
                            ? value
                            : EntityStreamEvent.HEALTH_UNKNOWN;
                    EntityStreamEvent event = noteRemoved(id, health, accepting, published.x(), published.z(),
                            viewBlocks, mobDataIds);
                    if (event != null) {
                        events.add(event);
                    }
                } catch (Throwable e) {
                    LOGGER.warn("connection tee: noting entity {} of a removal for the removal rules failed "
                            + "(the packet's other entities are still noted)", id, e);
                }
            }
        } finally {
            noteCartsRemoved(ids);
        }
        return events;
    }

    HopperRule hopperRule() {
        return HOPPER_RULE;
    }

    HopperLookup hopperLookup() {
        return hopperLookup;
    }

    private void onRemove(ClientboundRemoveEntitiesPacket packet) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        ClientLevel level = minecraft.level;
        if (player == null || level == null) {
            return;
        }
        int plausibleMaxBlocks = SendRangeSampler.plausibleMaxBlocks(minecraft.options.getEffectiveRenderDistance());
        String dimensionId = level.dimension().location().toString();
        IntList ids = packet.getEntityIds();
        for (int i = 0; i < ids.size(); i++) {
            int distanceBlocks = sampler.removalSample(ids.getInt(i), player.getX(), player.getZ());
            if (distanceBlocks != SendRangeSampler.NO_SAMPLE && distanceBlocks <= plausibleMaxBlocks) {
                sendRange.observe(dimensionId, distanceBlocks);
            }
        }
    }

    public Set<String> receivedFrames() {
        return receivedFrames;
    }

    private void onSetData(ClientboundSetEntityDataPacket packet) {
        if (tracks(packet.id())) {
            for (SynchedEntityData.DataValue<?> value : packet.packedItems()) {
                recordData(packet.id(), value.id(), value);
            }
        }
    }

    private void onSetEquipment(ClientboundSetEquipmentPacket packet) {
        if (tracks(packet.getEntity())) {
            for (Pair<EquipmentSlot, ItemStack> slot : packet.getSlots()) {
                recordEquipment(packet.getEntity(), slot.getFirst().ordinal(),
                        new EquipmentEntry(slot.getFirst(), slot.getSecond()));
            }
        }
    }

    private void onSetPassengers(ClientboundSetPassengersPacket packet) {
        // The ridden bit is fed unconditionally: the existing gate below tracks only packet-spawned
        // vehicles, and a seeded vehicle would otherwise dodge the mark.
        sampler.markRidden(packet.getVehicle());
        for (int passenger : packet.getPassengers()) {
            sampler.markRidden(passenger);
        }
        if (tracks(packet.getVehicle())) {
            recordPassengers(packet.getVehicle(), packet.getPassengers());
        }
        notePassengers(packet.getVehicle(), packet.getPassengers());
    }

    private void onSetLink(ClientboundSetEntityLinkPacket packet) {
        if (tracks(packet.getSourceId())) {
            recordLeash(packet.getSourceId(), packet.getDestId());
        }
    }

    private void onTeleport(ClientboundTeleportEntityPacket packet) {
        if (packet.relatives().isEmpty()) {
            Vec3 position = packet.change().position();
            sampler.markMovedAbsolute(packet.id(), position.x, position.z);
        } else {
            sampler.markMovedRelativeTeleport(packet.id());
        }
        EntityPos current = positionOf(packet.id());
        if (current != null) {
            PositionMoveRotation base = new PositionMoveRotation(
                    new Vec3(current.x(), current.y(), current.z()), Vec3.ZERO, current.yRot(), current.xRot());
            applyAbsolute(packet.id(), PositionMoveRotation.calculateAbsolute(base, packet.change(),
                    packet.relatives()));
        } else {
            PositionMoveRotation change = packet.change();
            Set<Relative> relatives = packet.relatives();
            moveSeed(packet.id(), position -> {
                Vec3 start = new Vec3(position[0], position[1], position[2]);
                PositionMoveRotation base = new PositionMoveRotation(start, Vec3.ZERO, 0f, 0f);
                return path(PositionMoveRotation.calculateAbsolute(base, change, relatives).position());
            });
        }
    }

    private void onPositionSync(ClientboundEntityPositionSyncPacket packet) {
        Vec3 position = packet.values().position();
        sampler.markMovedAbsolute(packet.id(), position.x, position.z);
        if (positionOf(packet.id()) != null) {
            applyAbsolute(packet.id(), packet.values());
        } else {
            moveSeed(packet.id(), seed -> path(position));
        }
    }

    private void onMinecartMove(ClientboundMoveMinecartPacket packet) {
        List<NewMinecartBehavior.MinecartStep> steps = packet.lerpSteps();
        if (steps.isEmpty()) {
            return;
        }
        double[] path = new double[steps.size() * 3];
        for (int i = 0; i < steps.size(); i++) {
            Vec3 position = steps.get(i).position();
            path[i * 3] = position.x;
            path[i * 3 + 1] = position.y;
            path[i * 3 + 2] = position.z;
        }
        int id = packet.entityId();
        if (positionOf(id) != null) {
            NewMinecartBehavior.MinecartStep last = steps.getLast();
            Vec3 end = last.position();
            reposition(id, chunkKey(end.x, end.z), new EntityPos(end.x, end.y, end.z, last.yRot(), last.xRot()), path);
        } else {
            moveSeed(id, seed -> path);
        }
    }

    public void onMove(int id, ClientboundMoveEntityPacket move) {
        sampler.markMovedRelative(id, move.hasPosition()
                && (move.getXa() != 0 || move.getYa() != 0 || move.getZa() != 0));
        EntityPos current = positionOf(id);
        if (current == null) {
            if (move.hasPosition()) {
                short xa = move.getXa();
                short ya = move.getYa();
                short za = move.getZa();
                moveSeed(id, position -> new double[] {
                        decodeAxis(position[0], xa), decodeAxis(position[1], ya), decodeAxis(position[2], za) });
            }
            return;
        }
        float yRot = move.hasRotation() ? move.getyRot() : current.yRot();
        float xRot = move.hasRotation() ? move.getxRot() : current.xRot();
        if (!move.hasPosition()) {
            recordRotation(id, yRot, xRot);
            return;
        }
        double x = decodeAxis(current.x(), move.getXa());
        double y = decodeAxis(current.y(), move.getYa());
        double z = decodeAxis(current.z(), move.getZa());
        reposition(id, chunkKey(x, z), new EntityPos(x, y, z, yRot, xRot));
    }

    private void applyAbsolute(int id, PositionMoveRotation values) {
        Vec3 position = values.position();
        reposition(id, chunkKey(position.x, position.z),
                new EntityPos(position.x, position.y, position.z, values.yRot(), values.xRot()));
    }

    private static double[] path(Vec3 position) {
        return new double[] { position.x, position.y, position.z };
    }

    private static long chunkKey(double x, double z) {
        return ChunkPos.asLong(Mth.floor(x) >> 4, Mth.floor(z) >> 4);
    }

    private static double decodeAxis(double base, short delta) {
        return delta == 0 ? base : (Math.round(base * 4096.0) + delta) / 4096.0;
    }
}
