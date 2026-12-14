package probe;

import harness.TestClient;

import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.world.SchematicWorldHandler;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class RenderProbe {
    @Unique private int phase, ticks;
    @Unique private long framesBefore;
    @Unique private static long compositeCount() throws Exception {
        return (long) Class.forName("ml.mypals.exit.impl.ExitRuntime").getMethod("compositedFrames").invoke(null);
    }

    @Unique private BlockPos origin;
    @Unique private SchematicPlacement placement;
    @Unique private Path fixture;
    @Unique private byte[] original;

    @Unique private harness.ConversionChecks conversionChecks;
    @Unique private harness.ConfigChecks configChecks;
    @Unique private harness.LoadChecks loadChecks;
    @Unique private harness.DimensionChecks dimensionChecks;
    @Unique private int profile;
    @Unique private long sampleStart, lastFrame;
    @Unique private long gcStart, peakHeap;
    @Unique private final java.util.ArrayList<Long> timings = new java.util.ArrayList<>();

    @Inject(method = "runTick", at = @At("HEAD"))
    private void benchmark(boolean tick, CallbackInfo ci) throws Exception {
        if (dimensionChecks != null) dimensionChecks.frame((Minecraft)(Object)this);
        if (conversionChecks != null) conversionChecks.frame();
        if (phase != 21) return;
        int limit = ((Minecraft)(Object)this).getFramerateLimitTracker().getFramerateLimit();
        if (limit < 260) throw new AssertionError("Unexpected FPS cap: " + limit);
        long now = System.nanoTime();
        if (lastFrame != 0) timings.add(now - lastFrame);
        else {
            sampleStart = now;
            gcStart = java.lang.management.ManagementFactory.getGarbageCollectorMXBeans().stream()
                    .mapToLong(java.lang.management.GarbageCollectorMXBean::getCollectionCount).sum();
            peakHeap = 0;
        }
        var runtime = Runtime.getRuntime();
        peakHeap = Math.max(peakHeap, runtime.totalMemory() - runtime.freeMemory());
        lastFrame = now;
        if (now - sampleStart < 10_000_000_000L) return;
        timings.sort(Long::compare);
        int n = timings.size();
        int slow = (n + 99) / 100;
        long tail = 0;
        for (int i = n - slow; i < n; i++) tail += timings.get(i);
        long gc = java.lang.management.ManagementFactory.getGarbageCollectorMXBeans().stream()
                .mapToLong(java.lang.management.GarbageCollectorMXBean::getCollectionCount).sum() - gcStart;
        System.out.printf(java.util.Locale.ROOT,
                "GRID frames=%d fps=%.2f p99_ms=%.2f low1_fps=%.2f max_ms=%.2f heap_mib=%d gc_count=%d%n",
                n, n * 1e9 / (now - sampleStart), timings.get((int)(n * .99)) / 1e6,
                slow * 1e9 / tail, timings.getLast() / 1e6, peakHeap >> 20, gc);
        TestClient.capture((Minecraft)(Object)this);
        if (profile == 0 && Boolean.getBoolean("profiles")) {
            var screen = net.minecraft.client.gui.screens.Screen.class;
            var settings = screen.cast(Class.forName("litematica.fix.FixConfigScreen").getConstructor(screen).newInstance((Object) null));
            fi.dy.masa.malilib.gui.GuiBase.openGui(settings);
            var page = settings.getClass().getDeclaredField("performance");
            page.setAccessible(true);
            page.setBoolean(settings, true);
            var preset = settings.getClass().getDeclaredMethod("applyPreset", int.class);
            preset.setAccessible(true);
            preset.invoke(settings, 2);
            if (settings.children().size() < 9) throw new AssertionError("Missing performance controls");
            var save = settings.getClass().getDeclaredMethod("save");
            save.setAccessible(true);
            save.invoke(settings);
            System.out.println("GRID profile=performance");
            profile++;
            lastFrame = 0;
            timings.clear();
            phase = 20;
            ticks = 300;
            return;
        }
        System.out.println("GRID limit=" + limit);
        phase = 22;
        ticks = 0;
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void probe(CallbackInfo ci) throws Exception {
        var mc = (Minecraft)(Object)this;
        if (conversionChecks != null) {
            conversionChecks.tick(mc);
            return;
        }
        if (dimensionChecks != null) {
            dimensionChecks.tick(mc);
            if (dimensionChecks.done) {
                dimensionChecks = null;
                loadChecks = new harness.LoadChecks(mc, Path.of(System.getProperty("grid")));
            }
            return;
        }
        if (loadChecks != null) {
            loadChecks.tick(mc);
            if (loadChecks.done) {
                loadChecks = null;
                var holder = fi.dy.masa.litematica.data.SchematicHolder.getInstance();
                for (var item : java.util.List.copyOf(holder.getAllSchematics())) holder.removeSchematic(item);
                conversionChecks = new harness.ConversionChecks();
            }
            return;
        }
        if (configChecks != null) {
            configChecks.tick();
            return;
        }
        if (phase == 0 && TestClient.screen(mc) instanceof TitleScreen && TestClient.ready(mc)) {
            phase = 1;
            if (Boolean.getBoolean("probe.restore")) {
                System.out.println("TEMPLATE opening clean copy");
                mc.createWorldOpenFlows().openWorld("probe", () -> {
                    throw new IllegalStateException("Cannot open baseline world");
                });
                return;
            }
            var config = new LevelSettings("Render probe", GameType.CREATIVE,
                    LevelSettings.DifficultySettings.DEFAULT, true, WorldDataConfiguration.DEFAULT);
            mc.createWorldOpenFlows().createFreshLevel("render-"+System.nanoTime(), config,
                    new WorldOptions(1, false, false), WorldPresets::createNormalWorldDimensions, TestClient.screen(mc));
        } else if (phase == 1 && mc.level != null && mc.player != null && ++ticks >= 60) {
            if (!Boolean.getBoolean("suite") && System.getProperty("conversionFixture") != null) {
                conversionChecks = new harness.ConversionChecks();
                return;
            }
            if (Boolean.getBoolean("configChecks")) {
                configChecks = new harness.ConfigChecks(mc);
                return;
            }
            if (System.getProperty("grid") != null) {
                var grid = Path.of(System.getProperty("grid"));
                if (Integer.getInteger("dimensionRounds", 0) > 0) {
                    dimensionChecks = new harness.DimensionChecks(mc, grid);
                    return;
                }
                if (Boolean.getBoolean("loadChecks")) {
                    loadChecks = new harness.LoadChecks(mc, grid);
                    return;
                }
                var model = LitematicaSchematic.createFromFile(grid.getParent(), grid.getFileName().toString());
                origin = new BlockPos(0, 192, 0);
                mc.getSingleplayerServer().submit(() -> {
                    var sp = mc.getSingleplayerServer().getPlayerList().getPlayers().getFirst();
                    sp.getAbilities().flying = true;
                    sp.onUpdateAbilities();
                    sp.connection.teleport(origin.getX()+0.5, 246, origin.getZ()-24.5, 0, 4);
                }).join();
                placement = SchematicPlacement.createFor(model, origin.west(128), "grid", true, true);
                DataManager.getSchematicPlacementManager().addSchematicPlacement(placement, false);
                ticks = 0;
                phase = 20;
                return;
            }
            fixture = Path.of(System.getProperty("armor.fixture"));
            original = Files.readAllBytes(fixture);
            var schematic = LitematicaSchematic.createFromFile(fixture.getParent(), fixture.getFileName().toString());
            var server = mc.getSingleplayerServer();
            origin = new BlockPos((mc.player.blockPosition().getX() & ~15)+6, 250, (mc.player.blockPosition().getZ() & ~15)+10);
            server.submit(() -> {
                var sp = server.getPlayerList().getPlayers().getFirst();
                sp.getAbilities().flying = true; sp.onUpdateAbilities();
                sp.connection.teleport(origin.getX()+2.5, 250, origin.getZ()-6.5, 0, 5);
            }).join();
            mc.debugEntries.toggleStatus(net.minecraft.client.gui.components.debug.DebugScreenEntries.ENTITY_HITBOXES);
            placement = SchematicPlacement.createFor(schematic, origin, "armor probe", true, true);
            DataManager.getSchematicPlacementManager().addSchematicPlacement(placement, false);
            ticks = 0;
            phase = 2;
        } else if (phase == 20 && ++ticks >= 400) {
            var field = Class.forName("ml.mypals.litematicafastmove.mesh.PlacementMeshManager").getDeclaredField("MESHES");
            field.setAccessible(true);
            var mesh = ((java.util.Map<?,?>) field.get(null)).get(placement);
            var active = mesh.getClass().getDeclaredField("active");
            active.setAccessible(true);
            int size = ((java.util.Map<?,?>) active.get(mesh)).size();
            int expected = harness.LoadChecks.expected(mc, placement.getOrigin());
            if (size < expected && ticks < 1600) return;
            if (size < expected || size > 1536) throw new AssertionError("Grid incomplete " + size);
            if (Boolean.getBoolean("profiles")) {
                long outlineIndices = 0;
                for (Object section : ((java.util.Map<?, ?>) active.get(mesh)).values()) {
                    var layers = section.getClass().getDeclaredMethod("layers");
                    layers.setAccessible(true);
                    for (Object layer : (java.util.List<?>) layers.invoke(section)) {
                        var overlay = layer.getClass().getDeclaredMethod("overlay");
                        overlay.setAccessible(true);
                        if (overlay.invoke(layer) instanceof Enum<?> type && type.name().equals("FAKE_OUTLINE")) {
                            var count = layer.getClass().getDeclaredMethod("indexCount");
                            count.setAccessible(true);
                            outlineIndices += (int) count.invoke(layer);
                        }
                    }
                }
                System.out.println("GRID outlineIndices=" + outlineIndices);
                var index = mesh.getClass().getDeclaredField("visibility");
                index.setAccessible(true);
                var selection = index.get(mesh);
                var list = selection.getClass().getDeclaredField("visible");
                list.setAccessible(true);
                int visible = ((java.util.List<?>) list.get(selection)).size();
                if (visible == 0) throw new AssertionError("No visible sections");
                System.out.println("GRID visible=" + visible);
            }
            System.out.println("GRID sections=" + size + " resolution=" + mc.getWindow().getWidth() + "x" + mc.getWindow().getHeight());
            phase = 21;
        } else if (phase == 22 && ++ticks >= 25) {
            mc.stop();
        } else if (phase == 2 && ++ticks >= 100) {
            var world = SchematicWorldHandler.getSchematicWorld();
            var r = fi.dy.masa.litematica.render.LitematicaRenderer.getInstance().getWorldRenderer();
            int count = 0;
            for (var e : world.getEntities().getAll()) {
                if (e instanceof net.minecraft.world.entity.decoration.ArmorStand a) {
                    count++;
                    System.out.printf("ARMOR_PROBE pos=%s invisible=%s arms=%s leg=%s empty=%s %s%n",
                        a.position(), a.isInvisible(), a.showArms(), a.getLeftLegPose(),
                        world.getChunk(a.chunkPosition().x(), a.chunkPosition().z()).isEmpty(), r.getDebugInfoEntities());
                }
            }
            if (count < 5 || r.getDebugInfoEntities().contains("E: 00/")) throw new AssertionError("Missing rendered stands: " + count + " " + r.getDebugInfoEntities());
            TestClient.capture(mc);
            ticks = 0;
            phase = 4;
        } else if (phase == 4 && ++ticks >= 40) {
            var file = Path.of(System.getProperty("move.fixture"));
            var blocks = LitematicaSchematic.createFromFile(file.getParent(), file.getFileName().toString());
            placement = SchematicPlacement.createFor(blocks, origin.below(2).west(3), "mesh test", true, true);
            DataManager.getSchematicPlacementManager().addSchematicPlacement(placement, false);
            phase = 5; ticks = 0;
        } else if (phase == 5 && ++ticks >= 100) {
            var field = Class.forName("ml.mypals.litematicafastmove.mesh.PlacementMeshManager").getDeclaredField("MESHES");
            field.setAccessible(true);
            var mesh = ((java.util.Map<?,?>) field.get(null)).get(placement);
            var active = mesh.getClass().getDeclaredField("active");
            active.setAccessible(true);
            var sections = ((java.util.Map<?,?>) active.get(mesh)).values();
            if (sections.isEmpty()) throw new AssertionError("Empty mesh");
            int overlays = 0, blocksDrawn = 0;
            for (var section : sections) {
                var layers = section.getClass().getDeclaredMethod("layers");
                layers.setAccessible(true);
                for (var layer : (java.util.List<?>) layers.invoke(section)) {
                    var overlay = layer.getClass().getDeclaredMethod("overlay");
                    overlay.setAccessible(true);
                    if (overlay.invoke(layer) != null) overlays++;
                    else blocksDrawn++;
                }
            }
            if (overlays == 0 || blocksDrawn == 0) throw new AssertionError("Missing layers");
            System.out.println("MESH_PROBE terrain=" + blocksDrawn + " overlay=" + overlays);
            TestClient.capture(mc);
            framesBefore = compositeCount();
            ticks = 0; phase = 6;
        } else if (phase == 6 && ++ticks <= 6) {
            placement.setOrigin(origin.below(2).west(3).east(ticks), System.out::println);
            if (ticks == 6) {
                var pending = Class.forName("ml.mypals.litematicafastmove.sync.PendingMoveTracker");
                if (!Boolean.TRUE.equals(pending.getMethod("hasAnyPending").invoke(null))) throw new AssertionError("No deferred move");
                ticks = 0; phase = 7;
            }
        } else if (phase == 7 && ++ticks >= 65) {
            var pending = Class.forName("ml.mypals.litematicafastmove.sync.PendingMoveTracker");
            if (Boolean.TRUE.equals(pending.getMethod("hasAnyPending").invoke(null))) throw new AssertionError("Commit timeout");
            long frames = compositeCount() - framesBefore;
            if (Boolean.getBoolean("expect.exit") && frames <= 0) throw new AssertionError("No EXIT composites");
            System.out.println("MESH_PROBE deferred six moves settled, EXIT frames=" + frames);
            TestClient.capture(mc);
            ticks = 0; phase = 11;
        } else if (phase == 11 && ++ticks >= 20) {
            var range = DataManager.getRenderLayerRange();
            range.setAxis(net.minecraft.core.Direction.Axis.Y);
            range.setLayerMode(fi.dy.masa.malilib.util.LayerMode.SINGLE_LAYER);
            range.setLayerSingle(origin.getY() - 2);
            ticks = 0; phase = 12;
        } else if (phase == 12 && ++ticks >= 40) {
            TestClient.capture(mc);
            DataManager.getRenderLayerRange().setLayerMode(fi.dy.masa.malilib.util.LayerMode.ALL);
            ticks = 0; phase = 13;
        } else if (phase == 13 && ++ticks >= 40) {
            TestClient.capture(mc);
            System.out.println("LAYER_PROBE single layer and restore captured");
            ticks = 0; phase = 8;
        } else if (phase == 8 && ++ticks >= 40) {
            if (!Arrays.equals(original, Files.readAllBytes(fixture))) throw new AssertionError("fixture changed");
            var screen = net.minecraft.client.gui.screens.Screen.class;
            var settings = screen.cast(Class.forName("litematica.fix.FixConfigScreen").getConstructor(screen).newInstance((Object) null));
            fi.dy.masa.malilib.gui.GuiBase.openGui(settings);
            phase = 9; ticks = 0;
        } else if (phase == 9 && ++ticks >= 15) {
            var settings = TestClient.screen(mc);
            if (settings == null || settings.children().size() < 8) throw new AssertionError("Missing controls");
            TestClient.capture(mc);
            var page = settings.getClass().getDeclaredField("performance");
            page.setAccessible(true);
            page.setBoolean(settings, true);
            var preset = settings.getClass().getDeclaredMethod("applyPreset", int.class);
            preset.setAccessible(true);
            for (int i : new int[]{1, 2, 3, 0}) preset.invoke(settings, i);
            ticks = 0; phase = 14;
        } else if (phase == 14 && ++ticks >= 15) {
            var settings = TestClient.screen(mc);
            if (settings.children().size() != 9) throw new AssertionError("Performance page");
            TestClient.capture(mc);
            var save = settings.getClass().getDeclaredMethod("save");
            save.setAccessible(true);
            save.invoke(settings);
            if (TestClient.screen(mc) != null) throw new AssertionError("Settings did not close");
            System.out.println("SETTINGS_PROBE opened and saved");
            phase = 10; ticks = 0;
        } else if (phase == 10 && ++ticks >= 20) {
            if (Boolean.getBoolean("configAfterRender")) {
                configChecks = new harness.ConfigChecks(mc);
            } else mc.stop();
        }
    }
}

