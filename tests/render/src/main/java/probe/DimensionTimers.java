package probe;

import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacementManager;
import harness.DimensionChecks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.LevelLoadTracker;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection.class)
abstract class FadeTimer {
    @Inject(method = "getVisibility(JJ)F", at = @At("RETURN"), require = 0)
    private void observeFade(CallbackInfoReturnable<Float> ci) {
        if (!DimensionChecks.exploring) return;
        float visibility = ci.getReturnValueF();
        if (visibility > 0 && visibility < 1) DimensionChecks.fading = true;
    }
}

@Mixin(ServerPlayer.class)
abstract class ServerTeleportTimer {
    @Inject(method = "teleportTo(Lnet/minecraft/server/level/ServerLevel;DDDLjava/util/Set;FFZ)Z", at = @At("HEAD"))
    private void dimServer(CallbackInfoReturnable<Boolean> ci) {
        var r = DimensionChecks.current;
        if (r != null && r.server == 0) r.server = System.nanoTime();
    }
}

@Mixin(ClientPacketListener.class)
abstract class RespawnTimer {
    @Inject(method = "handleRespawn", at = @At("HEAD"))
    private void dimStart(CallbackInfo ci) {
        var r = DimensionChecks.current;
        if (r != null && Minecraft.getInstance().isSameThread()) r.respawn = System.nanoTime();
    }

    @Inject(method = "handleRespawn", at = @At("RETURN"))
    private void dimEnd(CallbackInfo ci) {
        var r = DimensionChecks.current;
        if (r != null) r.handled = System.nanoTime();
    }
}

@Mixin(LevelLoadTracker.class)
abstract class ReadyTimer {
    // 26.2 and 26.3 wait for this callback. 26.1.2 polls the renderer directly.
    @Inject(method = "lambda$getPlayerCompiledSectionCallback$0", at = @At("HEAD"), require = 0)
    private static void dimCompiled(CallbackInfo ci) {
        var r = DimensionChecks.current;
        if (r != null && r.packets != 0 && r.compiled == 0) r.compiled = System.nanoTime();
    }

    @Inject(method = "loadingPacketsReceived", at = @At("HEAD"))
    private void dimPackets(CallbackInfo ci) {
        var r = DimensionChecks.current;
        if (r != null && r.packets == 0) r.packets = System.nanoTime();
    }

    @Inject(method = "isLevelReady", at = @At("RETURN"))
    private void dimReady(CallbackInfoReturnable<Boolean> ci) {
        var r = DimensionChecks.current;
        if (r != null && r.ready == 0 && ci.getReturnValueZ()) r.ready = System.nanoTime();
    }
}

@Mixin(LitematicaSchematic.class)
abstract class FileTimer {
    @Inject(method = "readDataFromFile", at = @At("HEAD"))
    private static void dimReadStart(CallbackInfoReturnable<?> ci) {
        if (DimensionChecks.current != null) DimensionChecks.current.read -= System.nanoTime();
    }

    @Inject(method = "readDataFromFile", at = @At("RETURN"))
    private static void dimReadEnd(CallbackInfoReturnable<?> ci) {
        if (DimensionChecks.current != null) DimensionChecks.current.read += System.nanoTime();
    }

    @Inject(method = "createFromFile(Ljava/nio/file/Path;Ljava/lang/String;Lfi/dy/masa/litematica/util/FileType;)Lfi/dy/masa/litematica/schematic/LitematicaSchematic;", at = @At("HEAD"))
    private static void dimCreateStart(CallbackInfoReturnable<?> ci) {
        if (DimensionChecks.current != null) DimensionChecks.current.create -= System.nanoTime();
    }

    @Inject(method = "createFromFile(Ljava/nio/file/Path;Ljava/lang/String;Lfi/dy/masa/litematica/util/FileType;)Lfi/dy/masa/litematica/schematic/LitematicaSchematic;", at = @At("RETURN"))
    private static void dimCreateEnd(CallbackInfoReturnable<?> ci) {
        if (DimensionChecks.current != null) DimensionChecks.current.create += System.nanoTime();
    }
}

@Mixin(SchematicPlacementManager.class)
abstract class PlacementTimer {
    @Inject(method = "markChunkForRebuild(II)V", at = @At("HEAD"))
    private void dimQueued(CallbackInfo ci) {
        var r = DimensionChecks.current;
        if (r != null && r.add < 0 && Minecraft.getInstance().isSameThread()) r.queued++;
    }

    @Inject(method = "addSchematicPlacement", at = @At("HEAD"))
    private void dimAddStart(CallbackInfo ci) {
        if (DimensionChecks.current != null) DimensionChecks.current.add -= System.nanoTime();
    }

    @Inject(method = "addSchematicPlacement", at = @At("RETURN"))
    private void dimAddEnd(CallbackInfo ci) {
        if (DimensionChecks.current != null) DimensionChecks.current.add += System.nanoTime();
    }
}
