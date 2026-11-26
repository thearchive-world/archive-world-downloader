// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import com.google.common.collect.ImmutableSet;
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
import net.minecraft.client.multiplayer.MultiPlayerLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundAddExperienceOrbPacket;
import net.minecraft.network.protocol.game.ClientboundAddMobPacket;
import net.minecraft.network.protocol.game.ClientboundAddPaintingPacket;
import net.minecraft.network.protocol.game.ClientboundAddPlayerPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSetCameraPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityLinkPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquippedItemPacket;
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.network.protocol.game.ClientboundTakeItemEntityPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.decoration.LeashFenceKnotEntity;
import net.minecraft.world.entity.decoration.Painting;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.phys.Vec3;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jspecify.annotations.Nullable;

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
        EntityPacketAccumulator<Packet<?>, SynchedEntityData.DataItem<?>, EquipmentEntry> {
    private static final Logger LOGGER = LogManager.getLogger(EntityPacketCapture.class);

    private static final HopperRule HOPPER_RULE = new HopperRule(HopperGeometry.AREA);

    private static volatile @Nullable EntityPacketCapture active;

    private static final View NO_VIEW = new View("", 0.0, 0.0, 0);

    private static final Set<EntityType<?>> DECORATION_TYPES = ImmutableSet.of(
            EntityType.ITEM_FRAME, EntityType.PAINTING, EntityType.ARMOR_STAND);

    private static final int SPAWN_OBJECT_MINECART = 10;
    private static final int SPAWN_OBJECT_ITEM_FRAME = 71;
    private static final int SPAWN_OBJECT_LEASH_KNOT = 77;

    private static final byte DEATH_EVENT = 3;

    private static final byte FIREWORKS_EXPLODE_EVENT = 17;

    private static final int WIN_GAME_EVENT = 4;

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
        super(dimensionId, EntityKinds::of, EntityKinds::isItem, EntityKinds::isHopperMinecart,
                EntityKinds::cartSpeedSquared, HOPPER_RULE, SynchedEntityData.DataItem::getValue, ItemKeys::value,
                ItemKeys::emptied, EntityPacketCapture::mobFacts, budget, players, pickupRules);
        this.dumpReceivedFrames = dumpReceivedFrames;
        this.sendRange = sendRange;
        this.sampler = sampler;
        this.hopperLookup = hopperLookup;
        this.cartWaits = cartWaits;
    }

    private static final class View {
        private final String dimension;
        private final double x;
        private final double z;
        private final int blocks;

        private View(String dimension, double x, double z, int blocks) {
            this.dimension = dimension;
            this.x = x;
            this.z = z;
            this.blocks = blocks;
        }
    }

    private static int mobFacts(Packet<?> spawn, Map<Integer, SynchedEntityData.DataItem<?>> synced,
            Map<Integer, EquipmentEntry> equipment, Object ids) {
        return DespawningMobs.facts(spawn, id -> {
            SynchedEntityData.DataItem<?> value = synced.get(id);
            return value != null ? value.getValue() : null;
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
        if (packet instanceof ClientboundAddEntityPacket) {
            ClientboundAddEntityPacket add = (ClientboundAddEntityPacket) packet;
            onAdd(add, bundleNamedIds);
        } else if (packet instanceof ClientboundAddMobPacket) {
            ClientboundAddMobPacket mob = (ClientboundAddMobPacket) packet;
            onAddMob(mob);
        } else if (packet instanceof ClientboundAddPaintingPacket) {
            ClientboundAddPaintingPacket painting = (ClientboundAddPaintingPacket) packet;
            onAddPainting(painting);
        } else if (packet instanceof ClientboundAddExperienceOrbPacket) {
            ClientboundAddExperienceOrbPacket orb = (ClientboundAddExperienceOrbPacket) packet;
            onAddExperienceOrb(orb);
        } else if (packet instanceof ClientboundAddPlayerPacket) {
            ClientboundAddPlayerPacket player = (ClientboundAddPlayerPacket) packet;
            notePlayerSpawn(player.getEntityId());
        } else if (packet instanceof ClientboundRemoveEntitiesPacket) {
            ClientboundRemoveEntitiesPacket remove = (ClientboundRemoveEntitiesPacket) packet;
            onRemove(remove);
        } else if (packet instanceof ClientboundPlayerPositionPacket) {
            sampler.onAnomalyPacket();
        } else if (packet instanceof ClientboundRespawnPacket) {
            ClientboundRespawnPacket respawn = (ClientboundRespawnPacket) packet;
            enterDimension(HopperLookupImpl.dimensionId(respawn.getDimension()));
            noteRespawn();
            sampler.onRespawn();
        } else if (packet instanceof ClientboundLoginPacket) {
            ClientboundLoginPacket login = (ClientboundLoginPacket) packet;
            enterDimension(HopperLookupImpl.dimensionId(login.getDimension()));
            noteLogin(login.getPlayerId());
            sampler.onRespawn();
        } else if (packet instanceof ClientboundSetCameraPacket) {
            sampler.onSetCamera();
        } else if (packet instanceof ClientboundSetEntityDataPacket) {
            ClientboundSetEntityDataPacket synced = (ClientboundSetEntityDataPacket) packet;
            onSetData(synced);
        } else if (packet instanceof ClientboundSetEquippedItemPacket) {
            ClientboundSetEquippedItemPacket equip = (ClientboundSetEquippedItemPacket) packet;
            onSetEquipment(equip);
        } else if (packet instanceof ClientboundSetPassengersPacket) {
            ClientboundSetPassengersPacket passengers = (ClientboundSetPassengersPacket) packet;
            onSetPassengers(passengers);
        } else if (packet instanceof ClientboundSetEntityLinkPacket) {
            ClientboundSetEntityLinkPacket link = (ClientboundSetEntityLinkPacket) packet;
            onSetLink(link);
        } else if (packet instanceof ClientboundTeleportEntityPacket) {
            ClientboundTeleportEntityPacket teleport = (ClientboundTeleportEntityPacket) packet;
            onTeleport(teleport);
        } else if (packet instanceof ClientboundTakeItemEntityPacket) {
            ClientboundTakeItemEntityPacket take = (ClientboundTakeItemEntityPacket) packet;
            noteTake(take.getItemId(), take.getPlayerId(), take.getAmount());
        } else if (packet instanceof ClientboundSetTimePacket) {
            ClientboundSetTimePacket time = (ClientboundSetTimePacket) packet;
            noteGameTime(time.getGameTime());
        } else if (packet instanceof ClientboundGameEventPacket) {
            ClientboundGameEventPacket event = (ClientboundGameEventPacket) packet;
            if (event.getEvent() == WIN_GAME_EVENT) {
                noteRestart();
            }
        }
    }

    public void noteAdjacency(Packet<?> packet) {
        if (!(packet instanceof ClientboundTakeItemEntityPacket || packet instanceof ClientboundRemoveEntitiesPacket
                || packet instanceof ClientboundContainerSetSlotPacket
                || packet instanceof ClientboundContainerSetContentPacket)) {
            noteOtherPacket();
        }
    }

    public void onServerCount(ClientboundSetEntityDataPacket packet, int itemDataId) {
        List<SynchedEntityData.DataItem<?>> items = packet.getUnpackedData();
        if (items != null) {
            for (SynchedEntityData.DataItem<?> value : items) {
                if (value.getAccessor().getId() == itemDataId && value.getValue() instanceof ItemStack) {
                    ItemStack stack = (ItemStack) value.getValue();
                    recordServerCount(packet.getId(), stack.getCount(), ItemKeys.of(stack), itemDataId);
                }
            }
        }
    }

    private void onAdd(ClientboundAddEntityPacket add, IntSet bundleNamedIds) {
        observeSendRange(add, bundleNamedIds);
        EntityPos pos = new EntityPos(add.getX(), add.getY(), add.getZ(),
                decodeAngle((byte) add.getyRot()), decodeAngle((byte) add.getxRot()));
        spawn(add.getId(), add.getUUID(), chunkKey(add.getX(), add.getZ()), pos, add);
        if (dumpReceivedFrames
                && add.method_7626() == SPAWN_OBJECT_ITEM_FRAME) {
            receivedFrames.add(Mth.floor(add.getX()) + " " + Mth.floor(add.getY()) + " " + Mth.floor(add.getZ())
                    + " " + add.getData());
        }
    }

    private void onAddMob(ClientboundAddMobPacket mob) {
        EntityPos pos = new EntityPos(mob.getX(), mob.getY(), mob.getZ(),
                decodeAngle(mob.getyRot()), decodeAngle(mob.getxRot()));
        spawn(mob.getId(), mob.getUUID(), chunkKey(mob.getX(), mob.getZ()), pos, mob);
        List<SynchedEntityData.DataItem<?>> items = mob.getUnpackedData();
        if (items != null) {
            for (SynchedEntityData.DataItem<?> value : items) {
                recordData(mob.getId(), value.getAccessor().getId(), value);
            }
        }
    }

    private void onAddPainting(ClientboundAddPaintingPacket painting) {
        BlockPos block = painting.getPos();
        EntityPos pos = new EntityPos(block.getX(), block.getY(), block.getZ(), 0.0F, 0.0F);
        spawn(painting.getId(), painting.getUUID(), chunkKey(block.getX(), block.getZ()), pos, painting);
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

    static boolean qualifies(EntityType<?> type) {
        return DECORATION_TYPES.contains(type);
    }

    /**
     * Reads the player and dimension from the client singleton at netty time; the render-distance bound caps what a
     * stale read can commit.
     */
    private void observeSendRange(ClientboundAddEntityPacket add, IntSet bundleNamedIds) {
        EntityType<?> type = objectEntityType(add.method_7626());
        if (type == null || !qualifies(type)) {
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
        MultiPlayerLevel level = minecraft.level;
        if (player == null || level == null) {
            return;
        }
        int distanceBlocks = sampler.arrivalSample(player.x, player.z, add.getX(), add.getZ());
        if (distanceBlocks == SendRangeSampler.NO_SAMPLE) {
            return;
        }
        int plausibleMaxBlocks = SendRangeSampler.plausibleMaxBlocks(minecraft.options.renderDistance);
        if (distanceBlocks > plausibleMaxBlocks) {
            return;
        }
        sendRange.observe(DimensionType.getName(level.getDimension().getType()).toString(), distanceBlocks);
    }

    /**
     * The live passenger-chain check gates SAMPLING AND REGISTRATION both (a pre-start mount is invisible to the packet
     * stream, so a frozen boarding position must never enter the book).
     */
    void primeSeed(Entity entity, double playerX, double playerZ, int plausibleMaxBlocks, String dimensionId) {
        if (!qualifies(entity.getType())) {
            return;
        }
        if (entity.isPassenger() || entity.isVehicle()) {
            return;
        }
        Vec3 base = new Vec3(entity.x, entity.y, entity.z);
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
        MultiPlayerLevel level = Minecraft.getInstance().level;
        if (level != null) {
            String dimension = HopperLookupImpl.dimensionId(level.getDimension().getType());
            for (Entity entity : level.field_4541) {
                if (EntityKinds.isHopperMinecart(entity) && entity.isAlive() && !entity.isPassenger()) {
                    seeds.add(seedOf(entity, dimension));
                }
            }
        }
    }

    static Seed seedOf(Entity cart, String dimension) {
        return new Seed(cart.getId(), dimension, cart.xp / 4096.0, cart.yp / 4096.0, cart.zp / 4096.0,
                rolling(EntityKinds.cartSpeedSquared(cart)));
    }

    public void onEntityEvent(int id, byte eventId) {
        if (eventId == DEATH_EVENT) {
            recordEndSignal(id);
        } else if (eventId == FIREWORKS_EXPLODE_EVENT) {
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
        int viewBlocks = cartWaits && published.dimension.equals(streamDimension()) ? published.blocks : 0;
        int[] ids = packet.getEntityIds();
        List<EntityStreamEvent> events = new ArrayList<>(ids.length);
        try {
            for (int i = 0; i < ids.length; i++) {
                int id = ids[i];
                try {
                    SynchedEntityData.DataItem<?> synced = syncedValue(id, healthDataId);
                    Object value = synced == null ? null : synced.getValue();
                    float health = value instanceof Float ? (Float) value : EntityStreamEvent.HEALTH_UNKNOWN;
                    EntityStreamEvent event = noteRemoved(id, health, accepting, published.x, published.z,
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
        MultiPlayerLevel level = minecraft.level;
        if (player == null || level == null) {
            return;
        }
        int plausibleMaxBlocks = SendRangeSampler.plausibleMaxBlocks(minecraft.options.renderDistance);
        String dimensionId = DimensionType.getName(level.getDimension().getType()).toString();
        int[] ids = packet.getEntityIds();
        for (int i = 0; i < ids.length; i++) {
            int distanceBlocks = sampler.removalSample(ids[i], player.x, player.z);
            if (distanceBlocks != SendRangeSampler.NO_SAMPLE && distanceBlocks <= plausibleMaxBlocks) {
                sendRange.observe(dimensionId, distanceBlocks);
            }
        }
    }

    public Set<String> receivedFrames() {
        return receivedFrames;
    }

    private void onSetData(ClientboundSetEntityDataPacket packet) {
        if (tracks(packet.getId())) {
            List<SynchedEntityData.DataItem<?>> items = packet.getUnpackedData();
            if (items != null) {
                for (SynchedEntityData.DataItem<?> value : items) {
                    recordData(packet.getId(), value.getAccessor().getId(), value);
                }
            }
        }
    }

    private void onSetEquipment(ClientboundSetEquippedItemPacket packet) {
        if (tracks(packet.getEntity())) {
            EquipmentSlot slot = packet.getSlot();
            recordEquipment(packet.getEntity(), slot.ordinal(), new EquipmentEntry(slot, packet.getItem()));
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
            int holder = packet.getDestId();
            recordLeash(packet.getSourceId(), holder == -1 ? 0 : holder);
        }
    }

    private void onTeleport(ClientboundTeleportEntityPacket packet) {
        int id = packet.getId();
        double x = packet.getX();
        double y = packet.getY();
        double z = packet.getZ();
        sampler.markMovedAbsolute(id, x, z);
        EntityPos current = positionOf(id);
        if (current != null) {
            fullPosition(id, chunkKey(x, z),
                    new EntityPos(x, y, z, decodeAngle(packet.getyRot()), decodeAngle(packet.getxRot())));
        } else {
            teleportSeed(id, x, y, z);
        }
    }

    public void onMove(int id, short xa, short ya, short za, ClientboundMoveEntityPacket move) {
        // The Pos and PosRot position-bearing subclasses are intermediary-named at this band (class_2028 is Pos,
        // class_2029 is PosRot); a plain relative move (class_2030, Rot only) carries no position.
        boolean hasPosition = move instanceof ClientboundMoveEntityPacket.class_2028
                || move instanceof ClientboundMoveEntityPacket.class_2029;
        sampler.markMovedRelative(id, hasPosition && (xa != 0 || ya != 0 || za != 0));
        EntityPos current = positionOf(id);
        if (current == null) {
            if (hasPosition) {
                moveSeed(id, position -> new double[] {
                        decodeAxis(position[0], xa), decodeAxis(position[1], ya), decodeAxis(position[2], za) });
            }
            return;
        }
        float yRot = move.hasRotation() ? decodeAngle(move.getyRot()) : current.yRot();
        float xRot = move.hasRotation() ? decodeAngle(move.getxRot()) : current.xRot();
        if (!hasPosition) {
            recordRotation(id, yRot, xRot);
            return;
        }
        double x = decodeAxis(current.x(), xa);
        double y = decodeAxis(current.y(), ya);
        double z = decodeAxis(current.z(), za);
        reposition(id, chunkKey(x, z), new EntityPos(x, y, z, yRot, xRot));
    }

    private static long chunkKey(double x, double z) {
        return ChunkPos.asLong(Mth.floor(x) >> 4, Mth.floor(z) >> 4);
    }

    private static double decodeAxis(double base, short delta) {
        return delta == 0 ? base : (Math.floor(base * 4096.0) + delta) / 4096.0;
    }

    private static float decodeAngle(byte packed) {
        return packed * 360 / 256.0F;
    }

    /**
     * The minecart id defers its subtype to the packet data, so {@link #createSpawnObject} resolves the real subtype
     * when it reconstructs.
     */
    static @Nullable EntityType<?> objectEntityType(int spawnObjectType) {
        switch (spawnObjectType) {
            case 1:
                return EntityType.BOAT;
            case 2:
                return EntityType.ITEM;
            case 3:
                return EntityType.AREA_EFFECT_CLOUD;
            case SPAWN_OBJECT_MINECART:
                return EntityType.MINECART;
            case 50:
                return EntityType.TNT;
            case 51:
                return EntityType.END_CRYSTAL;
            case 60:
                return EntityType.ARROW;
            case 61:
                return EntityType.SNOWBALL;
            case 62:
                return EntityType.EGG;
            case 63:
                return EntityType.FIREBALL;
            case 64:
                return EntityType.SMALL_FIREBALL;
            case 65:
                return EntityType.ENDER_PEARL;
            case 66:
                return EntityType.WITHER_SKULL;
            case 67:
                return EntityType.SHULKER_BULLET;
            case 68:
                return EntityType.LLAMA_SPIT;
            case 70:
                return EntityType.FALLING_BLOCK;
            case SPAWN_OBJECT_ITEM_FRAME:
                return EntityType.ITEM_FRAME;
            case 72:
                return EntityType.EYE_OF_ENDER;
            case 73:
                return EntityType.POTION;
            case 75:
                return EntityType.EXPERIENCE_BOTTLE;
            case 76:
                return EntityType.FIREWORK_ROCKET;
            case 77:
                return EntityType.LEASH_KNOT;
            case 78:
                return EntityType.ARMOR_STAND;
            case 79:
                return EntityType.EVOKER_FANGS;
            case 90:
                return EntityType.FISHING_BOBBER;
            case 91:
                return EntityType.SPECTRAL_ARROW;
            case 93:
                return EntityType.DRAGON_FIREBALL;
            case 94:
                return EntityType.TRIDENT;
            default:
                return null;
        }
    }

    /**
     * The item frame is a hanging entity built through its positioned constructor, which sets the facing its save reads
     * (a bare create leaves it null and there is no {@code recreateFromPacket} at this band, so {@code Entity.save}
     * would throw).
     */
    static @Nullable Entity createSpawnObject(ClientboundAddEntityPacket add, Level level) {
        int spawnObjectType = add.method_7626();
        double x = add.getX();
        double y = add.getY();
        double z = add.getZ();
        if (spawnObjectType == SPAWN_OBJECT_MINECART) {
            return AbstractMinecart.createMinecart(level, x, y, z,
                    AbstractMinecart.Type.method_11173(add.getData()));
        }
        if (spawnObjectType == SPAWN_OBJECT_ITEM_FRAME) {
            return new ItemFrame(level, new BlockPos(x, y, z), Direction.from3DDataValue(add.getData()));
        }
        if (spawnObjectType == SPAWN_OBJECT_LEASH_KNOT) {
            return new LeashFenceKnotEntity(level, new BlockPos(Mth.floor(x), Mth.floor(y), Mth.floor(z)));
        }
        EntityType<?> type = objectEntityType(spawnObjectType);
        return type == null ? null : type.create(level);
    }

    static @Nullable Entity createSpawnEntity(Packet<?> spawn, Level level) {
        if (spawn instanceof ClientboundAddEntityPacket) {
            return createSpawnObject((ClientboundAddEntityPacket) spawn, level);
        }
        if (spawn instanceof ClientboundAddMobPacket) {
            return EntityType.create(((ClientboundAddMobPacket) spawn).getType(), level);
        }
        if (spawn instanceof ClientboundAddPaintingPacket) {
            ClientboundAddPaintingPacket painting = (ClientboundAddPaintingPacket) spawn;
            return new Painting(level, painting.getPos(), painting.getDirection(), painting.getMotive());
        }
        if (spawn instanceof ClientboundAddExperienceOrbPacket) {
            ClientboundAddExperienceOrbPacket orb = (ClientboundAddExperienceOrbPacket) spawn;
            return new ExperienceOrb(level, orb.getX(), orb.getY(), orb.getZ(), orb.getValue());
        }
        return null;
    }
}
