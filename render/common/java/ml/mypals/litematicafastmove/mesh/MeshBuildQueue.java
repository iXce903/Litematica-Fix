package ml.mypals.litematicafastmove.mesh;

import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.world.SchematicWorldHandler;
import ml.mypals.litematicafastmove.config.FastMoveConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Owned by the render thread. Workers publish only completed CPU batches. */
final class MeshBuildQueue {
    private static final ConcurrentLinkedQueue<Runnable> COMPLETED = new ConcurrentLinkedQueue<>();
    private static int running;
    private static int cursor;

    private final Set<Long> resident = new HashSet<>();
    private final Set<Long> retiring = new LinkedHashSet<>();
    private SectionWindow window;
    private final Set<Long> pending = new LinkedHashSet<>();
    private final Set<Long> building = new HashSet<>();
    private final Set<Long> changed = new HashSet<>();
    private final java.util.Map<Long, Integer> failures = new java.util.HashMap<>();
    private long retryAfter;
    private boolean first = true;
    int distantChecks;

    MeshBuildQueue(PlacementMesh mesh) {
        refresh(mesh);
        if (mesh.active.isEmpty()) {
            // No old geometry to preserve. Publish each batch through the partial upload path.
            mesh.activeBuildOrigin = mesh.targetBuildOrigin;
            mesh.blockEntityBuildOrigin = mesh.targetBuildOrigin;
            mesh.activeGeneration = mesh.requestedGeneration;
        } else {
            // Keep drawing the previous transform until the replacement is complete.
            mesh.uploadingFull = new PlacementMesh.BuiltPlacementBuffer(mesh.requestedGeneration,
                    mesh.targetBuildOrigin, null, new ArrayList<>());
        }
    }

    void refresh(PlacementMesh mesh) {
        if (mesh.uploadingFull != null) return; // an atomic replacement owns its borrowed buffers
        var camera = MeshSectionBuilder.cameraPosition();
        var accessor = mesh.targetAccessor;
        BlockPos delta = accessor.placement.getOrigin().subtract(mesh.targetBuildOrigin);
        Vec3 eye = camera.add(-delta.getX(), -delta.getY(), -delta.getZ());
        var next = new SectionWindow((int) Math.floor(eye.x / 16), (int) Math.floor(eye.z / 16),
                Minecraft.getInstance().options.getEffectiveRenderDistance() + 5);
        if (next.equals(window)) return;
        window = next;
        resident.removeIf(key -> {
            if (next.includes(SectionPos.x(key), SectionPos.z(key), 3)) return false;
            pending.remove(key);
            changed.remove(key);
            failures.remove(key);
            retiring.add(key);
            return true;
        });
        for (long key : PlacementMeshManager.nearSections(accessor, next)) {
            if (resident.add(key)) {
                retiring.remove(key);
                pending.add(key);
            }
        }
        if (!pending.isEmpty()) {
            var sorted = new ArrayList<>(pending);
            sorted.sort(Comparator.comparingDouble(key -> distanceSq(key, eye)));
            pending.clear();
            pending.addAll(sorted);
        }
    }

    // Use the same ordered upload path as edits so visibility and block entity indexes stay in sync.
    private void retire(PlacementMesh mesh) {
        if (retiring.isEmpty() || mesh.uploadingFull != null) return;
        var keys = new HashSet<Long>();
        for (var it = retiring.iterator(); it.hasNext() && keys.size() < 128;) {
            long key = it.next();
            if (building.contains(key)) continue;
            keys.add(key);
            it.remove();
        }
        if (!keys.isEmpty()) mesh.uploadingPartials.add(new PlacementMesh.BuiltPlacementBuffer(
                mesh.requestedGeneration, mesh.targetBuildOrigin, keys, List.of()));
    }

    Set<Long> residentCopy() {
        return new HashSet<>(resident);
    }

    private static double distanceSq(long key, Vec3 camera) {
        double x = (SectionPos.x(key) << 4) + 8 - camera.x;
        double y = (SectionPos.y(key) << 4) + 8 - camera.y;
        double z = (SectionPos.z(key) << 4) + 8 - camera.z;
        return x * x + y * y + z * z;
    }

    void invalidate(Set<Long> keys) {
        // A queued section will read current state when dispatched. For an in-flight
        // section, serialize the follow-up build so an older result can never win.
        for (long key : keys) if (resident.contains(key) && !pending.contains(key)) changed.add(key);
    }

    boolean isBuilding(long key) {
        return building.contains(key);
    }

    boolean initialComplete() {
        return pending.isEmpty() && building.isEmpty();
    }

    static void pump() {
        Runnable completion;
        while ((completion = COMPLETED.poll()) != null) completion.run();
        var meshes = PlacementMeshManager.meshes();
        if (meshes.isEmpty() || Minecraft.getInstance().level == null || Minecraft.getInstance().player == null
                || SchematicWorldHandler.getSchematicWorld() == null) return;

        // Include batches waiting for the GPU so slow uploads throttle CPU production.
        int slots = FastMoveConfig.meshBuilderThreads() * 2 - running;
        for (PlacementMesh mesh : meshes.values()) {
            if (mesh.builds != null && mesh.uploadingPartials.size() < 2) mesh.builds.retire(mesh);
            slots -= mesh.uploadingPartials.size();
            if (mesh.uploadingFull != null && !mesh.uploadingFull.isFullyUploaded()) slots--;
        }
        if (slots <= 0) return;
        List<SchematicPlacement> ready = null;
        for (var entry : meshes.entrySet()) {
            var mesh = entry.getValue();
            var queue = mesh.builds;
            if (queue == null || mesh.requestedGeneration < 0 || queue.distantChecks != 0) continue;
            if (mesh.uploadingFull != null && !mesh.uploadingFull.isFullyUploaded()) continue;
            if (queue.retryAfter != 0 && System.nanoTime() - queue.retryAfter < 0) continue;
            if (queue.pending.isEmpty() && (queue.changed.isEmpty() || mesh.uploadingFull != null)) continue;
            if (ready == null) ready = new ArrayList<>();
            ready.add(entry.getKey());
        }
        while (slots > 0 && ready != null && !ready.isEmpty()) {
            int index = Math.floorMod(cursor++, ready.size());
            var placement = ready.get(index);
            var mesh = meshes.get(placement);
            if (mesh != null && mesh.builds.dispatch(placement, mesh)) slots--;
            else ready.remove(index);
        }
    }

    private boolean dispatch(SchematicPlacement placement, PlacementMesh mesh) {
        int size = FastMoveConfig.BUILD_BATCH_SECTIONS.getIntegerValue();
        if (first) size = Math.min(size, 8);
        var batch = new ArrayList<Long>(size);
        var source = pending.isEmpty() ? changed : pending;
        if (source == changed && mesh.uploadingFull != null) return false;
        for (var it = source.iterator(); it.hasNext() && batch.size() < size;) {
            Long key = it.next();
            if (!building.add(key)) continue;
            batch.add(key);
            it.remove();
        }
        if (batch.isEmpty()) return false;
        first = false;
        running++;
        int generation = mesh.requestedGeneration;
        BlockPos delta = placement.getOrigin().subtract(mesh.targetBuildOrigin);
        MeshSectionBuilder.submitBatch(mesh, generation, mesh.targetAccessor, batch, delta,
                SchematicWorldHandler.getSchematicWorld(), Minecraft.getInstance().level,
                sections -> COMPLETED.add(() -> finish(placement, mesh, generation, batch, sections)));
        return true;
    }

    private void finish(SchematicPlacement placement, PlacementMesh mesh, int generation, List<Long> batch, List<PlacementMesh.CpuSection> sections) {
        running--;
        if (mesh.requestedGeneration != generation) {
            if (sections != null) sections.forEach(s -> s.layers().forEach(PlacementMesh.CpuLayer::free));
            return;
        }
        building.removeAll(batch);
        if (sections == null) {
            for (long key : batch) {
                if (!resident.contains(key)) continue;
                int attempts = failures.merge(key, 1, Integer::sum);
                if (attempts >= 3) {
                    PlacementMeshManager.fallback(placement);
                    return;
                }
                retryAfter = System.nanoTime() + attempts * 100_000_000L;
                pending.add(key);
            }
            return;
        }
        batch.forEach(failures::remove);
        if (mesh.uploadingFull != null) {
            mesh.uploadingFull.pending.addAll(sections);
        } else {
            mesh.uploadingPartials.add(new PlacementMesh.BuiltPlacementBuffer(generation, mesh.targetBuildOrigin,
                    new HashSet<>(batch), sections));
        }
    }
}
