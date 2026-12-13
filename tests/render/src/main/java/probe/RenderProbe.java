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

    @Inject(method = "tick", at = @At("TAIL"))
    private void probe(CallbackInfo ci) throws Exception {
        var mc = (Minecraft)(Object)this;
        if (phase == 0 && TestClient.screen(mc) instanceof TitleScreen && TestClient.ready(mc)) {
            phase = 1;
            var config = new LevelSettings("Render probe", GameType.CREATIVE,
                    LevelSettings.DifficultySettings.DEFAULT, true, WorldDataConfiguration.DEFAULT);
            mc.createWorldOpenFlows().createFreshLevel("render-"+System.nanoTime(), config,
                    new WorldOptions(1, false, false), WorldPresets::createNormalWorldDimensions, TestClient.screen(mc));
        } else if (phase == 1 && mc.level != null && mc.player != null && ++ticks >= 60) {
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
            if (((java.util.Map<?,?>) active.get(mesh)).isEmpty()) throw new AssertionError("Empty mesh");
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
            var save = settings.getClass().getDeclaredMethod("save");
            save.setAccessible(true);
            save.invoke(settings);
            if (TestClient.screen(mc) != null) throw new AssertionError("Settings did not close");
            System.out.println("SETTINGS_PROBE opened and saved");
            phase = 10; ticks = 0;
        } else if (phase == 10 && ++ticks >= 20) {
            mc.stop();
        }
    }
}

