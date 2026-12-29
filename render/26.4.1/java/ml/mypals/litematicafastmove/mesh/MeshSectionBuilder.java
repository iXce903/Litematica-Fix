package ml.mypals.litematicafastmove.mesh;

import fi.dy.masa.litematica.render.schematic.buffers.BufferBuilderSchematic;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.litematica.render.schematic.block.BlockModelCacheSchematic;
import fi.dy.masa.litematica.render.schematic.block.BlockModelRendererSchematic;
import fi.dy.masa.litematica.render.schematic.block.FluidModelRendererSchematic;
import fi.dy.masa.litematica.render.schematic.block.IBlockOutputSchematic;
import fi.dy.masa.litematica.render.schematic.overlay.OverlayRenderType;
import fi.dy.masa.litematica.world.WorldSchematic;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import ml.mypals.litematicafastmove.LitematicaFastMove;
import ml.mypals.litematicafastmove.access.PlacementBlockAccessor;
import ml.mypals.litematicafastmove.config.FastMoveConfig;
import ml.mypals.litematicafastmove.config.ThreadPools;
import ml.mypals.litematicafastmove.mixin.BlockModelCacheSchematicAccessor;
import ml.mypals.litematicafastmove.render.SchematicExit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class MeshSectionBuilder {
    private static final class MeshBuilderThread extends Thread {
        MeshBuilderThread(Runnable r) {
            super(r, "LFMMeshBuilder");
            this.setDaemon(true);
            this.setPriority(Thread.NORM_PRIORITY - 1);
        }
    }

    private static final ThreadPoolExecutor BUILDER = (ThreadPoolExecutor) Executors.newFixedThreadPool(
            FastMoveConfig.meshBuilderThreads(), MeshBuilderThread::new);

    public static void applyThreadCount() {
        ThreadPools.resize(BUILDER, FastMoveConfig.meshBuilderThreads());
    }

    private MeshSectionBuilder() {}

    public static boolean isBuilderThread() {
        return Thread.currentThread() instanceof MeshBuilderThread;
    }

    static Vec3 cameraPosition() {
        var client = Minecraft.getInstance();
        var camera = client.gameRenderer.mainCamera();
        if (camera.isInitialized() && camera.entity() != null && camera.entity().level() == client.level) {
            return camera.position();
        }
        return client.player.position();
    }

    static void submitBatch(PlacementMesh mesh, int generation, PlacementBlockAccessor accessor,
                            List<Long> batch, BlockPos clientDelta, WorldSchematic world, ClientLevel clientLevel,
                            Consumer<List<PlacementMesh.CpuSection>> onBuilt) {
        var range = LayerRangeClip.snapshot();
        var camera = cameraPosition();
        BUILDER.execute(() -> {
            List<PlacementMesh.CpuSection> sections = null;
            try {
                if (mesh.requestedGeneration != generation) return;
                List<List<PlacementMesh.CpuSection>> built = new ArrayList<>(1);
                SchematicExit.plainFormat(() -> built.add(
                        build(mesh, generation, accessor, batch, clientDelta, range, camera, world, clientLevel)));
                sections = built.getFirst();
            } catch (Throwable e) {
                LitematicaFastMove.LOGGER.error("Failed to build mesh for '{}'", accessor.placement.getName(), e);
            } finally {
                onBuilt.accept(sections);
            }
        });
    }

    private static List<PlacementMesh.CpuSection> build(PlacementMesh mesh, int generation, PlacementBlockAccessor accessor,
                                                        List<Long> sectionKeys, BlockPos clientDelta,
                                                        LayerRangeClip.Range range, Vec3 camera,
                                                        WorldSchematic world, ClientLevel clientLevel) {
        BlockPos min = accessor.minPos;
        BlockPos max = accessor.maxPos;

        List<PlacementMesh.CpuSection> sections = new ArrayList<>();
        DetachedBlockView view = new DetachedBlockView(accessor, world, clientLevel);
        EnumMap<ChunkSectionLayer, ByteBufferBuilder> allocators = new EnumMap<>(ChunkSectionLayer.class);
        EnumMap<ChunkSectionLayer, BufferBuilderSchematic> builders = new EnumMap<>(ChunkSectionLayer.class);


        Direction.Axis clipAxis = range != null ? range.axis() : null;
        int clipMin = Integer.MIN_VALUE, clipMax = Integer.MAX_VALUE;
        if (range != null) {
            int d = clipAxis.choose(clientDelta.getX(), clientDelta.getY(), clientDelta.getZ());
            clipMin = range.min() - d;
            clipMax = range.max() - d;
            view.setClip(clipAxis, clipMin, clipMax);
        }

        BlockModelRendererSchematic blockRenderer = new BlockModelRendererSchematic();
        blockRenderer.toggleAO(true);
        blockRenderer.toggleCulling(true);
        blockRenderer.reload();
        FluidModelRendererSchematic fluidRenderer = new FluidModelRendererSchematic(
                ((BlockModelCacheSchematicAccessor) BlockModelCacheSchematic.INSTANCE).litematicafastmove$fluidStateModelSet());

        boolean translucent = Configs.Visuals.RENDER_BLOCKS_AS_TRANSLUCENT.getBooleanValue();
        boolean renderFluids = Configs.Visuals.ENABLE_SCHEMATIC_FLUIDS.getBooleanValue();
        boolean renderColliding = Configs.Visuals.RENDER_COLLIDING_SCHEMATIC_BLOCKS.getBooleanValue();

        fi.dy.masa.litematica.render.schematic.block.IFluidOutputSchematic fluidOutput = layer -> builder(builders, allocators, layer);
        IBlockOutputSchematic blockOutput = (bx, by, bz, quad, inst) ->
                builder(builders, allocators, translucent ? ChunkSectionLayer.TRANSLUCENT : quad.materialInfo().layer())
                        .putBlockBakedQuad(bx, by, bz, quad, inst);

        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos clientPos = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos overlayClientPos = new BlockPos.MutableBlockPos();

        EnumMap<OverlayRenderType, ByteBufferBuilder> overlayAllocators = new EnumMap<>(OverlayRenderType.class);
        EnumMap<OverlayRenderType, BufferBuilderSchematic> overlayBuilders = new EnumMap<>(OverlayRenderType.class);
        OverlayMeshBuilder overlay = OverlayMeshBuilder.isEnabled()
                ? new OverlayMeshBuilder(view,
                        p -> clientLevel.getBlockState(overlayClientPos.setWithOffset(p, clientDelta)),
                        type -> overlayBuilders.computeIfAbsent(type, t -> new BufferBuilderSchematic(
                                overlayAllocators.computeIfAbsent(t, k -> new ByteBufferBuilder(256 * 1024)),
                                t.topology(), t.vertexFormat())))
                : null;

        // Copies are owned by this batch until it successfully returns them to the uploader.
        List<ByteBuffer> owned = new ArrayList<>();
        try (var sortAllocator = new ByteBufferBuilder(64 * 1024)) {
            blockRenderer.enableCache();
            for (long key : sectionKeys) {
                if (mesh.requestedGeneration != generation) {
                    owned.forEach(MemoryUtil::memFree);
                    owned.clear();
                    return null;
                }

                int sx = SectionPos.x(key), sy = SectionPos.y(key), sz = SectionPos.z(key);
                BlockPos sectionOrigin = new BlockPos(sx << 4, sy << 4, sz << 4);
                int x0 = Math.max(sx << 4, min.getX()), x1 = Math.min((sx << 4) + 15, max.getX());
                int y0 = Math.max(sy << 4, min.getY()), y1 = Math.min((sy << 4) + 15, max.getY());
                int z0 = Math.max(sz << 4, min.getZ()), z1 = Math.min((sz << 4) + 15, max.getZ());
                PlacementMesh.Clip clip = LayerRangeClip.compute(range, min, max, sectionOrigin, clientDelta);
                List<PlacementMesh.CpuLayer> layers = new ArrayList<>();
                LongArrayList blockEntities = new LongArrayList();

                boolean hasSchematicBlocks = view.loadSection(sx, sy, sz);
                boolean hasBlocks = view.hasUnclippedBlocks();
                boolean clippedAway = clip != null && clip.isEmpty();
                boolean clientEmpty = ClientRegions.isSectionEmpty(clientLevel, min, max, key, clientDelta);
                // 投影这里全是空气时只可能出现 overlay 的"多余方块"，客户端对应区域也为空就跳过
                boolean scan = !clippedAway && (hasSchematicBlocks || (overlay != null && !clientEmpty));

                if (scan) {
                    for (int y = y0; y <= y1; y++) {
                        for (int z = z0; z <= z1; z++) {
                            for (int x = x0; x <= x1; x++) {
                                if (clipAxis != null) {
                                    int v = clipAxis.choose(x, y, z);
                                    if (v < clipMin || v > clipMax) continue;
                                }

                                pos.set(x, y, z);
                                BlockState state = view.getBlockState(pos);
                                clientPos.setWithOffset(pos, clientDelta);
                                BlockState clientState = clientLevel.getBlockState(clientPos);
                                boolean schematicAir = state.isAir();
                                boolean clientAir = clientState.isAir();

                                if (schematicAir && (clientAir || !accessor.isInAnyRegion(x, y, z))) continue;

                                boolean missing = false;
                                if (!schematicAir && (clientAir || (renderColliding && clientState != state))) {
                                    tessellate(view, state, pos, blockRenderer, fluidRenderer, blockOutput, fluidOutput, renderFluids);
                                    if (state.hasBlockEntity()) {
                                        blockEntities.add(BlockPos.asLong(x, y, z));
                                    }
                                    missing = clientAir && state.getRenderShape() == RenderShape.MODEL;
                                }

                                if (overlay != null) {
                                    try {
                                        overlay.addOverlay(pos, state, clientState, missing);
                                    } catch (Throwable e) {
                                        LitematicaFastMove.LOGGER.debug("Failed to build overlay at {}", pos.toShortString(), e);
                                    }
                                }
                            }
                        }
                    }

                    for (Map.Entry<ChunkSectionLayer, BufferBuilderSchematic> entry : builders.entrySet()) {
                        var meshData = entry.getValue().buildSchematicMesh();
                        if (meshData == null) continue;

                        ByteBuffer indices = null;
                        MeshData.SortState sortState = null;
                        if (entry.getKey().translucent()) {
                            sortState = meshData.sortQuadsSchematic(sortAllocator, VertexSorting.byDistance(
                                    (float) (camera.x - sectionOrigin.getX() - clientDelta.getX()),
                                    (float) (camera.y - sectionOrigin.getY() - clientDelta.getY()),
                                    (float) (camera.z - sectionOrigin.getZ() - clientDelta.getZ())));
                            if (sortState != null && meshData.indexBuffer() != null) {
                                indices = copy(owned, Objects.requireNonNull(meshData.indexBuffer()));
                            } else {
                                sortState = null;
                            }
                        }

                        ByteBuffer vertices = copy(owned, meshData.vertexBuffer());
                        layers.add(new PlacementMesh.CpuLayer(entry.getKey(), null, vertices,
                                meshData.drawState().indexCount(), indices, sortState != null ? sortState.indexType() : null, sortState, hash(vertices)));
                        meshData.close();
                    }
                    if (overlay != null) overlay.flushOutlines();
                    for (Map.Entry<OverlayRenderType, BufferBuilderSchematic> entry : overlayBuilders.entrySet()) {
                        var meshData = entry.getValue().buildSchematicMesh();
                        if (meshData != null) {
                            ByteBuffer vertices = copy(owned, meshData.vertexBuffer());
                            layers.add(new PlacementMesh.CpuLayer(null, entry.getKey(), vertices,
                                    meshData.drawState().indexCount(), null, null, null, hash(vertices)));
                            meshData.close();
                        }
                    }
                    builders.clear();
                    overlayBuilders.clear();
                    allocators.values().forEach(ByteBufferBuilder::clear);
                    overlayAllocators.values().forEach(ByteBufferBuilder::clear);
                    sortAllocator.clear();
                }

                // The batch keys also cover empty sections, so applying it clears removed blocks.
                if (hasBlocks || !layers.isEmpty()) {
                    sections.add(new PlacementMesh.CpuSection(key, sectionOrigin, hasBlocks, clientEmpty, clip, layers, blockEntities.toLongArray()));
                }
            }
        } catch (Throwable error) {
            owned.forEach(MemoryUtil::memFree);
            throw error;
        } finally {
            blockRenderer.disableCache();
            allocators.values().forEach(ByteBufferBuilder::close);
            overlayAllocators.values().forEach(ByteBufferBuilder::close);
        }

        return sections;
    }

    private static void tessellate(DetachedBlockView view, BlockState state, BlockPos pos,
                                   BlockModelRendererSchematic blockRenderer, FluidModelRendererSchematic fluidRenderer,
                                   IBlockOutputSchematic blockOutput, fi.dy.masa.litematica.render.schematic.block.IFluidOutputSchematic fluidOutput, boolean renderFluids) {
        try {
            FluidState fluidState = state.getFluidState();
            if (renderFluids && !fluidState.isEmpty()) {
                fluidRenderer.tesselateSchematic(view, pos, fluidOutput, state, fluidState);
            }

            if (state.getRenderShape() == RenderShape.MODEL) {
                BlockStateModel model = BlockModelCacheSchematic.INSTANCE.fetchBlockStateModel(state);
                if (model != null) {
                    Vec3 offset = new Vec3(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15);
                    blockRenderer.tessellateBlock(view, state, pos, offset, model, state.getSeed(pos), blockOutput);
                }
            }
        } catch (Throwable e) {
            LitematicaFastMove.LOGGER.debug("Failed to tessellate {} at {}", state, pos.toShortString(), e);
        }
    }

    private static BufferBuilderSchematic builder(EnumMap<ChunkSectionLayer, BufferBuilderSchematic> builders,
                                         EnumMap<ChunkSectionLayer, ByteBufferBuilder> allocators, ChunkSectionLayer layer) {
        return builders.computeIfAbsent(layer, l -> new BufferBuilderSchematic(
                allocators.computeIfAbsent(l, k -> new ByteBufferBuilder(k.bufferSize())),
                PrimitiveTopology.QUADS, com.mojang.blaze3d.vertex.DefaultVertexFormat.BLOCK));
    }

    private static ByteBuffer copy(List<ByteBuffer> owned, ByteBuffer source) {
        ByteBuffer copy = MemoryUtil.memAlloc(source.remaining());
        owned.add(copy);
        copy.put(source.duplicate());
        copy.flip();
        return copy;
    }

    // 64 位内容哈希，用于判断重建后的网格是否与旧网格相同
    private static long hash(ByteBuffer buffer) {
        ByteBuffer b = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        int end = b.limit();
        long h = 0x9E3779B97F4A7C15L ^ (b.remaining() * 0xC2B2AE3D27D4EB4FL);
        int i = b.position();
        for (; i + 8 <= end; i += 8) {
            h ^= Long.rotateLeft(b.getLong(i) * 0xC2B2AE3D27D4EB4FL, 31) * 0x9E3779B97F4A7C15L;
            h = Long.rotateLeft(h, 27) * 0x9E3779B97F4A7C15L + 0x85EBCA77C2B2AE63L;
        }
        for (; i < end; i++) {
            h ^= (b.get(i) & 0xFFL) * 0x27D4EB2F165667C5L;
            h = Long.rotateLeft(h, 11) * 0x9E3779B97F4A7C15L;
        }
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        return h;
    }
}
