// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import com.google.common.base.Optional;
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
import java.util.function.ToIntFunction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLeashKnot;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityArmorStand;
import net.minecraft.entity.item.EntityItemFrame;
import net.minecraft.entity.item.EntityMinecart;
import net.minecraft.entity.item.EntityPainting;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.network.Packet;
import net.minecraft.network.datasync.EntityDataManager;
import net.minecraft.network.play.server.SPacketCamera;
import net.minecraft.network.play.server.SPacketChangeGameState;
import net.minecraft.network.play.server.SPacketCollectItem;
import net.minecraft.network.play.server.SPacketDestroyEntities;
import net.minecraft.network.play.server.SPacketEntity;
import net.minecraft.network.play.server.SPacketEntityAttach;
import net.minecraft.network.play.server.SPacketEntityEquipment;
import net.minecraft.network.play.server.SPacketEntityMetadata;
import net.minecraft.network.play.server.SPacketEntityTeleport;
import net.minecraft.network.play.server.SPacketJoinGame;
import net.minecraft.network.play.server.SPacketPlayerPosLook;
import net.minecraft.network.play.server.SPacketRespawn;
import net.minecraft.network.play.server.SPacketSetPassengers;
import net.minecraft.network.play.server.SPacketSetSlot;
import net.minecraft.network.play.server.SPacketSpawnExperienceOrb;
import net.minecraft.network.play.server.SPacketSpawnMob;
import net.minecraft.network.play.server.SPacketSpawnObject;
import net.minecraft.network.play.server.SPacketSpawnPainting;
import net.minecraft.network.play.server.SPacketSpawnPlayer;
import net.minecraft.network.play.server.SPacketTimeUpdate;
import net.minecraft.network.play.server.SPacketWindowItems;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.DimensionType;
import net.minecraft.world.World;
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
import world.thearchive.wdl.core.ItemCounts;
import world.thearchive.wdl.core.PlayerEntityIds;
import world.thearchive.wdl.core.SendRangeEstimator;
import world.thearchive.wdl.core.SendRangeSampler;

/**
 * {@code SPacketRespawn} and {@code SPacketJoinGame} are the two inbound packets that announce the world the stream has
 * moved to, so both are routed to the accumulator's dimension marker and to the sampler, whose id book the rebuilt
 * level invalidates either way. Reading the client's live level here instead would be wrong by a tick: the tee sees the
 * packet on the Netty thread before the main thread applies it, so the entity spawns that follow it on the wire would
 * be stamped with the world the player has left.
 */
final class EntityPacketCapture
        extends
        EntityPacketAccumulator<Packet<?>, EntityDataManager.DataEntry<?>, EquipmentEntry> {
    private static final Logger LOGGER = LogManager.getLogger(EntityPacketCapture.class);

    private static final HopperRule HOPPER_RULE = new HopperRule(HopperGeometry.AREA);

    private static volatile @Nullable EntityPacketCapture active;

    private static final View NO_VIEW = new View("", 0.0, 0.0, 0);

    private static final int SPAWN_OBJECT_MINECART = 10;
    private static final int SPAWN_OBJECT_ITEM_FRAME = 71;
    private static final int SPAWN_OBJECT_LEASH_KNOT = 77;
    private static final int SPAWN_OBJECT_ARMOR_STAND = 78;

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
                EntityKinds::cartSpeedSquared, HOPPER_RULE, EntityDataManager.DataEntry::getValue, ItemKeys::value,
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

    private static int mobFacts(Packet<?> spawn, Map<Integer, EntityDataManager.DataEntry<?>> synced,
            Map<Integer, EquipmentEntry> equipment, Object ids) {
        return DespawningMobs.facts(spawn, id -> {
            EntityDataManager.DataEntry<?> value = synced.get(id);
            return value != null ? value.getValue() : null;
        }, slot -> {
            EquipmentEntry entry = equipment.get(slot.ordinal());
            return entry != null ? entry.stack() : null;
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
        if (packet instanceof SPacketSpawnObject) {
            SPacketSpawnObject add = (SPacketSpawnObject) packet;
            onAdd(add, bundleNamedIds);
        } else if (packet instanceof SPacketSpawnMob) {
            SPacketSpawnMob mob = (SPacketSpawnMob) packet;
            onAddMob(mob);
        } else if (packet instanceof SPacketSpawnPainting) {
            SPacketSpawnPainting painting = (SPacketSpawnPainting) packet;
            onAddPainting(painting);
        } else if (packet instanceof SPacketSpawnExperienceOrb) {
            SPacketSpawnExperienceOrb orb = (SPacketSpawnExperienceOrb) packet;
            onAddExperienceOrb(orb);
        } else if (packet instanceof SPacketSpawnPlayer) {
            SPacketSpawnPlayer player = (SPacketSpawnPlayer) packet;
            notePlayerSpawn(player.getEntityID());
        } else if (packet instanceof SPacketDestroyEntities) {
            SPacketDestroyEntities remove = (SPacketDestroyEntities) packet;
            onRemove(remove);
        } else if (packet instanceof SPacketPlayerPosLook) {
            sampler.onAnomalyPacket();
        } else if (packet instanceof SPacketRespawn) {
            SPacketRespawn respawn = (SPacketRespawn) packet;
            enterDimension(HopperLookupImpl.dimensionId(DimensionType.getById(respawn.getDimensionID())));
            noteRespawn();
            sampler.onRespawn();
        } else if (packet instanceof SPacketJoinGame) {
            SPacketJoinGame login = (SPacketJoinGame) packet;
            enterDimension(HopperLookupImpl.dimensionId(DimensionType.getById(login.getDimension())));
            noteLogin(login.getPlayerId());
            sampler.onRespawn();
        } else if (packet instanceof SPacketCamera) {
            sampler.onSetCamera();
        } else if (packet instanceof SPacketEntityMetadata) {
            SPacketEntityMetadata synced = (SPacketEntityMetadata) packet;
            onSetData(synced);
        } else if (packet instanceof SPacketEntityEquipment) {
            SPacketEntityEquipment equip = (SPacketEntityEquipment) packet;
            onSetEquipment(equip);
        } else if (packet instanceof SPacketSetPassengers) {
            SPacketSetPassengers passengers = (SPacketSetPassengers) packet;
            onSetPassengers(passengers);
        } else if (packet instanceof SPacketEntityAttach) {
            SPacketEntityAttach link = (SPacketEntityAttach) packet;
            onSetLink(link);
        } else if (packet instanceof SPacketEntityTeleport) {
            SPacketEntityTeleport teleport = (SPacketEntityTeleport) packet;
            onTeleport(teleport);
        } else if (packet instanceof SPacketCollectItem) {
            SPacketCollectItem take = (SPacketCollectItem) packet;
            noteTake(take.getCollectedItemEntityID(), take.getEntityID(), ItemCounts.NO_AMOUNT);
        } else if (packet instanceof SPacketTimeUpdate) {
            SPacketTimeUpdate time = (SPacketTimeUpdate) packet;
            noteGameTime(time.getTotalWorldTime());
        } else if (packet instanceof SPacketChangeGameState) {
            SPacketChangeGameState event = (SPacketChangeGameState) packet;
            if (event.getGameState() == WIN_GAME_EVENT) {
                noteRestart();
            }
        }
    }

    public void noteAdjacency(Packet<?> packet) {
        if (!(packet instanceof SPacketCollectItem || packet instanceof SPacketDestroyEntities
                || packet instanceof SPacketSetSlot || packet instanceof SPacketWindowItems)) {
            noteOtherPacket();
        }
    }

    public void onServerCount(SPacketEntityMetadata packet, int itemDataId, ToIntFunction<ItemStack> rawDamage) {
        List<EntityDataManager.DataEntry<?>> items = packet.getDataManagerEntries();
        if (items != null) {
            for (EntityDataManager.DataEntry<?> value : items) {
                if (value.getKey().getId() == itemDataId && value.getValue() instanceof Optional) {
                    Object sent = ((Optional<?>) value.getValue()).orNull();
                    if (sent == null || sent instanceof ItemStack && ((ItemStack) sent).getItem() == null) {
                        recordServerCount(packet.getEntityId(), 0, null, itemDataId);
                    } else if (sent instanceof ItemStack) {
                        ItemStack stack = (ItemStack) sent;
                        recordServerCount(packet.getEntityId(), stack.stackSize,
                                ItemKeys.of(stack, rawDamage.applyAsInt(stack)), itemDataId);
                    }
                }
            }
        }
    }

    private void onAdd(SPacketSpawnObject add, IntSet bundleNamedIds) {
        observeSendRange(add, bundleNamedIds);
        EntityPos pos = new EntityPos(add.getX(), add.getY(), add.getZ(),
                decodeAngle((byte) add.getYaw()), decodeAngle((byte) add.getPitch()));
        spawn(add.getEntityID(), add.getUniqueId(), chunkKey(add.getX(), add.getZ()), pos, add);
        if (dumpReceivedFrames && add.getType() == SPAWN_OBJECT_ITEM_FRAME) {
            receivedFrames.add(MathHelper.floor(add.getX()) + " " + MathHelper.floor(add.getY()) + " "
                    + MathHelper.floor(add.getZ()) + " " + add.getData());
        }
    }

    private void onAddMob(SPacketSpawnMob mob) {
        EntityPos pos = new EntityPos(mob.getX(), mob.getY(), mob.getZ(),
                decodeAngle(mob.getYaw()), decodeAngle(mob.getPitch()));
        spawn(mob.getEntityID(), mob.getUniqueId(), chunkKey(mob.getX(), mob.getZ()), pos, mob);
        List<EntityDataManager.DataEntry<?>> items = mob.getDataManagerEntries();
        if (items != null) {
            for (EntityDataManager.DataEntry<?> value : items) {
                recordData(mob.getEntityID(), value.getKey().getId(), value);
            }
        }
    }

    private void onAddPainting(SPacketSpawnPainting painting) {
        BlockPos block = painting.getPosition();
        EntityPos pos = new EntityPos(block.getX(), block.getY(), block.getZ(), 0.0F, 0.0F);
        spawn(painting.getEntityID(), painting.getUniqueId(), chunkKey(block.getX(), block.getZ()), pos, painting);
    }

    private void onAddExperienceOrb(SPacketSpawnExperienceOrb orb) {
        EntityPos pos = new EntityPos(orb.getX(), orb.getY(), orb.getZ(), 0.0F, 0.0F);
        spawn(orb.getEntityID(), syntheticUuid(orb.getEntityID()), chunkKey(orb.getX(), orb.getZ()), pos, orb);
    }

    /**
     * Looks up a live entity by the UUID its record carries: an orb's is made from its entity id, since the client
     * gives its own orb another.
     */
    boolean isDropped(Entity entity) {
        return dropped()
                .contains(entity instanceof EntityXPOrb ? syntheticUuid(entity.getEntityId()) : entity.getUniqueID());
    }

    private static UUID syntheticUuid(int id) {
        return new UUID(0L, id & 0xFFFFFFFFL);
    }

    private static boolean isDecorationObject(int spawnObjectType) {
        return spawnObjectType == SPAWN_OBJECT_ITEM_FRAME || spawnObjectType == SPAWN_OBJECT_ARMOR_STAND;
    }

    private static boolean isDecoration(Entity entity) {
        return entity instanceof EntityItemFrame || entity instanceof EntityPainting
                || entity instanceof EntityArmorStand;
    }

    /**
     * Reads the player and dimension from the client singleton at netty time; the render-distance bound caps what a
     * stale read can commit.
     */
    private void observeSendRange(SPacketSpawnObject add, IntSet bundleNamedIds) {
        if (!isDecorationObject(add.getType())) {
            return;
        }
        int id = add.getEntityID();
        sampler.registerArrival(id, add.getX(), add.getZ());
        if (bundleNamedIds.contains(id)) {
            sampler.markRidden(id);
            return;
        }
        Minecraft minecraft = Minecraft.getMinecraft();
        EntityPlayerSP player = minecraft.player;
        WorldClient level = minecraft.world;
        if (player == null || level == null) {
            return;
        }
        int distanceBlocks = sampler.arrivalSample(player.posX, player.posZ, add.getX(), add.getZ());
        if (distanceBlocks == SendRangeSampler.NO_SAMPLE) {
            return;
        }
        int plausibleMaxBlocks = SendRangeSampler.plausibleMaxBlocks(minecraft.gameSettings.renderDistanceChunks);
        if (distanceBlocks > plausibleMaxBlocks) {
            return;
        }
        sendRange.observe(level.provider.getDimensionType().getName(), distanceBlocks);
    }

    /**
     * The live passenger-chain check gates SAMPLING AND REGISTRATION both (a pre-start mount is invisible to the packet
     * stream, so a frozen boarding position must never enter the book).
     */
    void primeSeed(Entity entity, double playerX, double playerZ, int plausibleMaxBlocks, String dimensionId) {
        if (!isDecoration(entity)) {
            return;
        }
        if (entity.isRiding() || entity.isBeingRidden()) {
            return;
        }
        Vec3d base = new Vec3d(entity.posX, entity.posY, entity.posZ);
        int id = entity.getEntityId();
        sampler.registerSeed(id, base.xCoord, base.zCoord);
        int distanceBlocks = sampler.seedSample(id, playerX, playerZ);
        if (distanceBlocks != SendRangeSampler.NO_SAMPLE && distanceBlocks <= plausibleMaxBlocks) {
            sendRange.observe(dimensionId, distanceBlocks);
        }
    }

    /** The seed task, run on the client thread. */
    void readSeeds() {
        readSeeds(EntityPacketCapture::readCarts, () -> GameReads.mobsInView(Minecraft.getMinecraft()));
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
        WorldClient level = Minecraft.getMinecraft().world;
        if (level != null) {
            String dimension = HopperLookupImpl.dimensionId(level.provider.getDimensionType());
            for (Entity entity : level.loadedEntityList) {
                if (EntityKinds.isHopperMinecart(entity) && entity.isEntityAlive() && !entity.isRiding()) {
                    seeds.add(seedOf(entity, dimension));
                }
            }
        }
    }

    static Seed seedOf(Entity cart, String dimension) {
        return new Seed(cart.getEntityId(), dimension, cart.serverPosX / 4096.0, cart.serverPosY / 4096.0,
                cart.serverPosZ / 4096.0, rolling(EntityKinds.cartSpeedSquared(cart)));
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

    List<EntityStreamEvent> onRemoval(SPacketDestroyEntities packet, int healthDataId, MobDataIds mobDataIds,
            @Nullable BooleanSupplier accepting) {
        View published = view;
        int viewBlocks = cartWaits && published.dimension.equals(streamDimension()) ? published.blocks : 0;
        int[] ids = packet.getEntityIDs();
        List<EntityStreamEvent> events = new ArrayList<>(ids.length);
        try {
            for (int i = 0; i < ids.length; i++) {
                int id = ids[i];
                try {
                    EntityDataManager.DataEntry<?> synced = syncedValue(id, healthDataId);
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

    private void onRemove(SPacketDestroyEntities packet) {
        Minecraft minecraft = Minecraft.getMinecraft();
        EntityPlayerSP player = minecraft.player;
        WorldClient level = minecraft.world;
        if (player == null || level == null) {
            return;
        }
        int plausibleMaxBlocks = SendRangeSampler.plausibleMaxBlocks(minecraft.gameSettings.renderDistanceChunks);
        String dimensionId = level.provider.getDimensionType().getName();
        int[] ids = packet.getEntityIDs();
        for (int i = 0; i < ids.length; i++) {
            int distanceBlocks = sampler.removalSample(ids[i], player.posX, player.posZ);
            if (distanceBlocks != SendRangeSampler.NO_SAMPLE && distanceBlocks <= plausibleMaxBlocks) {
                sendRange.observe(dimensionId, distanceBlocks);
            }
        }
    }

    public Set<String> receivedFrames() {
        return receivedFrames;
    }

    private void onSetData(SPacketEntityMetadata packet) {
        if (tracks(packet.getEntityId())) {
            List<EntityDataManager.DataEntry<?>> items = packet.getDataManagerEntries();
            if (items != null) {
                for (EntityDataManager.DataEntry<?> value : items) {
                    recordData(packet.getEntityId(), value.getKey().getId(), value);
                }
            }
        }
    }

    private void onSetEquipment(SPacketEntityEquipment packet) {
        if (tracks(packet.getEntityID())) {
            EntityEquipmentSlot slot = packet.getEquipmentSlot();
            recordEquipment(packet.getEntityID(), slot.ordinal(), new EquipmentEntry(slot, packet.getItemStack()));
        }
    }

    private void onSetPassengers(SPacketSetPassengers packet) {
        // The ridden bit is fed unconditionally: the existing gate below tracks only packet-spawned
        // vehicles, and a seeded vehicle would otherwise dodge the mark.
        sampler.markRidden(packet.getEntityId());
        for (int passenger : packet.getPassengerIds()) {
            sampler.markRidden(passenger);
        }
        if (tracks(packet.getEntityId())) {
            recordPassengers(packet.getEntityId(), packet.getPassengerIds());
        }
        notePassengers(packet.getEntityId(), packet.getPassengerIds());
    }

    private void onSetLink(SPacketEntityAttach packet) {
        if (tracks(packet.getEntityId())) {
            int holder = packet.getVehicleEntityId();
            recordLeash(packet.getEntityId(), holder == -1 ? 0 : holder);
        }
    }

    private void onTeleport(SPacketEntityTeleport packet) {
        int id = packet.getEntityId();
        double x = packet.getX();
        double y = packet.getY();
        double z = packet.getZ();
        sampler.markMovedAbsolute(id, x, z);
        EntityPos current = positionOf(id);
        if (current != null) {
            fullPosition(id, chunkKey(x, z),
                    new EntityPos(x, y, z, decodeAngle(packet.getYaw()), decodeAngle(packet.getPitch())));
        } else {
            teleportSeed(id, x, y, z);
        }
    }

    public void onMove(int id, short xa, short ya, short za, SPacketEntity move) {
        boolean hasPosition = move instanceof SPacketEntity.S15PacketEntityRelMove
                || move instanceof SPacketEntity.S17PacketEntityLookMove;
        boolean hasRotation = move instanceof SPacketEntity.S16PacketEntityLook
                || move instanceof SPacketEntity.S17PacketEntityLookMove;
        sampler.markMovedRelative(id, hasPosition && (xa != 0 || ya != 0 || za != 0));
        EntityPos current = positionOf(id);
        if (current == null) {
            if (hasPosition) {
                moveSeed(id, position -> new double[] {
                        decodeAxis(position[0], xa), decodeAxis(position[1], ya), decodeAxis(position[2], za) });
            }
            return;
        }
        float yRot = hasRotation ? decodeAngle(move.getYaw()) : current.yRot();
        float xRot = hasRotation ? decodeAngle(move.getPitch()) : current.xRot();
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
        return ChunkPos.asLong(MathHelper.floor(x) >> 4, MathHelper.floor(z) >> 4);
    }

    private static double decodeAxis(double base, short delta) {
        return delta == 0 ? base : (Math.floor(base * 4096.0) + delta) / 4096.0;
    }

    private static float decodeAngle(byte packed) {
        return packed * 360 / 256.0F;
    }

    /**
     * The minecart id defers its subtype to the packet data, so the caller resolves that ahead of this default
     * resolution.
     *
     * <p>These are this band's own unnamespaced CamelCase registration names, and several differ from the namespaced
     * spelling by more than case ({@code PrimedTnt}, {@code FallingSand}, {@code ThrownEnderpearl},
     * {@code FireworksRocketEntity}), so re-casing the ids the bands above name is wrong on them. A name this band does
     * not register costs more than a lost entity: {@code createEntityByIDFromName} falls back to
     * {@code createEntityByName("Pig", worldIn)} whenever the name it is handed resolves to no class, so a stale row
     * would archive a pig at the object's position.
     */
    static @Nullable String objectEntityName(int spawnObjectType) {
        switch (spawnObjectType) {
            case 1:
                return "Boat";
            case 2:
                return "Item";
            case 3:
                return "AreaEffectCloud";
            case SPAWN_OBJECT_MINECART:
                return "MinecartRideable";
            case 50:
                return "PrimedTnt";
            case 51:
                return "EnderCrystal";
            case 60:
                return "Arrow";
            case 61:
                return "Snowball";
            case 62:
                return "ThrownEgg";
            case 63:
                return "Fireball";
            case 64:
                return "SmallFireball";
            case 65:
                return "ThrownEnderpearl";
            case 66:
                return "WitherSkull";
            case 67:
                return "ShulkerBullet";
            case 70:
                return "FallingSand";
            case SPAWN_OBJECT_ITEM_FRAME:
                return "ItemFrame";
            case 72:
                return "EyeOfEnderSignal";
            case 73:
                return "ThrownPotion";
            case 75:
                return "ThrownExpBottle";
            case 76:
                return "FireworksRocketEntity";
            case SPAWN_OBJECT_LEASH_KNOT:
                return "LeashKnot";
            case SPAWN_OBJECT_ARMOR_STAND:
                return "ArmorStand";
            case 91:
                return "SpectralArrow";
            case 93:
                return "DragonFireball";
            default:
                return null;
        }
    }

    /**
     * The item frame is a hanging entity built through its positioned constructor, which sets the facing its save reads
     * (a bare create leaves it null and there is no recreate-from-packet at this band, so the save would throw).
     */
    static @Nullable Entity createSpawnObject(SPacketSpawnObject add, World level) {
        int spawnObjectType = add.getType();
        double x = add.getX();
        double y = add.getY();
        double z = add.getZ();
        if (spawnObjectType == SPAWN_OBJECT_MINECART) {
            return EntityMinecart.create(level, x, y, z, EntityMinecart.Type.getById(add.getData()));
        }
        if (spawnObjectType == SPAWN_OBJECT_ITEM_FRAME) {
            // The packet field is a HORIZONTAL index, 0 to 3, which is what the server writes
            // (EntityItemFrame.facingDirection.getHorizontalIndex()) and what the vanilla client reads back. The
            // all-six lookup would map 0 and 1 onto down and up, which a hanging entity rejects outright, and 3 onto
            // south where the server meant east.
            return new EntityItemFrame(level, new BlockPos(x, y, z), EnumFacing.getHorizontal(add.getData()));
        }
        if (spawnObjectType == SPAWN_OBJECT_LEASH_KNOT) {
            return new EntityLeashKnot(level,
                    new BlockPos(MathHelper.floor(x), MathHelper.floor(y), MathHelper.floor(z)));
        }
        String name = objectEntityName(spawnObjectType);
        return name == null ? null : EntityList.createEntityByIDFromName(name, level);
    }

    static @Nullable Entity createSpawnEntity(Packet<?> spawn, World level) {
        if (spawn instanceof SPacketSpawnObject) {
            return createSpawnObject((SPacketSpawnObject) spawn, level);
        }
        if (spawn instanceof SPacketSpawnMob) {
            return EntityList.createEntityByID(((SPacketSpawnMob) spawn).getEntityType(), level);
        }
        if (spawn instanceof SPacketSpawnPainting) {
            SPacketSpawnPainting painting = (SPacketSpawnPainting) spawn;
            return new EntityPainting(level, painting.getPosition(), painting.getFacing(), painting.getTitle());
        }
        if (spawn instanceof SPacketSpawnExperienceOrb) {
            SPacketSpawnExperienceOrb orb = (SPacketSpawnExperienceOrb) spawn;
            return new EntityXPOrb(level, orb.getX(), orb.getY(), orb.getZ(), orb.getXPValue());
        }
        return null;
    }
}
