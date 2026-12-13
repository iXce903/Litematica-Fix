package ml.mypals.litematicafastmove.mesh;

import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import ml.mypals.litematicafastmove.mixin.FrustumAccessor;
import ml.mypals.litematicafastmove.sync.PendingMoveTracker;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.*;

/** Render-thread index of 4x4x4 section regions, owned by one mesh. */
final class SectionVisibility {
    private static final class Region {
        final int x, y, z;
        final Map<Long, PlacementMesh.GpuSection> sections = new LinkedHashMap<>();

        Region(BlockPos pos) {
            x = pos.getX() & ~63;
            y = pos.getY() & ~63;
            z = pos.getZ() & ~63;
        }
    }

    record Visible(PlacementMesh.GpuSection section, Vector3f offset, double distanceSq) {}
    private final Map<Long, Region> regions = new LinkedHashMap<>();
    private final List<Visible> visible = new ArrayList<>();
    private final Matrix4f projection = new Matrix4f();
    private View cached;
    private record View(double x, double y, double z, double fx, double fy, double fz,
                        BlockPos delta, Vec3 lag, int radius, LayerRangeClip.Range range,
                        Object accessor, boolean sameBuild, boolean hasFrustum) {}

    private static long key(BlockPos p) {
        return SectionPos.asLong(p.getX() >> 6, p.getY() >> 6, p.getZ() >> 6);
    }

    void clear() {
        regions.clear();
        visible.clear();
        cached = null;
    }

    void add(PlacementMesh.GpuSection section) {
        regions.computeIfAbsent(key(section.origin()), k -> new Region(section.origin()))
                .sections.put(section.key(), section);
        cached = null;
    }

    void remove(PlacementMesh.GpuSection section) {
        long key = key(section.origin());
        Region region = regions.get(key);
        region.sections.remove(section.key());
        if (region.sections.isEmpty()) regions.remove(key);
        visible.clear();
        cached = null;
    }

    List<Visible> select(SchematicPlacement placement, PlacementMesh mesh, Frustum fr,
                         double x, double y, double z, BlockPos delta, Vec3 lag, int radius,
                         LayerRangeClip.Range range, boolean requestClips) {
        var accessor = mesh.targetAccessor;
        boolean same = accessor != null && mesh.activeBuildOrigin.equals(mesh.targetBuildOrigin);
        var view = new View(x, y, z, fr == null ? 0 : fr.getCamX(), fr == null ? 0 : fr.getCamY(),
                fr == null ? 0 : fr.getCamZ(), delta, lag, radius, range, accessor, same, fr != null);
        Matrix4f matrix = fr == null ? null : ((FrustumAccessor) fr).litematicaFix$matrix();
        if (view.equals(cached) && (matrix == null || projection.equals(matrix))) return visible;

        cached = view;
        if (matrix != null) projection.set(matrix);
        visible.clear();
        double dx = delta.getX() + lag.x, dy = delta.getY() + lag.y, dz = delta.getZ() + lag.z;
        double limit = (double) radius * radius;
        boolean rebuild = requestClips && same && mesh.uploadingFull == null && PendingMoveTracker.get(placement) == null;
        Set<Long> clips = null;
        for (Region region : regions.values()) {
            double rx = region.x + dx, ry = region.y + dy, rz = region.z + dz;
            double nearX = Math.max(0, Math.abs(rx + 32 - x) - 32);
            double nearZ = Math.max(0, Math.abs(rz + 32 - z) - 32);
            if (nearX * nearX + nearZ * nearZ > limit) continue;
            if (fr != null && !fr.isVisible(new AABB(rx, ry, rz, rx + 64, ry + 64, rz + 64))) continue;

            for (var section : region.sections.values()) {
                BlockPos origin = section.origin();
                double wx = origin.getX() + dx, wy = origin.getY() + dy, wz = origin.getZ() + dz;
                double cx = wx + 8 - x, cz = wz + 8 - z;
                if (cx * cx + cz * cz > limit) continue;
                if (fr != null && !fr.isVisible(new AABB(wx, wy, wz, wx + 16, wy + 16, wz + 16))) continue;
                if (same && (range != null || section.clip() != null)) {
                    var required = LayerRangeClip.compute(range, accessor.minPos, accessor.maxPos, origin, delta);
                    if (required != null && required.isEmpty()) continue;
                    if (!Objects.equals(required, section.clip()) && (section.hasBlocks() || !section.layers().isEmpty())) {
                        // An overlay pass or a pending move cannot schedule a rebuild. Retry on the next terrain pass.
                        cached = null;
                        if (rebuild && mesh.clipRebuildPending.add(section.key())) {
                            if (clips == null) clips = new HashSet<>();
                            clips.add(section.key());
                        }
                    }
                }
                if (section.layers().isEmpty()) continue;
                double cy = wy + 8 - y;
                visible.add(new Visible(section, new Vector3f((float)(wx-x), (float)(wy-y), (float)(wz-z)),
                        cx * cx + cy * cy + cz * cz));
            }
        }
        // Preserve the terrain renderer's near-first ordering until the view changes.
        visible.sort(Comparator.comparingDouble(Visible::distanceSq));
        if (clips != null) PlacementMeshManager.requestPartialBuild(placement, mesh, clips);
        return visible;
    }
}
