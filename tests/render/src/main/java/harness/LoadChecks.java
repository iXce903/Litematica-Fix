package harness;

import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.world.SchematicWorldHandler;
import fi.dy.masa.malilib.util.data.tag.util.DataFileUtils;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

/** Observe a remote placement before and after a real dimension round trip. */
public final class LoadChecks {
    private static final boolean LEGACY = Boolean.getBoolean("legacyLoad");
    private final BlockPos far = new BlockPos(10000, 192, 0);
    private final BlockPos fullLoad = new BlockPos(30000, 192, 0);
    private final BlockPos spawn;
    private long start;
    private boolean firstVisible;
    private final BlockPos near = new BlockPos(10144, 192, 160);
    private int generation;
    private final Path grid;
    private int phase, ticks, samples;
    public boolean done;
    private static final boolean WINDOWED = windowed();

    private static boolean windowed() {
        try {
            Class.forName("ml.mypals.litematicafastmove.mesh.SectionWindow");
            return true;
        } catch (ClassNotFoundException oldBuild) {
            return false;
        }
    }

    public static int expected(Minecraft mc, BlockPos origin) {
        if (!WINDOWED) return 1536;
        int count = 0;
        int cx = mc.player.blockPosition().getX() >> 4, cz = mc.player.blockPosition().getZ() >> 4;
        for (int x = 0; x < 16; x++)
            for (int z = 0; z < 16; z++)
                if (Math.hypot((origin.getX() >> 4) + x - cx, (origin.getZ() >> 4) + z - cz)
                        <= mc.options.getEffectiveRenderDistance() + 5) count += 6;
        return count;
    }


    public LoadChecks(Minecraft mc, Path grid) throws Exception {
        this.grid = grid;
        spawn = mc.player.blockPosition();
        start = System.nanoTime();
        var model = LitematicaSchematic.createFromFile(grid.getParent(), grid.getFileName().toString());
        long loaded = System.nanoTime();
        var placement = SchematicPlacement.createFor(model, far, "far-grid", true, true);
        DataManager.getSchematicPlacementManager().addSchematicPlacement(placement, false);
        System.out.println("LOAD_PROBE read_ms=" + (loaded - start) / 1e6 + " create_add_ms="
                + (System.nanoTime() - loaded) / 1e6 + " spawn=" + spawn + " origin=" + far);
    }

    private static Object field(Class<?> type, Object owner, String name) throws Exception {
        var field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }

    public void tick(Minecraft mc) throws Exception {
        if (++ticks > 1800) throw new AssertionError("Timeout at load stage " + phase);
        if (mc.level == null || mc.player == null || TestClient.screen(mc) != null) return;
        if (phase >= 11) {
            checkFileReturn(mc);
            return;
        }
        if (phase == 1) {
            if (mc.level.dimension() != Level.NETHER) return;
            if (!DataManager.getSchematicPlacementManager().getAllSchematicsPlacements().isEmpty())
                throw new AssertionError("Placement leaked across dimensions");
            phase = 2;
            ticks = 0;
        } else if (phase == 2) {
            if (ticks < 50) return;
            start = System.nanoTime();
            mc.player.connection.sendCommand("execute in minecraft:overworld run tp @s "
                    + spawn.getX() + " " + spawn.getY() + " " + spawn.getZ());
            phase = 3;
            ticks = 0;
        } else if (mc.level.dimension() == Level.OVERWORLD) {
            if (phase == 3) {
                System.out.println("LOAD_PROBE back_in_game_ms=" + (System.nanoTime() - start) / 1e6);
                phase = 4;
                ticks = 0;
            }
            var placements = DataManager.getSchematicPlacementManager().getAllSchematicsPlacements();
            if (placements.size() != 1 || (phase < 6 && !far.equals(placements.getFirst().getOrigin())))
                throw new AssertionError("Remote placement missing");
            var manager = Class.forName("ml.mypals.litematicafastmove.mesh.PlacementMeshManager");
            var mesh = ((Map<?, ?>) field(manager, null, "MESHES")).get(placements.getFirst());
            var placement = placements.getFirst();
            if (phase == 0 || phase == 4) {
                if (LEGACY) {
                    if (mesh == null || active(mesh).size() < 1536) return;
                } else {
                    if (mesh != null) throw new AssertionError("Unexpected remote mesh in phase " + phase);
                    if (ticks < 40) return;
                }
                System.out.println("LOAD_PROBE remote phase=" + phase + " active=" + (mesh == null ? 0 : active(mesh).size()));
                if (phase == 0) {
                    mc.player.connection.sendCommand("execute in minecraft:the_nether run tp @s 0 129 0");
                    phase = 1;
                } else {
                    // Directly approach the far edge. The placement origin remains outside the view.
                    mc.getSingleplayerServer().submit(() -> {
                        var sp = mc.getSingleplayerServer().getPlayerList().getPlayers().getFirst();
                        sp.getAbilities().flying = true;
                        sp.onUpdateAbilities();
                        sp.connection.teleport(10272.5, 245, 128.5, 90, 0);
                    }).join();
                    phase = 5;
                }
                ticks = 0;
                return;
            }
            if (phase == 5) {
                if (mc.player.getX() < 10270 || mesh == null) return;
                int size = active(mesh).size();
                if (size != expected(mc, far) || visible(mesh) == 0) return;
                var world = SchematicWorldHandler.getSchematicWorld();
                var edge = far.offset(255, 0, 128);
                if (world == null || !world.getBlockState(edge).is(Blocks.GOLD_BLOCK)) return;
                System.out.println("LOAD_PROBE upstream edge gold block restored");
                System.out.println("LOAD_PROBE approach active=" + size + " visible=" + visible(mesh));
                placeNearby(placement);
                return;
            }
            if (phase == 7) {
                if (mesh == null) return;
                int size = active(mesh).size();
                if (!firstVisible && visible(mesh) > 0) {
                    firstVisible = true;
                    System.out.println("LOAD_PROBE first_visible_ms=" + elapsed() + " active=" + size + " visible=" + visible(mesh));
                    if (!LEGACY && size >= expected(mc, near)) throw new AssertionError("Missing incremental rendering");
                    if (!Boolean.getBoolean("repeatLoad")) TestClient.capture(mc);
                }
                if (!firstVisible || size != expected(mc, near)) return;
                System.out.println("LOAD_PROBE ready_ms=" + elapsed() + " active=" + size);
                if (Boolean.getBoolean("repeatLoad") && !(Boolean.getBoolean("suite") && samples == 4)) {
                    if (++samples == 5) mc.stop();
                    else {
                        phase = 6;
                        ticks = 0;
                    }
                    return;
                }
                TestClient.capture(mc);
                if (LEGACY) {
                    mc.stop();
                    return;
                }
                generation = (int) field(mesh.getClass(), mesh, "activeGeneration");
                manager.getMethod("requestBuild", SchematicPlacement.class).invoke(null, placement);
                phase = 8;
                ticks = 0;
                return;
            }
            if (phase == 6 && ticks >= 30) {
                placeNearby(placement);
                return;
            }
            if (phase == 8) {
                if (mesh == null || active(mesh).size() != expected(mc, near)) throw new AssertionError("Torn replacement");
                if ((int) field(mesh.getClass(), mesh, "activeGeneration") == generation) return;
                System.out.println("LOAD_PROBE atomic replacement passed");
                placement.setOrigin(far.west(10000), System.out::println);
                phase = 9;
                ticks = 0;
                return;
            }
            if (phase == 9) {
                if (ticks < 65) return;
                if (mesh != null) throw new AssertionError("Distant mesh retained");
                placement.setOrigin(near, System.out::println);
                phase = 10;
                ticks = 0;
                return;
            }
            if (phase == 10 && ticks > 40 && mesh != null && active(mesh).size() == expected(mc, near) && visible(mesh) > 0) {
                System.out.println("LOAD_PROBE eviction and move back passed");
                // Check a less compressible schematic without rendering its dense mesh.
                var pm = DataManager.getSchematicPlacementManager();
                pm.removeSchematicPlacement(placement, true);
                var file = makeDenseFile();
                start = System.nanoTime();
                var reference = DataFileUtils.readCompoundDataFromNbtFile(file);
                double plain = elapsed();
                start = System.nanoTime();
                var loaded = LitematicaSchematic.readDataFromFile(file);
                double buffered = elapsed();
                if (reference == null || !reference.equals(loaded)) throw new AssertionError("File data mismatch");
                System.out.println("LOAD_PROBE dense_bytes=" + Files.size(file) + " upstream_ms=" + plain
                        + " buffered_ms=" + buffered);
                var model = LitematicaSchematic.createFromFile(file.getParent(), file.getFileName().toString());
                pm.addSchematicPlacement(SchematicPlacement.createFor(model, far.west(10000), "dense", true, true), false);
                mc.player.connection.sendCommand("execute in minecraft:the_nether run tp @s 0 129 0");
                phase = 11;
                ticks = 0;
            }
        }
    }

    private void placeNearby(SchematicPlacement placement) {
        var manager = DataManager.getSchematicPlacementManager();
        manager.removeSchematicPlacement(placement, true);
        firstVisible = false;
        start = System.nanoTime();
        manager.addSchematicPlacement(SchematicPlacement.createFor(placement.getSchematic(), near, "near-grid", true, true), false);
        phase = 7;
        ticks = 0;
    }

    private Path makeDenseFile() throws Exception {
        byte[] nbt;
        try (var in = new GZIPInputStream(Files.newInputStream(grid))) {
            nbt = in.readAllBytes();
        }
        var marker = "BlockStates";
        int offset = new String(nbt, java.nio.charset.StandardCharsets.ISO_8859_1).indexOf(marker)
                + marker.length() + 4;
        int longs = java.nio.ByteBuffer.wrap(nbt).getInt(offset - 4);
        if (longs != 196608) throw new AssertionError("Unexpected grid format");
        var random = new java.util.Random(25);
        for (int i = 0; i < longs * 8; i++) nbt[offset + i] = (byte) (random.nextInt() & 0x55);
        var file = Path.of("schematics", "dense.litematic").toAbsolutePath();
        Files.createDirectories(file.getParent());
        try (var out = new GZIPOutputStream(Files.newOutputStream(file, java.nio.file.StandardOpenOption.CREATE_NEW))) {
            out.write(nbt);
        }
        return file;
    }

    private void checkFileReturn(Minecraft mc) throws Exception {
        var cache = Class.forName("litematica.fix.SchematicFiles");
        var pm = DataManager.getSchematicPlacementManager();
        if (phase == 11 && mc.level.dimension() == Level.NETHER && ticks > 50) {
            int bytes = (int) field(cache, null, "bytes");
            if (bytes == 0) throw new AssertionError("No return cache");
            System.out.println("LOAD_PROBE prepared_bytes=" + bytes);
            mc.player.connection.sendCommand("execute in minecraft:overworld run tp @s 10272 245 128");
            phase = 12;
        } else if (phase == 12 && mc.level.dimension() == Level.OVERWORLD) {
            if ((int) field(cache, null, "bytes") != 0 || pm.getAllSchematicsPlacements().size() != 1)
                throw new AssertionError("Failed to restore dense placement");
            System.out.println("LOAD_PROBE file return passed");
            pm.removeSchematicPlacement(pm.getAllSchematicsPlacements().getFirst(), true);
            Configs.Generic.LOAD_ENTIRE_SCHEMATICS.setBooleanValue(true);
            var file = Path.of(System.getProperty("move.fixture"));
            var blocks = LitematicaSchematic.createFromFile(file.getParent(), file.getFileName().toString());
            pm.addSchematicPlacement(SchematicPlacement.createFor(blocks, fullLoad, "full-load", true, true), false);
            phase = 13;
            ticks = 0;
        } else if (phase == 13) {
            var world = SchematicWorldHandler.getSchematicWorld();
            if (world == null || !world.getBlockState(fullLoad).is(Blocks.GOLD_BLOCK)) return;
            Configs.Generic.LOAD_ENTIRE_SCHEMATICS.setBooleanValue(false);
            System.out.println("LOAD_PROBE loadEntireSchematics remote gold block passed");
            if (Boolean.getBoolean("suite")) {
                pm.removeSchematicPlacement(pm.getAllSchematicsPlacements().getFirst(), true);
                var nbt = DataFileUtils.readCompoundDataFromNbtFile(Path.of(System.getProperty("move.fixture")));
                var regions = nbt.getCompound("Regions");
                var second = regions.getCompound("data").copy();
                second.getCompound("Position").putInt("x", 10000);
                regions.put("second", second);
                var file = Path.of("schematics", "split.litematic").toAbsolutePath();
                if (!DataFileUtils.writeCompoundDataToCompressedNbtFile(file, nbt)) throw new AssertionError("Split file");
                var split = LitematicaSchematic.createFromFile(file.getParent(), file.getFileName().toString());
                if (split.getAreas().size() != 2) throw new AssertionError("Missing second region");
                pm.addSchematicPlacement(SchematicPlacement.createFor(split, new BlockPos(10272, 192, 128),
                        "split", true, true), false);
                phase = 14;
                ticks = 0;
            } else mc.stop();
        } else if ((phase == 14 || phase == 15) && ticks > 40) {
            var manager = Class.forName("ml.mypals.litematicafastmove.mesh.PlacementMeshManager");
            var placement = pm.getAllSchematicsPlacements().getFirst();
            var mesh = ((Map<?, ?>) field(manager, null, "MESHES")).get(placement);
            if (mesh == null || active(mesh).isEmpty()) return;
            int expectedX = (phase == 14 ? 10272 : 20272) >> 4;
            for (Object key : active(mesh).keySet()) {
                int sx = net.minecraft.core.SectionPos.x((long) key);
                if (sx < expectedX || sx > expectedX + 1) throw new AssertionError("Distant section " + sx);
            }
            if (phase == 14) {
                mc.player.connection.sendCommand("tp @s 20272 245 128");
                phase++;
                ticks = 0;
            } else {
                System.out.println("LOAD_PROBE split regions 10000 blocks apart passed");
                pm.removeSchematicPlacement(placement, true);
                done = true;
            }
        }
    }

    private double elapsed() { return (System.nanoTime() - start) / 1e6; }

    private static Map<?, ?> active(Object mesh) throws Exception {
        return (Map<?, ?>) field(mesh.getClass(), mesh, "active");
    }

    private static int visible(Object mesh) throws Exception {
        var visibility = field(mesh.getClass(), mesh, "visibility");
        return ((List<?>) field(visibility.getClass(), visibility, "visible")).size();
    }
}
