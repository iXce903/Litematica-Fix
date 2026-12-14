package probe;

import fi.dy.masa.litematica.data.DataManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(DataManager.class)
abstract class LoadTimer {
    @Unique private static long probeStart;

    @Inject(method = "load()V", at = @At("HEAD"))
    private static void beforeLoad(CallbackInfo ci) {
        if (Boolean.getBoolean("loadChecks")) probeStart = System.nanoTime();
    }

    @Inject(method = "load()V", at = @At("RETURN"))
    private static void afterLoad(CallbackInfo ci) {
        if (Boolean.getBoolean("loadChecks")) {
            double elapsed = (System.nanoTime() - probeStart) / 1e6;
            if (harness.DimensionChecks.current != null) {
                harness.DimensionChecks.current.load = System.nanoTime() - probeStart;
                return;
            }
            System.out.println("LOAD_PROBE DataManager.load_ms=" + elapsed + " placements="
                    + DataManager.getSchematicPlacementManager().getAllSchematicsPlacements().size());
        }
    }
}
