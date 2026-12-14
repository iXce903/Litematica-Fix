package ml.mypals.litematicafastmove.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import ml.mypals.litematicafastmove.DimensionTransition;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(SectionRenderDispatcher.RenderSection.class)
abstract class DimensionUploadMixin {
    // Only first uploads set this timestamp. Retain it until vanilla resets the section,
    // so leaving the loading screen cannot restart the fade. Vanilla caps fades at 2 s.
    @ModifyExpressionValue(method = "updateUploadTime", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/util/Util;getMillis()J"))
    private long fix$uploadTime(long now) {
        return DimensionTransition.active(now) ? now - 2000L : now;
    }
}
