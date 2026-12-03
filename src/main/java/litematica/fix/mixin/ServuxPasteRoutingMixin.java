package litematica.fix.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import fi.dy.masa.litematica.data.EntityDataManager;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacementManager;
import litematica.fix.ServuxPasteCapability;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = SchematicPlacementManager.class, remap = false)
abstract class ServuxPasteRoutingMixin {
    @WrapOperation(method = "pastePlacementToWorld*", require = 1, allow = 1, at = @At(value = "INVOKE",
            target = "Lfi/dy/masa/litematica/data/EntityDataManager;hasServuxServer()Z"))
    private boolean litematicaFix$routeExistingSchematic(EntityDataManager storage, Operation<Boolean> original) {
        return original.call(storage) || ((ServuxPasteCapability) storage).litematicaFix$canPasteWithServux();
    }
}
