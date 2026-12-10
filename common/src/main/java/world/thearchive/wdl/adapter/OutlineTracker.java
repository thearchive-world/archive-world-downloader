// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.adapter;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.block.BlockChest;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.multiplayer.ChunkProviderClient;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityMinecartContainer;
import net.minecraft.entity.passive.AbstractChestHorse;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.state.properties.ChestType;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntityEnderChest;
import net.minecraft.tileentity.TileEntityLockable;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.shapes.VoxelShape;
import net.minecraft.util.registry.IRegistry;
import net.minecraft.world.chunk.Chunk;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jspecify.annotations.Nullable;

import world.thearchive.wdl.compat.bobby.BobbyChunkFilter;
import world.thearchive.wdl.core.CaptureToggles;
import world.thearchive.wdl.core.CapturedContainers;
import world.thearchive.wdl.core.MarkerHue;
import world.thearchive.wdl.core.OutlineClamp;
import world.thearchive.wdl.core.OutlineClass;
import world.thearchive.wdl.core.OutlineClassifier;
import world.thearchive.wdl.core.OutlineConfig;
import world.thearchive.wdl.core.RecoveredCoverage;
import world.thearchive.wdl.core.RimFace;
import world.thearchive.wdl.core.SkippedContainers;
import world.thearchive.wdl.core.TimingWindow;

public final class OutlineTracker {
    private static final long[] NO_CELLS = new long[0];
    // Client thread only.
    private static final BlockPos.MutableBlockPos neighbor = new BlockPos.MutableBlockPos();
    private static final Logger LOGGER = LogManager.getLogger(OutlineTracker.class);
    private static final int TIMING_WINDOW_TICKS = 100;

    private static final int RESCAN_PERIOD_TICKS = 30;

    private static final int MAX_RESCANS_PER_TICK = 32;

    // A chested animal's bounding box is its full standing height, so rimming the box top would float the rim far above
    // the chest, which hangs on the flanks at the animal's back. Across the chested equines the chest top sits near
    // this fraction of the box height, so the rim box is capped there.
    private static final double CHESTED_RIM_HEIGHT_FRACTION = 0.74;
    private static final double MERCHANT_RIM_HEIGHT_FRACTION = 0.45;

    private final OutlineDrawSet drawSet = new OutlineDrawSet();
    private final Long2ObjectMap<ChunkContainers> chunkCache = new Long2ObjectOpenHashMap<>();
    private @Nullable WorldClient lastLevel;
    private long tickCounter;
    private final TimingWindow tickTiming = new TimingWindow(TIMING_WINDOW_TICKS);
    private boolean errorLogged;
    private BobbyChunkFilter bobbyFilter = BobbyChunkFilter.INACTIVE;
    private SkippedContainers skippedContainers = new SkippedContainers(0L);

    private static final class CachedContainer {
        final OutlineRim rim;
        final boolean ender;
        final String liveTypeId;
        final long sectionKey;
        final long secondSectionKey;
        final double centerX;
        final double centerY;
        final double centerZ;

        CachedContainer(OutlineRim rim, boolean ender, String liveTypeId,
                long sectionKey, long secondSectionKey, double centerX, double centerY, double centerZ) {
            this.rim = rim;
            this.ender = ender;
            this.liveTypeId = liveTypeId;
            this.sectionKey = sectionKey;
            this.secondSectionKey = secondSectionKey;
            this.centerX = centerX;
            this.centerY = centerY;
            this.centerZ = centerZ;
        }
    }

    private static final class ChunkContainers {
        final List<CachedContainer> containers = new ArrayList<>();
        long nextRescanTick;
        long lastTouchedTick = -1L;
    }

    /** The draw-set to render this frame, rebuilt by the most recent {@link #tick}. */
    public OutlineDrawSet drawSet() {
        return drawSet;
    }

    /** Empty the draw-set, the chunk cache, and the level anchor. */
    public void clear() {
        drawSet.clear();
        chunkCache.clear();
        lastLevel = null;
    }

    public void useBobbyFilter(BobbyChunkFilter filter) {
        this.bobbyFilter = filter;
    }

    public void useSkippedContainers(SkippedContainers marks) {
        this.skippedContainers = marks;
    }

    /**
     * Rebuild the draw-set for the current camera position. Clears it first, so an off toggle leaves an empty query (no
     * rim drawn). Runs on the client tick, the same thread the render reads on.
     *
     * <p>Every gate on whether a rim may be drawn at all comes from {@code toggles}, which the caller has already
     * reconciled against what the running download latched.
     */
    public void tick(WorldClient level, Vec3d cameraPos, OutlineConfig config, CaptureToggles toggles,
            CapturedContainers captured, RecoveredCoverage recovered) {
        try {
            if (!toggles.renderUnsavedOutline()) {
                clear();
                return;
            }
            skippedContainers.outlineTick(Minecraft.getInstance().currentScreen instanceof GuiContainer);
            drawSet.clear();
            if (level != lastLevel) {
                chunkCache.clear(); // a dimension change must not replay the prior dimension's cached geometry
                lastLevel = level;
            }
            boolean debugTiming = config.debugTiming();
            long startNanos = debugTiming ? System.nanoTime() : 0L;
            double clamp = config.outlineDistance();
            // Gate each enumeration on its capture axis: a container the player cannot capture (its axis off) must
            // not draw a to-do rim that opening it can never clear.
            if (toggles.captureContainers()) {
                buildBlockContainers(level, cameraPos, clamp, config, toggles, captured, recovered);
            } else {
                chunkCache.clear();
            }
            if (toggles.captureEntities()) {
                enumerateEntityContainers(level, cameraPos, clamp, config, captured, recovered);
            }
            tickCounter++;
            if (debugTiming) {
                recordTickTiming(System.nanoTime() - startNanos);
            }
        } catch (RuntimeException e) {
            drawSet.clear(); // a cosmetic overlay must never crash the client tick or abort the download
            if (!errorLogged) {
                errorLogged = true;
                LOGGER.warn("outline tick failed; suppressing further errors", e);
            }
        }
    }

    private void buildBlockContainers(WorldClient level, Vec3d cameraPos, double clamp, OutlineConfig config,
            CaptureToggles toggles, CapturedContainers captured, RecoveredCoverage recovered) {
        int chunkRadius = MathHelper.ceil(clamp / 16.0);
        int cameraChunkX = MathHelper.floor(cameraPos.x) >> 4;
        int cameraChunkZ = MathHelper.floor(cameraPos.z) >> 4;
        ChunkProviderClient chunkSource = level.getChunkProvider();
        int rescans = 0;
        for (int cx = cameraChunkX - chunkRadius; cx <= cameraChunkX + chunkRadius; cx++) {
            for (int cz = cameraChunkZ - chunkRadius; cz <= cameraChunkZ + chunkRadius; cz++) {
                long key = ChunkPos.asLong(cx, cz);
                ChunkContainers entry = chunkCache.get(key);
                boolean dueForScan;
                if (entry == null) {
                    entry = new ChunkContainers();
                    chunkCache.put(key, entry);
                    dueForScan = true;
                } else {
                    dueForScan = tickCounter >= entry.nextRescanTick;
                }
                if (dueForScan) {
                    if (rescans < MAX_RESCANS_PER_TICK) {
                        rescan(level, chunkSource, cx, cz, key, config, entry);
                        rescans++;
                    } else {
                        entry.nextRescanTick = tickCounter;
                    }
                }
                entry.lastTouchedTick = tickCounter;
                emit(level, entry, cameraPos, clamp, config, toggles, captured, recovered);
            }
        }
        evictUntouched();
    }

    private void evictUntouched() {
        ObjectIterator<Long2ObjectMap.Entry<ChunkContainers>> entries = Long2ObjectMaps.fastIterator(chunkCache);
        while (entries.hasNext()) {
            if (entries.next().getValue().lastTouchedTick != tickCounter) {
                entries.remove();
            }
        }
    }

    private void rescan(WorldClient level, ChunkProviderClient chunkSource, int cx, int cz, long key,
            OutlineConfig config, ChunkContainers entry) {
        entry.containers.clear();
        Chunk chunk = chunkSource.getChunk(cx, cz, true, false);
        if (chunk == null) {
            entry.nextRescanTick = tickCounter + 1L;
            return;
        }
        if (bobbyFilter.isBobbyChunk(chunk)) {
            entry.nextRescanTick = tickCounter + RESCAN_PERIOD_TICKS + Math.floorMod(key, RESCAN_PERIOD_TICKS);
            return;
        }
        entry.nextRescanTick = tickCounter + RESCAN_PERIOD_TICKS + Math.floorMod(key, RESCAN_PERIOD_TICKS);
        for (Map.Entry<BlockPos, TileEntity> blockEntity : chunk.getTileEntityMap().entrySet()) {
            cacheContainer(level, blockEntity.getKey(), blockEntity.getValue(), config, entry);
        }
    }

    private void cacheContainer(WorldClient level, BlockPos pos, TileEntity blockEntity, OutlineConfig config,
            ChunkContainers entry) {
        // Invariant, kept in sync by hand: every type outlined here and in rimCells (and in isContainerEntity and
        // isTradeableMerchant) must have an enabled capture path, or its rim is a to-do the player can never clear.
        long[] cells = rimCells(level, pos, blockEntity);
        if (cells == null || pos.toLong() > cells[0]) {
            return;
        }
        AxisAlignedBB box = boxOf(level, pos);
        if (cells.length > 1) {
            box = box.union(boxOf(level, BlockPos.fromLong(cells[1])));
        }
        boolean ender = blockEntity instanceof TileEntityEnderChest;
        OutlineRim rim = new OutlineRim(config.unscannedColor(), box, cells);
        long sectionKey = SectionKey.blockToSection(cells[0]);
        long secondSectionKey = cells.length > 1 ? SectionKey.blockToSection(cells[1]) : sectionKey;
        entry.containers.add(new CachedContainer(rim, ender, blockEntityTypeId(blockEntity), sectionKey,
                secondSectionKey, (box.minX + box.maxX) * 0.5, (box.minY + box.maxY) * 0.5,
                (box.minZ + box.maxZ) * 0.5));
    }

    /**
     * The cells of the rim the outline draws for the container at {@code pos}: both halves of a double chest, lower key
     * first, from either half; one cell otherwise. Null for a block the outline does not rim.
     */
    static long @Nullable [] rimCells(WorldClient level, BlockPos pos) {
        TileEntity blockEntity = level.getTileEntity(pos);
        return blockEntity == null ? null : rimCells(level, pos, blockEntity);
    }

    private static long @Nullable [] rimCells(WorldClient level, BlockPos pos, TileEntity blockEntity) {
        if (blockEntity instanceof TileEntityChest) {
            BlockPos partner = doubleChestPartner(level, pos, level.getBlockState(pos));
            if (partner == null) {
                return new long[] { pos.toLong() };
            }
            long own = pos.toLong();
            long other = partner.toLong();
            return own < other ? new long[] { own, other } : new long[] { other, own };
        }
        if (blockEntity instanceof TileEntityEnderChest || blockEntity instanceof TileEntityLockable) {
            return new long[] { pos.toLong() };
        }
        return null;
    }

    @SuppressWarnings("NullAway") // getKey is non-null for a live block entity's registered type
    static String blockEntityTypeId(TileEntity blockEntity) {
        return IRegistry.BLOCK_ENTITY_TYPE.getKey(blockEntity.getType()).toString();
    }

    private void emit(WorldClient level, ChunkContainers entry, Vec3d cameraPos, double clamp, OutlineConfig config,
            CaptureToggles toggles, CapturedContainers captured, RecoveredCoverage recovered) {
        for (int i = 0; i < entry.containers.size(); i++) {
            CachedContainer container = entry.containers.get(i);
            if (!OutlineClamp.isWithin(cameraPos.x, cameraPos.y, cameraPos.z, container.centerX, container.centerY,
                    container.centerZ, clamp)) {
                continue;
            }
            if (container.ender && !toggles.savePlayerEnderChest()) {
                continue; // the finish strips EnderItems, so this rim would be a to-do no open can clear
            }
            OutlineClass classification = OutlineClassifier.classify(container.rim.cells(), container.liveTypeId, null,
                    container.ender, captured, recovered);
            boolean ready = skippedContainers.readyBlock(container.rim.cells());
            MarkerHue hue = OutlineClassifier.rimHue(classification, config, ready);
            if (hue == null) {
                continue;
            }
            if (ready && skippedContainers.hiddenBlock(container.rim.cells())) {
                continue;
            }
            container.rim.hue(hue);
            container.rim.face(faceOf(level, container.rim.cells()));
            drawSet.add(container.sectionKey, container.rim);
            if (container.secondSectionKey != container.sectionKey) {
                drawSet.add(container.secondSectionKey, container.rim);
            }
        }
    }

    private void enumerateEntityContainers(WorldClient level, Vec3d cameraPos, double clamp, OutlineConfig config,
            CapturedContainers captured, RecoveredCoverage recovered) {
        AxisAlignedBB clampBox = new AxisAlignedBB(cameraPos.x - clamp, cameraPos.y - clamp, cameraPos.z - clamp,
                cameraPos.x + clamp,
                cameraPos.y + clamp, cameraPos.z + clamp);
        for (Entity entity : level.getEntitiesWithinAABB(Entity.class, clampBox,
                candidate -> isContainerEntity(candidate) || isTradeableMerchant(candidate))) {
            if (entity.isInvisible()) {
                continue; // an invisible mob's body does not render, so its rim would reveal it: a fairness leak
            }
            Vec3d center = new Vec3d(entity.posX, entity.posY, entity.posZ);
            if (!OutlineClamp.isWithin(cameraPos.x, cameraPos.y, cameraPos.z, center.x, center.y, center.z, clamp)) {
                continue;
            }
            UUID uuid = entity.getUniqueID();
            OutlineClass classification = OutlineClassifier.classify(NO_CELLS, null, uuid, false, captured, recovered);
            boolean ready = skippedContainers.readyEntity(uuid);
            MarkerHue hue = OutlineClassifier.rimHue(classification, config, ready);
            if (hue == null) {
                continue;
            }
            if (ready && skippedContainers.hiddenEntity(uuid)) {
                continue;
            }
            long sectionKey = SectionKey.asLong(MathHelper.floor(center.x) >> 4, MathHelper.floor(center.y) >> 4,
                    MathHelper.floor(center.z) >> 4);
            OutlineRim rim = new OutlineRim(hue, rimBox(entity), NO_CELLS);
            rim.face(RimFace.TOP);
            drawSet.add(sectionKey, rim);
        }
    }

    private static AxisAlignedBB rimBox(Entity entity) {
        AxisAlignedBB box = entity.getBoundingBox();
        if (entity instanceof AbstractChestHorse) {
            return chestedRimBox(box);
        }
        if (entity instanceof EntityVillager) {
            return merchantRimBox(box);
        }
        return box;
    }

    static AxisAlignedBB chestedRimBox(AxisAlignedBB box) {
        return cappedRimBox(box, CHESTED_RIM_HEIGHT_FRACTION);
    }

    /**
     * {@code box} with its top dropped below the villager's head (see {@link #MERCHANT_RIM_HEIGHT_FRACTION}), so a
     * trading-hall roof or a trapdoor at head height does not hide the rim.
     */
    static AxisAlignedBB merchantRimBox(AxisAlignedBB box) {
        return cappedRimBox(box, MERCHANT_RIM_HEIGHT_FRACTION);
    }

    private static AxisAlignedBB cappedRimBox(AxisAlignedBB box, double heightFraction) {
        double top = box.minY + (box.maxY - box.minY) * heightFraction;
        return new AxisAlignedBB(box.minX, box.minY, box.minZ, box.maxX, top, box.maxZ);
    }

    static boolean isContainerEntity(Entity entity) {
        // Below 1.21 getInventoryColumns is nonzero without a chest, so it cannot substitute for hasChest.
        return entity instanceof EntityMinecartContainer
                || (entity instanceof AbstractChestHorse && ((AbstractChestHorse) entity).hasChest());
    }

    /**
     * A nitwit or baby villager has no trades in ordinary play, so its rim could never clear.
     */
    private static boolean isTradeableMerchant(Entity entity) {
        if (entity instanceof EntityVillager && !((EntityVillager) entity).isChild()) {
            // Profession is an int on the synced data at this band; every profession trades except nitwit (id 5).
            return ((EntityVillager) entity).getProfession() != 5;
        }
        return false;
    }

    private static @Nullable BlockPos doubleChestPartner(WorldClient level, BlockPos pos, IBlockState state) {
        if (!state.has(BlockChest.TYPE) || state.get(BlockChest.TYPE) == ChestType.SINGLE) {
            return null;
        }
        BlockPos partner = pos.offset(BlockChest.getDirectionToAttached(state));
        return level.getTileEntity(partner) instanceof TileEntityChest ? partner : null;
    }

    private static AxisAlignedBB boxOf(WorldClient level, BlockPos pos) {
        VoxelShape shape = level.getBlockState(pos).getShape(level, pos);
        AxisAlignedBB local = shape.isEmpty() ? new AxisAlignedBB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
                : shape.getBoundingBox();
        return local.offset(pos);
    }

    private static RimFace faceOf(WorldClient level, long[] cells) {
        if (!isSealed(level, cells, EnumFacing.UP)) {
            return RimFace.TOP;
        }
        return RimFace.selectExposed(true,
                isSealed(level, cells, EnumFacing.DOWN),
                isSealed(level, cells, EnumFacing.NORTH),
                isSealed(level, cells, EnumFacing.SOUTH),
                isSealed(level, cells, EnumFacing.WEST),
                isSealed(level, cells, EnumFacing.EAST));
    }

    // A merged-box face is exposed when any cell is open in that direction, so a double chest with one half blocked
    // still rims rather than vanishing (a completeness tool must not hide a reachable container). A neighbor that is
    // itself one of the cells is interior to the merged box, not an exterior face, and is skipped, without which a
    // double chest's two end faces always read open, since each end cell's inward neighbor is the other half.
    private static boolean isSealed(WorldClient level, long[] cells, EnumFacing direction) {
        for (long cell : cells) {
            BlockPos cellPos = BlockPos.fromLong(cell);
            int nx = cellPos.getX() + direction.getXOffset();
            int ny = cellPos.getY() + direction.getYOffset();
            int nz = cellPos.getZ() + direction.getZOffset();
            if (cells.length > 1 && containsCell(cells, new BlockPos(nx, ny, nz).toLong())) {
                continue;
            }
            neighbor.setPos(nx, ny, nz);
            if (!level.getBlockState(neighbor).isNormalCube()) {
                return false;
            }
        }
        return true;
    }

    private static boolean containsCell(long[] cells, long pos) {
        for (long cell : cells) {
            if (cell == pos) {
                return true;
            }
        }
        return false;
    }

    private void recordTickTiming(long elapsedNanos) {
        if (tickTiming.record(elapsedNanos)) {
            int rims = 0;
            for (List<OutlineRim> sectionRims : drawSet.sections().values()) {
                rims += sectionRims.size();
            }
            LOGGER.info("outline tick: {} ticks, avg {} us, max {} us; {} rims in {} sections, {} chunks cached",
                    tickTiming.count(), tickTiming.averageMicros(), tickTiming.maxMicros(), rims,
                    drawSet.sections().size(), chunkCache.size());
            tickTiming.reset();
        }
    }
}
