package litematica.fix.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import fi.dy.masa.litematica.render.schematic.WorldRendererSchematic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = WorldRendererSchematic.class, remap = false)
abstract class SchematicEntityPreviewMixin {
    @ModifyExpressionValue(method = "prepareEntities", at = @At(value = "INVOKE",
            target = "Lfi/dy/masa/litematica/world/ChunkSchematic;isEmpty()Z"))
    private boolean litematicaFix$includeChunksWithoutBlocks(boolean empty) {
        // The chunk's flag only describes blocks. The existing entity query handles empty results.
        return empty && !litematica.fix.LitematicaFix.entityPreview();
    }
}
