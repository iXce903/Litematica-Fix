package litematica.fix.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import fi.dy.masa.litematica.gui.GuiSchematicLoad;
import java.nio.file.Path;
import litematica.fix.SchematicLoads;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "fi.dy.masa.litematica.gui.GuiSchematicLoad$ButtonListener", remap = false)
abstract class SchematicLoadButtonMixin {
    @Unique private boolean litematicaFix$load;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void litematicaFix$rememberAction(@Coerce Object type, GuiSchematicLoad gui, CallbackInfo ci) {
        litematicaFix$load = type instanceof Enum<?> action && action.name().equals("LOAD_SCHEMATIC");
    }

    @Inject(method = "actionPerformedWithButton", cancellable = true, at = @At(value = "INVOKE",
            target = "Lfi/dy/masa/litematica/schematic/LitematicaSchematic;createFromFile(Ljava/nio/file/Path;Ljava/lang/String;)Lfi/dy/masa/litematica/schematic/LitematicaSchematic;"))
    private void litematicaFix$loadAsync(CallbackInfo ci, @Local Path file) {
        if (litematicaFix$load && SchematicLoads.start(file)) ci.cancel();
    }
}
