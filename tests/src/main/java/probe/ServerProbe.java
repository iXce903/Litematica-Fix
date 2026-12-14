package probe;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftServer.class)
abstract class ServerProbe {
    @Unique private static final Path EXCHANGE = Path.of(System.getProperty("probe.exchange"));
    @Unique private BlockPos origin;

    @Inject(method = "tickServer", at = @At("TAIL"))
    private void verify(BooleanSupplier budget, CallbackInfo ci) throws Exception {
        var server = (MinecraftServer) (Object) this;
        if (!Boolean.getBoolean("probe.localDedicated") || !server.isDedicatedServer()) return;
        if (!"127.0.0.1".equals(server.getLocalIp()) || server.getPort() != 25936)
            throw new IllegalStateException("Unexpected test server address");
        var ready = EXCHANGE.resolve("ready");
        if (!Files.exists(ready)) Files.writeString(ready, "ready");
        var guest = server.getPlayerList().getPlayerByName("TestGuest");
        if (origin == null && guest != null) {
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "op TestGuest");
            origin = guest.blockPosition().offset(2, 12, 2);
            Files.writeString(EXCHANGE.resolve("area"), origin.getX() + "," + origin.getY() + "," + origin.getZ());
        }
        if (origin != null && Files.exists(EXCHANGE.resolve("finished"))) {
            var expected = Files.readString(EXCHANGE.resolve("finished")).split(",");
            if (!Boolean.parseBoolean(expected[0])) checkChest(server, origin, 2, "on");
            checkChest(server, origin.above(8), Boolean.parseBoolean(expected[1]) ? 2 : 0, "off");
            Files.writeString(EXCHANGE.resolve("verified"), "passed");
            server.halt(false);
        }
    }

    @Unique private static void checkChest(MinecraftServer server, BlockPos pos, int expected, String sync) {
        var blockEntity = server.overworld().getBlockEntity(pos);
        if (!(blockEntity instanceof ChestBlockEntity chest)) throw new AssertionError("Missing chest sync=" + sync);
        var container = chest.getItem(0).get(DataComponents.CONTAINER);
        int nested = container == null ? 0 : container.copyOne().getCount();
        System.out.printf("FIX002_PROBE server sync=%s nested=%d expected=%d%n", sync, nested, expected);
        if (nested != expected) throw new AssertionError("Unexpected nested item count");
    }
}
