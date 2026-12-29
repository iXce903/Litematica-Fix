package ml.mypals.litematicafastmove.mesh;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.litematica.config.Hotkeys;
import fi.dy.masa.litematica.render.schematic.overlay.OverlayRenderType;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import ml.mypals.litematicafastmove.sync.MoveInterpolator;
import ml.mypals.litematicafastmove.config.FastMoveConfig;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.DynamicGpuData;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

public final class PlacementMeshRenderer {
    private record TranslucentDraw(double distanceSq, PlacementMesh.GpuLayer layer, Vector3f offset, int slot) {}

    private static volatile Frustum frustum;

    private PlacementMeshRenderer() {}

    public static void captureFrustum(Frustum value) {
        frustum = value;
    }

    public static void drawTerrain(fi.dy.masa.litematica.render.IWorldSchematicRenderer renderer,
                                   RenderTarget target, net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup group) {
        MeshUploader.processQueues();
        if (PlacementMeshManager.meshes().isEmpty()) return;
        MoveInterpolator.update();
        var mc = Minecraft.getInstance();
        var camera = mc.gameRenderer.mainCamera().position();
        var atlas = mc.getTextureManager().getTexture(net.minecraft.client.renderer.texture.TextureAtlas.LOCATION_BLOCKS).textureView();
        var sorter = TranslucentSorter.forFrame();
        var view = RenderSystem.getModelViewMatrixCopy();
        boolean translucent = Configs.Visuals.RENDER_BLOCKS_AS_TRANSLUCENT.getBooleanValue();
        var color = new Vector4f(1, 1, 1, translucent ? (float) Configs.Visuals.GHOST_BLOCK_ALPHA.getDoubleValue() : 1);
        var uniform = renderer.getLegacyTerrainFixUniform();
        uniform.updateBuffer(atlas.getWidth(0), atlas.getHeight(0), 1);
        for (var type : group.layers()) {
            var draws = new ArrayList<TranslucentDraw>();
            var transforms = new ArrayList<DynamicGpuData.Transform>();
            forEachVisibleSection(camera.x, camera.y, camera.z, true, visible -> {
                for (var layer : visible.section().layers()) {
                    if (layer.layer() != type || layer.vertexBuffer().isClosed()) continue;
                    var pos = visible.offset();
                    if (layer.sort() != null) sorter.maybeResort(layer, -pos.x, -pos.y, -pos.z);
                    draws.add(new TranslucentDraw(visible.distanceSq(), layer, pos, transforms.size()));
                    transforms.add(new DynamicGpuData.Transform(view, color, pos, new Matrix4f()));
                }
            });
            if (draws.isEmpty()) continue;
            if (type.translucent()) draws.sort(Comparator.comparingDouble(TranslucentDraw::distanceSq).reversed());
            var slices = RenderSystem.getDynamicUniforms().writeTransforms(transforms.toArray(new DynamicGpuData.Transform[0]));
            var pipeline = fi.dy.masa.litematica.render.schematic.chunk.ChunkRenderLayers.getPipeline(type, translucent,
                    Configs.Visuals.RENDER_COLLIDING_SCHEMATIC_BLOCKS.getBooleanValue());
            var auto = RenderSystem.getSequentialBuffer(com.mojang.renderpearl.api.pipeline.PrimitiveTopology.QUADS);
            var indices = auto.getBuffer(draws.stream().mapToInt(d -> d.layer.indexCount()).max().orElseThrow());
            try (var pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                    () -> "placement terrain", net.minecraft.client.renderer.RenderPassLayouts.COLOR_DEPTH,
                    target.getColorTextureView(), Optional.empty(), target.getDepthTextureView(), OptionalDouble.empty())) {
                pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, pass.activeSubpass()));
                RenderSystem.bindDefaultUniforms(pass);
                pass.setUniform("LegacyTerrainFix", uniform.getCurrentBufferSlice());
                pass.setUniform("Sampler0", atlas, renderer.getGpuSampler());
                pass.setUniform("Sampler2", mc.gameRenderer.lightmap(), RenderSystem.getSamplerCache()
                        .getClampToEdge(com.mojang.renderpearl.api.textures.FilterMode.LINEAR));
                for (var draw : draws) {
                    var layer = draw.layer;
                    pass.setUniform("DynamicTransforms", slices[draw.slot]);
                    pass.setVertexBuffer(0, layer.vertexBuffer().slice());
                    if (layer.indexBuffer() == null) pass.setIndexBuffer(indices, auto.type());
                    else pass.setIndexBuffer(layer.indexBuffer(), layer.indexType());
                    pass.drawIndexed(layer.indexCount(), 1, 0, 0, 0);
                }
            }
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
        List<PlacementMesh.GpuLayer> draws = new ArrayList<>();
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
                draws.add(layer);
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

        var indices = autoStorageIndexBuffer.getBuffer(maxIndexCount[0]);
        try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                () -> "litematicafastmove:placement_overlay", net.minecraft.client.renderer.RenderPassLayouts.COLOR_DEPTH, colorTexture, Optional.empty(), depthTexture, OptionalDouble.empty())) {
            pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, pass.activeSubpass()));
            RenderSystem.bindDefaultUniforms(pass);
            pass.setIndexBuffer(indices, autoStorageIndexBuffer.type());
            for (int i = 0; i < draws.size(); i++) {
                var layer = draws.get(i);
                pass.setUniform("DynamicTransforms", slices[i]);
                pass.setVertexBuffer(0, layer.vertexBuffer().slice());
                pass.drawIndexed(layer.indexCount(), 1, 0, 0, 0);
            }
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
