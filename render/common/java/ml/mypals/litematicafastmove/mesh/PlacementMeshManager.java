package ml.mypals.litematicafastmove.mesh;

import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SubRegionPlacement;
import fi.dy.masa.litematica.world.SchematicWorldHandler;
import ml.mypals.litematicafastmove.access.PlacementBlockAccessor;
import ml.mypals.litematicafastmove.config.FastMoveConfig;
import ml.mypals.litematicafastmove.sync.MoveInterpolator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;


public final class PlacementMeshManager {
    private static final Map<SchematicPlacement, PlacementMesh> MESHES = new ConcurrentHashMap<>();
    private static final Set<SchematicPlacement> FAILED = ConcurrentHashMap.newKeySet();
    private static final Set<Long> DIRTY_CHUNKS = ConcurrentHashMap.newKeySet();
    private static final Set<Long> DIRTY_BLOCKS = ConcurrentHashMap.newKeySet();
    private static final Set<Long> DIRTY_SCHEMATIC_BLOCKS = ConcurrentHashMap.newKeySet();
    private static final Set<SchematicPlacement> DIRTY_PLACEMENTS = ConcurrentHashMap.newKeySet();
    private static final int PREFETCH = 3 * 16;
    private static final int RETAIN = 6 * 16;
    private static final int EVICT_AFTER_CHECKS = 8;
    private static final AtomicInteger GENERATION = new AtomicInteger();


    private PlacementMeshManager() {}

    static Map<SchematicPlacement, PlacementMesh> meshes() {
        return MESHES;
    }

    public static boolean isDetached(SchematicPlacement placement) {
        return placement != null && !FAILED.contains(placement) && FastMoveConfig.isRenderTakenOver(placement);
    }

    // Keep the upstream renderer in charge until removal, world change or a fresh toggle.
    static void fallback(SchematicPlacement placement) {
        FAILED.add(placement);
        dispose(placement);
        var manager = DataManager.getSchematicPlacementManager();
        ((ml.mypals.litematicafastmove.sync.IFastMoveManager) manager).litematicafastmove$commit(placement);
        manager.markChunksForRebuild(placement);
        ml.mypals.litematicafastmove.LitematicaFastMove.LOGGER.warn(
                "Repeated mesh failure, using Litematica for {}", placement.getName());
    }

    public static void remove(SchematicPlacement placement) {
        FAILED.remove(placement);
        dispose(placement);
    }

    private static boolean withinReach(SchematicPlacement placement, int margin) {
        var client = Minecraft.getInstance();
        if (client.level == null || client.player == null || client.player.level() != client.level
                || !placement.isEnabled() || !placement.isRenderingEnabled()) return false;
        var camera = MeshSectionBuilder.cameraPosition();
        // Use the nearest point of each transformed region: an origin can be kilometres
        // away even when the player stands inside the build. Include block entity range.
        int radius = (client.options.getEffectiveRenderDistance() + 2) * 16 + margin;
        for (var box : placement.getSubRegionBoxes(SubRegionPlacement.RequiredEnabled.PLACEMENT_ENABLED).values()) {
            BlockPos a = box.getPos1(), b = box.getPos2();
            if (a == null || b == null) continue;
            double dx = Math.max(0, Math.max(Math.min(a.getX(), b.getX()) - camera.x,
                    camera.x - Math.max(a.getX(), b.getX()) - 1));
            double dz = Math.max(0, Math.max(Math.min(a.getZ(), b.getZ()) - camera.z,
                    camera.z - Math.max(a.getZ(), b.getZ()) - 1));
            if (dx * dx + dz * dz <= (double) radius * radius) return true;
        }
        return false;
    }

    public static void requestBuild(SchematicPlacement placement) {
        if (placement == null) return;
        var client = Minecraft.getInstance();
        if (!client.isSameThread()) {
            client.execute(() -> {
                if (DataManager.getSchematicPlacementManager().getAllSchematicsPlacements().contains(placement))
                    requestBuild(placement);
            });
            return;
        }
        if (!isDetached(placement) || !withinReach(placement, PREFETCH)) {
            dispose(placement);
            return;
        }
        if (SchematicWorldHandler.getSchematicWorld() == null) return;

        PlacementMesh mesh = MESHES.computeIfAbsent(placement, p -> new PlacementMesh());
        mesh.requestedGeneration = GENERATION.incrementAndGet();
        mesh.cancelUploads();
        mesh.targetAccessor = new PlacementBlockAccessor(placement);
        mesh.targetBuildOrigin = placement.getOrigin();
        mesh.builds = new MeshBuildQueue(mesh);
        MeshDebugGizmos.fullBuild(mesh.targetAccessor, BlockPos.ZERO, false);
    }

    static void requestPartialBuild(SchematicPlacement placement, PlacementMesh mesh, Set<Long> keys) {
        mesh.builds.invalidate(keys);
        MeshDebugGizmos.sectionsQueued(mesh.targetAccessor, keys, placement.getOrigin().subtract(mesh.targetBuildOrigin));
    }

    public static void rebuildAll() {
        for (SchematicPlacement placement : new ArrayList<>(MESHES.keySet())) {
            requestBuild(placement);
        }
    }

    public static void rebuildAllOf(LitematicaSchematic schematic) {
        for (SchematicPlacement placement : new ArrayList<>(MESHES.keySet())) {
            if (placement.getSchematic() == schematic) {
                requestBuild(placement);
            }
        }
    }

    public static void dispose(SchematicPlacement placement) {
        PlacementMesh mesh = MESHES.remove(placement);
        MoveInterpolator.forget(placement);
        if (mesh != null) {
            mesh.requestedGeneration = -1;
            MeshUploader.enqueueClose(mesh);
        }
    }

    public static void disposeAll() {
        FAILED.clear();
        DIRTY_PLACEMENTS.clear();
        DIRTY_CHUNKS.clear();
        DIRTY_BLOCKS.clear();
        DIRTY_SCHEMATIC_BLOCKS.clear();
        for (SchematicPlacement placement : new ArrayList<>(MESHES.keySet())) {
            dispose(placement);
        }
    }

    /**
     * 周期性同步，补建缺失的网格 (例如进入世界时WorldSchematic尚未创建)
     * 释放已移除或者不再被接管的投影的网格
     */
    public static void tick() {
        var manager = DataManager.getSchematicPlacementManager();
        if (manager == null) return;

        Collection<SchematicPlacement> all = manager.getAllSchematicsPlacements();
        FAILED.removeIf(placement -> !all.contains(placement));
        for (SchematicPlacement placement : new ArrayList<>(MESHES.keySet())) {
            if (!all.contains(placement)) {
                dispose(placement);
            }
        }

        if (!FastMoveConfig.isFastMoveEnabled()) {
            disposeAll();
            return;
        }

        for (SchematicPlacement placement : all) {
            var mesh = MESHES.get(placement);
            if (!placement.isEnabled() || !placement.isRenderingEnabled() || !isDetached(placement)) {
                if (mesh != null) dispose(placement);
            } else if (mesh == null) {
                if (withinReach(placement, PREFETCH)) requestBuild(placement);
            } else if (withinReach(placement, RETAIN)) {
                mesh.builds.distantChecks = 0;
                mesh.builds.refresh(mesh);
            } else if (++mesh.builds.distantChecks >= EVICT_AFTER_CHECKS) {
                dispose(placement);
            }
        }
    }

    /**
     * 真实世界单个方块变化时只重建包含它及相邻一格的区段
     */
    public static void markBlockDirty(BlockPos pos) {
        if (!MESHES.isEmpty()) {
            DIRTY_BLOCKS.add(pos.asLong());
        }
    }

    /** A block of the schematic itself was edited: its section is rebuilt even where the real world is all air. */
    public static void markSchematicBlockDirty(BlockPos pos) {
        if (!MESHES.isEmpty()) {
            DIRTY_SCHEMATIC_BLOCKS.add(pos.asLong());
        }
    }

    /**
     * 真实世界区块加载，整列都变化
     */
    public static void markChunkDirty(int chunkX, int chunkZ) {
        if (!MESHES.isEmpty()) {
            DIRTY_CHUNKS.add(ChunkPos.pack(chunkX, chunkZ));
        }
    }

    /**
     * 投影移到新位置，全部区段按新位置重新对照，前后都是空气的区段会被跳过
     */
    public static void markPlacementDirty(SchematicPlacement placement) {
        if (placement != null && MESHES.containsKey(placement)) {
            DIRTY_PLACEMENTS.add(placement);
        }
    }

    /** Finished builds wait for an upload that only drawing used to run; without it they piled up off-heap. */
    public static void processUploads() {
        MeshUploader.processQueues();
    }

    public static void processDirty() {
        if (DIRTY_CHUNKS.isEmpty() && DIRTY_BLOCKS.isEmpty() && DIRTY_SCHEMATIC_BLOCKS.isEmpty() && DIRTY_PLACEMENTS.isEmpty()) return;

        List<Long> chunks = drain(DIRTY_CHUNKS);
        List<Long> blocks = drain(DIRTY_BLOCKS);
        List<Long> schematicBlocks = drain(DIRTY_SCHEMATIC_BLOCKS);
        List<SchematicPlacement> placements = drain(DIRTY_PLACEMENTS);

        for (Map.Entry<SchematicPlacement, PlacementMesh> entry : MESHES.entrySet()) {
            SchematicPlacement placement = entry.getKey();
            PlacementMesh mesh = entry.getValue();
            PlacementBlockAccessor accessor = mesh.targetAccessor;
            BlockPos buildOrigin = mesh.targetBuildOrigin;
            if (accessor == null || buildOrigin == null) continue;

            BlockPos delta = placement.getOrigin().subtract(buildOrigin);
            Set<Long> keys = placements.contains(placement) ? mesh.builds.residentCopy() : new HashSet<>();
            addSectionsInChunks(accessor, chunks, delta, keys);
            addSectionsAroundBlocks(accessor, blocks, delta, keys);
            skipStillEmptySections(mesh, accessor, keys, delta);
            addSectionsAroundBlocks(accessor, schematicBlocks, delta, keys);

            if (!keys.isEmpty()) {
                requestPartialBuild(placement, mesh, keys);
            }
        }
    }

    private static <T> List<T> drain(Set<T> set) {
        List<T> drained = new ArrayList<>(set);
        drained.forEach(set::remove);
        return drained;
    }

    static Set<Long> nearSections(PlacementBlockAccessor accessor, SectionWindow window) {
        Set<Long> keys = new HashSet<>();
        BlockPos delta = accessor.placement.getOrigin().subtract(accessor.origin);
        for (var box : accessor.placement.getSubRegionBoxes(SubRegionPlacement.RequiredEnabled.PLACEMENT_ENABLED).values()) {
            if (box.getPos1() == null || box.getPos2() == null) continue;
            BlockPos a = box.getPos1().subtract(delta), b = box.getPos2().subtract(delta);
            int minX = Math.max(Math.min(a.getX(), b.getX()) >> 4, window.x() - window.radius());
            int maxX = Math.min(Math.max(a.getX(), b.getX()) >> 4, window.x() + window.radius());
            int minZ = Math.max(Math.min(a.getZ(), b.getZ()) >> 4, window.z() - window.radius());
            int maxZ = Math.min(Math.max(a.getZ(), b.getZ()) >> 4, window.z() + window.radius());
            for (int sx = minX; sx <= maxX; sx++) {
                for (int sz = minZ; sz <= maxZ; sz++) {
                    if (!window.includes(sx, sz, 0)) continue;
                    for (int sy = Math.min(a.getY(), b.getY()) >> 4; sy <= Math.max(a.getY(), b.getY()) >> 4; sy++) {
                        keys.add(SectionPos.asLong(sx, sy, sz));
                    }
                }
            }
        }
        return keys;
    }

    private static void addSectionsInChunks(PlacementBlockAccessor accessor, List<Long> chunks, BlockPos delta, Set<Long> keys) {
        BlockPos min = accessor.minPos;
        BlockPos max = accessor.maxPos;

        for (long packed : chunks) {
            ChunkPos chunk = ChunkPos.unpack(packed);
            int bx0 = Math.max((chunk.x() << 4) - delta.getX(), min.getX());
            int bx1 = Math.min((chunk.x() << 4) + 15 - delta.getX(), max.getX());
            int bz0 = Math.max((chunk.z() << 4) - delta.getZ(), min.getZ());
            int bz1 = Math.min((chunk.z() << 4) + 15 - delta.getZ(), max.getZ());
            if (bx0 > bx1 || bz0 > bz1) continue;

            for (int sx = bx0 >> 4; sx <= bx1 >> 4; sx++) {
                for (int sz = bz0 >> 4; sz <= bz1 >> 4; sz++) {
                    for (int sy = min.getY() >> 4; sy <= max.getY() >> 4; sy++) {
                        keys.add(SectionPos.asLong(sx, sy, sz));
                    }
                }
            }
        }
    }

    // overlay 判断边线与面时会看相邻一格的真实方块，所以变化位置周围一格所在的区段都要重建
    private static void addSectionsAroundBlocks(PlacementBlockAccessor accessor, List<Long> blocks, BlockPos delta, Set<Long> keys) {
        BlockPos min = accessor.minPos;
        BlockPos max = accessor.maxPos;

        for (long packed : blocks) {
            int bx = BlockPos.getX(packed) - delta.getX();
            int by = BlockPos.getY(packed) - delta.getY();
            int bz = BlockPos.getZ(packed) - delta.getZ();
            int x0 = Math.max(bx - 1, min.getX()), x1 = Math.min(bx + 1, max.getX());
            int y0 = Math.max(by - 1, min.getY()), y1 = Math.min(by + 1, max.getY());
            int z0 = Math.max(bz - 1, min.getZ()), z1 = Math.min(bz + 1, max.getZ());
            if (x0 > x1 || y0 > y1 || z0 > z1) continue;

            for (int sx = x0 >> 4; sx <= x1 >> 4; sx++) {
                for (int sy = y0 >> 4; sy <= y1 >> 4; sy++) {
                    for (int sz = z0 >> 4; sz <= z1 >> 4; sz++) {
                        keys.add(SectionPos.asLong(sx, sy, sz));
                    }
                }
            }
        }
    }

    /**
     * 区段的网格只取决于投影方块和对应的真实方块；构建时与现在对应的真实区域都是纯空气时，
     * 重建结果完全相同 (例如在空中挪动投影选位置)，不必重建
     */
    private static void skipStillEmptySections(PlacementMesh mesh, PlacementBlockAccessor accessor, Set<Long> keys, BlockPos delta) {
        if (keys.isEmpty() || mesh.uploadingFull != null || !mesh.uploadingPartials.isEmpty() ||
            mesh.activeBuildOrigin == null || !mesh.activeBuildOrigin.equals(mesh.targetBuildOrigin)) return;

        ClientLevel clientLevel = Minecraft.getInstance().level;
        if (clientLevel == null) return;

        List<Long> skipped = new ArrayList<>();
        keys.removeIf(key -> {
            PlacementMesh.GpuSection section = mesh.active.get(key);
            boolean wasEmpty = section == null || section.clientEmpty();
            boolean skip = !mesh.builds.isBuilding(key) && wasEmpty && ClientRegions.isSectionEmpty(clientLevel, accessor.minPos, accessor.maxPos, key, delta);
            if (skip) skipped.add(key);
            return skip;
        });
        MeshDebugGizmos.sectionsSkipped(accessor, skipped, delta);
    }
}
