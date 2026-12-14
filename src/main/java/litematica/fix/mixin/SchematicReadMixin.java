package litematica.fix.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.malilib.util.data.tag.CompoundData;
import fi.dy.masa.malilib.util.data.tag.ListData;
import fi.dy.masa.malilib.util.data.tag.util.DataFileUtils;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import litematica.fix.SchematicFiles;
import litematica.fix.SchematicInput;
import litematica.fix.SchematicLoads;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = LitematicaSchematic.class, remap = false)
abstract class SchematicReadMixin {
    @WrapOperation(method = "readDataFromFile", at = @At(value = "INVOKE",
            target = "Lfi/dy/masa/malilib/util/data/tag/util/DataFileUtils;readCompoundDataFromNbtFile(Ljava/nio/file/Path;)Lfi/dy/masa/malilib/util/data/tag/CompoundData;"))
    private static CompoundData litematicaFix$read(Path file, Operation<CompoundData> original) {
        var prepared = SchematicLoads.preparedFile(file);
        if (prepared != null) return prepared;
        if (file.toString().endsWith(".litematic")) {
            try (var input = new SchematicInput(SchematicFiles.open(file))) {
                if (DataFileUtils.readFromNbtStream(input, 1L << 31) instanceof CompoundData data) return data;
            } catch (IOException | SecurityException | NoSuchMethodError ignored) {
                // Older MaLiLib lacks the size-limited overload. Keep its native reader and raw NBT fallback.
            }
        }
        return original.call(file);
    }

    @Inject(method = "convertTileEntities_to_1_20_5", cancellable = true, at = @At(value = "INVOKE",
            target = "Ljava/util/Map;keySet()Ljava/util/Set;"))
    private void litematicaFix$convert(Map<BlockPos, CompoundData> raw, int version,
                                      CallbackInfoReturnable<Map<BlockPos, CompoundData>> cir) {
        var result = SchematicLoads.convert(raw, version);
        if (result != null) cir.setReturnValue(result);
    }

    @Inject(method = {"convertEntities_to_1_20_5", "convertBlockStatePalette_to_1_20_5"},
            cancellable = true, at = @At(value = "INVOKE",
            target = "Lfi/dy/masa/malilib/util/data/tag/ListData;size()I"))
    private void litematicaFix$lists(ListData input, int version, CallbackInfoReturnable<ListData> cir) {
        var result = SchematicLoads.preparedList(input, version);
        if (result != null) cir.setReturnValue(result);
    }
}
