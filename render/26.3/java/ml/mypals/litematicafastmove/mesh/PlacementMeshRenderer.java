package ml.mypals.litematicafastmove.mesh;

import com.llamalad7.mixinextras.sugar.ref.LocalIntRef;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.litematica.config.Hotkeys;
import fi.dy.masa.litematica.render.schematic.OverlayRenderType;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import ml.mypals.litematicafastmove.sync.MoveInterpolator;
import ml.mypals.litematicafastmove.config.FastMoveConfig;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.DynamicGpuData;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.joml.Vector4fc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;

public final class PlacementMeshRenderer {
    private record TranslucentDraw(double distanceSq, PlacementMesh.GpuLayer layer, Vector3f offset, int slot) {}

    private static volatile Frustum frustum;

    private PlacementMeshRenderer() {}

    public static void captureFrustum(Frustum value) {
        frustum = value;
    }

    public static boolean appendDraws(Map<ChunkSectionLayer, List<RenderPass.Draw<GpuBufferSlice[]>>> renderMap,
                                      List<DynamicGpuData.Transform> transforms,
                                      Matrix4fc modelView, Vector4fc colorModulator, Matrix4fc textureMatrix,
                                      double cameraX, double cameraY, double cameraZ,
                                      LocalIntRef maxIndexCount) {
        MeshUploader.processQueues();
        if (PlacementMeshManager.meshes().isEmpty()) return false;
        MoveInterpolator.update();

        int initial = transforms.size();
        TranslucentSorter sorter = TranslucentSorter.forFrame();
        List<TranslucentDraw> translucentDraws = new ArrayList<>();

        forEachVisibleSection(cameraX, cameraY, cameraZ, true, visible -> {
            Vector3f offset = visible.offset();
            int slot = -1;
            for (var layer : visible.section().layers()) {
                if (layer.layer() == null || layer.vertexBuffer().isClosed()) continue;
                // All terrain layers of a section share the same dynamic uniform.
                if (slot < 0) {
                    slot = transforms.size();
                    transforms.add(new DynamicGpuData.Transform(modelView, colorModulator, offset, textureMatrix));
                }
                if (layer.sort() != null) {
                    translucentDraws.add(new TranslucentDraw(visible.distanceSq(), layer, offset, slot));
                } else {
                    addDraw(renderMap, maxIndexCount, layer, slot);
                }
            }
        });

        if (PlacementMeshManager.meshes().size() > 1)
            translucentDraws.sort(Comparator.comparingDouble(TranslucentDraw::distanceSq));
        for (var draw : translucentDraws) {
            Vector3f pos = draw.offset();
            sorter.maybeResort(draw.layer(), -pos.x, -pos.y, -pos.z);
            addDraw(renderMap, maxIndexCount, draw.layer(), draw.slot());
        }
        return transforms.size() != initial;
    }

    private static void addDraw(Map<ChunkSectionLayer, List<RenderPass.Draw<GpuBufferSlice[]>>> renderMap,
                                LocalIntRef maxIndexCount, PlacementMesh.GpuLayer layer, int slot) {
        renderMap.get(layer.layer()).add(new RenderPass.Draw<>(0, layer.vertexBuffer(), layer.indexBuffer(),
        layer.indexType(), 0, layer.indexCount(), 0, (slices, uploader) -> uploader.setUniform("DynamicTransforms", slices[slot])));

        if (layer.indexBuffer() == null && layer.indexCount() > maxIndexCount.get()) {
            maxIndexCount.set(layer.indexCount());
        }
    }

    public static void drawOverlays(OverlayRenderType type, Camera camera) {
        if (PlacementMeshManager.meshes().isEmpty()) return;

        int distance = (type == OverlayRenderType.QUAD ? FastMoveConfig.FACES : FastMoveConfig.LINES).getIntegerValue();
        if (distance < 0) return;
        Vec3 cameraPos = camera.position();
        Vector3f zero = new Vector3f();
        Matrix4f viewMatrix = RenderSystem.getModelViewMatrixCopy();
        Vector4f colorModulator = new Vector4f(1f, 1f, 1f, 1f);
        Matrix4f textureMatrix = new Matrix4f();
        List<RenderPass.Draw<GpuBufferSlice[]>> draws = new ArrayList<>();
        List<DynamicGpuData.Transform> transforms = new ArrayList<>();
        int[] maxIndexCount = {0};

        forEachVisibleSection(cameraPos.x, cameraPos.y, cameraPos.z, false, visible -> {
            Vector3f offset = visible.offset();
            if (!FastMoveConfig.within(distance, offset.x + 8, offset.z + 8)) return;
            for (var layer : visible.section().layers()) {
                if (layer.overlay() != type || layer.indexCount() <= 0 || layer.vertexBuffer().isClosed()) continue;

                final int slot = transforms.size();
                Matrix4f modelView = new Matrix4f(viewMatrix).translate(offset);
                transforms.add(new DynamicGpuData.Transform(modelView, colorModulator, zero, textureMatrix));
                draws.add(new RenderPass.Draw<>(0, layer.vertexBuffer(), null, null, 0, layer.indexCount(), 0,
                        (slices, uploader) -> uploader.setUniform("DynamicTransforms", slices[slot])));
                maxIndexCount[0] = Math.max(maxIndexCount[0], layer.indexCount());
            }
        });

        if (draws.isEmpty()) return;

        boolean renderThrough = Configs.Visuals.SCHEMATIC_OVERLAY_RENDER_THROUGH.getBooleanValue() ||
                                Hotkeys.RENDER_OVERLAY_THROUGH_BLOCKS.getKeybind().isKeybindHeld();
        RenderPipeline pipeline = renderThrough ? type.renderThrough() : type.pipeline();
        RenderTarget target = Minecraft.getInstance().gameRenderer.mainRenderTarget();
        GpuTextureView colorTexture = target.getColorTextureView();
        GpuTextureView depthTexture = target.getDepthTextureView();
        RenderSystem.AutoStorageIndexBuffer autoStorageIndexBuffer = RenderSystem.getSequentialBuffer(type.topology());
        GpuBufferSlice[] slices = RenderSystem.getDynamicUniforms().writeTransforms(transforms.toArray(new DynamicGpuData.Transform[0]));

        assert colorTexture != null;
        try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                () -> "litematicafastmove:placement_overlay", colorTexture, Optional.empty(), depthTexture, OptionalDouble.empty())) {
            pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline));
            RenderSystem.bindDefaultUniforms(pass);
            pass.drawMultipleIndexed(draws, autoStorageIndexBuffer.getBuffer(maxIndexCount[0]), autoStorageIndexBuffer.type(),
                    List.of("DynamicTransforms"), slices);
        }
    }

    private static void forEachVisibleSection(double cameraX, double cameraY, double cameraZ, boolean requestClipRebuilds, java.util.function.Consumer<SectionVisibility.Visible> visitor) {
        LayerRangeClip.Range range = LayerRangeClip.snapshot();
        Frustum fr = frustum;
        int renderDistance = (Minecraft.getInstance().options.getEffectiveRenderDistance() + 2) * 16;
        int cap = FastMoveConfig.BLOCKS.getIntegerValue();
        if (cap > 0) renderDistance = Math.min(renderDistance, cap * 16);

        for (var entry : PlacementMeshManager.meshes().entrySet()) {
            SchematicPlacement placement = entry.getKey();
            PlacementMesh mesh = entry.getValue();
            if (mesh.active.isEmpty() || !placement.isEnabled() || !placement.isRenderingEnabled()) continue;
            BlockPos delta = placement.getOrigin().subtract(mesh.activeBuildOrigin);
            mesh.visibility.select(placement, mesh, fr, cameraX, cameraY, cameraZ, delta,
                    MoveInterpolator.getLag(placement), renderDistance, range, requestClipRebuilds).forEach(visitor);
        }
    }
}
