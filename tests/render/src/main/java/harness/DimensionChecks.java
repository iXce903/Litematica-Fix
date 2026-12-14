package harness;

import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

/** Single integrated server, fixed destination, alternating placement and empty controls. */
public final class DimensionChecks {
    public static volatile DimensionChecks current;
    public static volatile boolean exploring, fading;
    public volatile long server, compiled, packets;
    public long respawn, handled, ready, load, read, create, add;
    public int queued;
    private long start, gc;
    public boolean done;
    private int phase, ticks, sample;
    private final boolean visual = Boolean.getBoolean("probe.dimensionVisual");
    private int frame;
    private String sequence;

    public void frame(Minecraft mc) {
        if (!visual || sequence == null || TestClient.screen(mc) != null) return;
        if (frame < 10 || ticks >= 17) {
            TestClient.capture(mc, sequence + "-" + frame + ".png");
            if (++frame == 11) sequence = null;
        }
    }

    private void arrived(Minecraft mc, String world) throws Exception {
        if (!visual) return;
        if (mc.options.chunkSectionFadeInTime().get() != 0.75) throw new AssertionError("Global fade changed");
        var state = Class.forName("ml.mypals.litematicafastmove.DimensionTransition");
        if ((boolean) state.getMethod("active", long.class).invoke(null, net.minecraft.util.Util.getMillis()))
            throw new AssertionError("Transition still active");
        if (sample == 1 || sample == 2) {
            sequence = world + sample;
            frame = 0;
        }
    }

    private final int rounds = Integer.getInteger("dimensionRounds");
    private final BlockPos far = new BlockPos(10000, 192, 0);
    private final Path grid;
    private final Field meshes;

    public DimensionChecks(Minecraft mc, Path grid) throws Exception {
        this.grid = grid;
        System.out.println("DIM fade=" + mc.options.chunkSectionFadeInTime().get());
        boolean patched = net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("litematica_fix");
        if (patched == Boolean.getBoolean("probe.withoutFix")) throw new AssertionError("Wrong patch profile");
        if (Boolean.getBoolean("probe.fastDimension")) {
            var screen = Class.forName("litematica.fix.FixConfigScreen");
            var instance = screen.getConstructor(net.minecraft.client.gui.screens.Screen.class).newInstance((Object) null);
            var option = screen.getDeclaredField("fastDimension");
            option.setAccessible(true);
            if (option.getBoolean(instance)) throw new AssertionError("Expected opt-in");
            option.setBoolean(instance, true);
            var apply = screen.getDeclaredMethod("applyChanges");
            apply.setAccessible(true);
            if (!(boolean) apply.invoke(instance) || !option.getBoolean(screen.getConstructors()[0].newInstance((Object) null)))
                throw new AssertionError("Fast transition setting did not persist");
            System.out.println("DIM fast=true");
        }
        meshes = patched ? Class.forName("ml.mypals.litematicafastmove.mesh.PlacementMeshManager").getDeclaredField("MESHES") : null;
        if (patched) meshes.setAccessible(true);
        mc.getSingleplayerServer().submit(() -> {
            var player = mc.getSingleplayerServer().getPlayerList().getPlayers().getFirst();
            player.getAbilities().flying = true;
            player.onUpdateAbilities();
            player.connection.teleport(160.5, 96, 160.5, 0, 0);
        }).join();
    }

    private static long gcTime() {
        return ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(b -> b.getCollectionTime()).sum();
    }

    private boolean withGrid() { return sample % 2 == 0; }

    public void tick(Minecraft mc) throws Exception {
        if (++ticks > 900) throw new AssertionError("Transition timeout in phase " + phase);
        if (mc.level == null || mc.player == null || TestClient.screen(mc) != null) return;
        var manager = DataManager.getSchematicPlacementManager();
        var placements = manager.getAllSchematicsPlacements();
        if (phase == 5) {
            if (ticks >= 60) {
                if (!fading || mc.player.getX() < 500) throw new AssertionError("Normal exploration fade missing");
                exploring = false;
                System.out.println("DIM exploration fade verified");
                mc.stop();
            }
            return;
        }
        if (phase == 0 && ticks >= 25) {
            if (withGrid()) {
                var file = LitematicaSchematic.createFromFile(grid.getParent(), grid.getFileName().toString());
                manager.addSchematicPlacement(SchematicPlacement.createFor(file, far, "remote", true, true), false);
            } else {
                manager.removeSchematicPlacement(placements.getFirst(), true);
            }
            phase = 1;
            ticks = 0;
        } else if (phase == 1 && ticks >= 25) {
            mc.player.connection.sendCommand("execute in minecraft:the_nether run tp @s 0 129 0 0 " + (visual ? 65 : 0));
            phase = 2;
            ticks = 0;
        } else if (phase == 2 && mc.level.dimension() == Level.NETHER) {
            if (!placements.isEmpty()) throw new AssertionError("Placement in Nether");
            arrived(mc, "nether");
            phase = 3;
            ticks = 0;
        } else if (phase == 3 && ticks >= 20) {
            compiled = server = respawn = handled = packets = ready = load = read = create = add = 0;
            queued = 0;
            gc = gcTime();
            start = System.nanoTime();
            current = this;
            mc.player.connection.sendCommand("execute in minecraft:overworld run tp @s 160 96 160 0 " + (visual ? 65 : 0));
            phase = 4;
            ticks = 0;
        } else if (phase == 4 && mc.level.dimension() == Level.OVERWORLD) {
            long end = System.nanoTime();
            current = null;
            arrived(mc, "overworld");
            if (placements.size() != (withGrid() ? 1 : 0) || withGrid() && !far.equals(placements.getFirst().getOrigin()))
                throw new AssertionError("Incorrect placement");
            if (server == 0 || respawn == 0 || handled == 0 || packets == 0 || ready == 0 || load == 0)
                throw new AssertionError("Missing timing " + server + "/" + respawn + "/" + handled + "/" + packets + "/" + ready + "/" + load);
            int count = meshes == null ? -1 : ((Map<?, ?>) meshes.get(null)).size();
            if (count > 0 && !Boolean.getBoolean("legacyLoad")) throw new AssertionError("Unexpected remote mesh");
            System.out.printf(Locale.ROOT, "DIM sample=%d grid=%d total=%.2f command=%.2f delivery=%.2f handler=%.2f load=%.2f read=%.2f create=%.2f add=%.2f packets=%.2f terrain=%.2f close=%.2f gc=%d meshes=%d queued=%d section=%.2f%n",
                    sample, withGrid() ? 1 : 0, (end-start)/1e6, (server-start)/1e6, (respawn-server)/1e6,
                    (handled-respawn)/1e6, load/1e6, read/1e6, create/1e6, add/1e6, (packets-handled)/1e6,
                    (ready-packets)/1e6, (end-ready)/1e6, gcTime()-gc, count, queued, compiled == 0 ? -1.0 : (compiled - packets) / 1e6);
            if (sample++ >= rounds * 2) {
                System.out.println("DIM PASS");
                if (visual) {
                    mc.player.connection.sendCommand("tp @s 560 96 160 0 65");
                    phase = 5;
                    ticks = 0;
                    fading = false;
                    exploring = true;
                    return;
                }
                if (Boolean.getBoolean("suite")) {
                    manager.removeSchematicPlacement(placements.getFirst(), true);
                    done = true;
                } else mc.stop();
            }
            phase = 0;
            ticks = 0;
        }
    }
}
