package probe;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.data.EntityDataManager;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.malilib.util.GuiUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class ClientProbe {
    @Unique private static final Path EXCHANGE = Path.of(System.getProperty("probe.exchange"));
    @Unique private static final boolean COLD = Boolean.getBoolean("probe.cold");
    @Unique private static final boolean EXPECT_FIX = Boolean.getBoolean("probe.expectFix");
    @Unique private int stage, ticks;
    @Unique private BlockPos origin;
    @Unique private final Path fixture = Path.of(System.getProperty("probe.fixture"));
    @Unique private byte[] original;

    @Inject(method = "tick", at = @At("TAIL"))
    private void pasteProbe(CallbackInfo ci) throws Exception {
        var client = (Minecraft) (Object) this;
        if (stage == 0 && GuiUtils.getCurrentScreen() instanceof TitleScreen
                && Files.exists(EXCHANGE.resolve("ready"))) {
            Configs.Generic.ENTITY_DATA_SYNC.setBooleanValue(!COLD);
            Configs.Generic.ENTITY_DATA_SYNC_BACKUP.setBooleanValue(false);
            Configs.Generic.PASTE_USING_SERVUX.setBooleanValue(true);
            Configs.Generic.DEBUG_LOGGING.setBooleanValue(true);
            Configs.Generic.PASTE_NBT_BEHAVIOR.setValueFromString("none");
            original = Files.readAllBytes(fixture);
            var address = "127.0.0.1:25936";
            ConnectScreen.startConnecting(GuiUtils.getCurrentScreen(), client, ServerAddress.parseString(address),
                    new ServerData("Local FIX-002 probe", address, ServerData.Type.OTHER), false, null);
            stage = 1;
        } else if (stage == 1 && client.level != null && Files.exists(EXCHANGE.resolve("area")) && ++ticks >= 95) {
            var coords = Files.readString(EXCHANGE.resolve("area")).split(",");
            origin = new BlockPos(Integer.parseInt(coords[0]), Integer.parseInt(coords[1]), Integer.parseInt(coords[2]));
            if (!COLD) {
                if (!EntityDataManager.getInstance().hasServuxServer()) {
                    if (ticks < 240) return;
                    throw new AssertionError("Missing upstream handshake, sync=" + Configs.Generic.ENTITY_DATA_SYNC.getBooleanValue());
                }
                paste(client, origin);
            }
            if (COLD && EXPECT_FIX && Boolean.getBoolean("probe.retry")) {
                var data = EntityDataManager.getInstance();
                var capability = Class.forName("litematica.fix.ServuxPasteCapability")
                        .getMethod("litematicaFix$canPasteWithServux");
                if (!Boolean.TRUE.equals(capability.invoke(data))) throw new AssertionError("Cold handshake missing");
                data.onPacketFailure();
                if (Boolean.TRUE.equals(capability.invoke(data))) throw new AssertionError("Failure not noticed");
                System.out.println("FIX002_PROBE simulated packet failure after handshake");
            }
            stage = 2;
            ticks = 0;
        } else if (stage == 2 && ++ticks >= 100) {
            Configs.Generic.ENTITY_DATA_SYNC.setBooleanValue(false);
            stage = 3;
            ticks = 0;
        } else if (stage == 3 && ++ticks >= 60) {
            if (EntityDataManager.getInstance().hasServuxServer()) throw new AssertionError("Entity sync still active");
            if (COLD && EXPECT_FIX && Boolean.getBoolean("probe.retry")) {
                var capability = Class.forName("litematica.fix.ServuxPasteCapability")
                        .getMethod("litematicaFix$canPasteWithServux");
                if (!Boolean.TRUE.equals(capability.invoke(EntityDataManager.getInstance())))
                    throw new AssertionError("No handshake after failure");
                System.out.println("FIX002_PROBE metadata recovered before paste");
            }
            paste(client, origin.above(8));
            stage = 4;
            ticks = 0;
        } else if (stage == 4 && ++ticks >= 110) {
            if (!Arrays.equals(original, Files.readAllBytes(fixture))) throw new AssertionError("Fixture changed");
            Files.writeString(EXCHANGE.resolve("finished"), COLD + "," + EXPECT_FIX);
            stage = 5;
        } else if (stage == 5 && Files.exists(EXCHANGE.resolve("verified"))) {
            System.out.println("FIX002_PROBE fixture unchanged and dedicated server assertions passed");
            stage = 6;
            client.stop();
        }
    }

    @Unique private void paste(Minecraft client, BlockPos position) throws Exception {
        // Exercise the large-placement path with the same small, byte-checked fixture.
        boolean move = EXPECT_FIX && !Configs.Generic.ENTITY_DATA_SYNC.getBooleanValue();
        if (move) {
            var config = Class.forName("ml.mypals.litematicafastmove.config.FastMoveConfig");
            ((fi.dy.masa.malilib.config.options.ConfigInteger) config.getField("DETACHED_VOLUME_THRESHOLD").get(null)).setIntegerValue(1);
        }
        var schematic = LitematicaSchematic.createFromFile(fixture.getParent(), fixture.getFileName().toString());
        if (schematic == null) throw new AssertionError("Could not load fixture");
        var placement = SchematicPlacement.createFor(schematic, move ? position.east(18) : position, "FIX-002 probe", true, true);
        var manager = DataManager.getSchematicPlacementManager();
        manager.addSchematicPlacement(placement, false);
        if (move) {
            placement.setOrigin(position.east(9), System.out::println);
            placement.setOrigin(position, System.out::println);
            if (!pendingMove(placement)) throw new AssertionError("Move was not deferred");
        }
        System.out.println("FIX002_PROBE paste sync=" + Configs.Generic.ENTITY_DATA_SYNC.getBooleanValue());
        manager.pastePlacementToWorld(placement, false, false, client);
        if (move) {
            if (pendingMove(placement)) throw new AssertionError("Move still pending after paste");
            System.out.println("FIX002_PROBE deferred move committed on same-tick paste");
        }
    }

    @Unique private static boolean pendingMove(SchematicPlacement placement) throws Exception {
        return Class.forName("ml.mypals.litematicafastmove.sync.PendingMoveTracker")
                .getMethod("get", SchematicPlacement.class).invoke(null, placement) != null;
    }
}
