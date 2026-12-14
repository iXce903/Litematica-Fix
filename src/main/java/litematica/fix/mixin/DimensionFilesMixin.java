package litematica.fix.mixin;

import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.event.WorldLoadListener;
import litematica.fix.SchematicFiles;
import litematica.fix.SchematicLoads;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = WorldLoadListener.class, remap = false)
abstract class DimensionFilesMixin {
    @Inject(method = "onWorldLoadPre", at = @At("HEAD"))
    private void litematicaFix$prepareReturn(ClientLevel previous, ClientLevel next, Minecraft client, CallbackInfo ci) {
        SchematicLoads.worldChanged(previous == null || next == null);
        if (previous == null || next == null) {
            SchematicFiles.clear();
            return;
        }
        var files = DataManager.getSchematicPlacementManager().getAllSchematicsPlacements().stream()
                .map(p -> p.getSchematic().getFile())
                .filter(path -> path != null && path.toString().endsWith(".litematic"))
                .distinct().toList();
        if (!files.isEmpty()) SchematicFiles.prepare(files);
    }
}
