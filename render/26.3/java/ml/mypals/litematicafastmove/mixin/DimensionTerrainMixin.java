package ml.mypals.litematicafastmove.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import ml.mypals.litematicafastmove.DimensionTransition;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Util;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LevelRenderer.class)
abstract class DimensionTerrainMixin {
    @Shadow @Final private ObjectArrayList<RenderSection> visibleSections;
    @Unique private int fix$readyFrames;
    @Unique private long fix$lastTransition;
    @Unique private long fix$playerReady;

    @WrapOperation(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;isSectionCompiledAndVisible(Lnet/minecraft/core/BlockPos;J)Z"))
    private boolean fix$terrain(LevelRenderer renderer, BlockPos player, long fade, Operation<Boolean> original) {
        if (!original.call(renderer, player, fade)) return false;
        long now = Util.getMillis();
        long transition = DimensionTransition.deadline();
        if (now >= transition) return true;
        if (fix$lastTransition != transition) {
            fix$lastTransition = transition;
            fix$playerReady = now;
            fix$readyFrames = 0;
        }
        // Air at the camera can finish before the ground. Only wait for sections the
        // renderer actually draws. Bound the wait in void worlds and on slow servers.
        long elapsed = now - fix$playerReady;
        if (elapsed >= 400) return true;
        boolean terrain = false;
        for (RenderSection section : visibleSections) {
            BlockPos origin = section.getRenderOrigin();
            if (Math.abs(origin.getX() + 8 - player.getX()) > 24
                    || Math.abs(origin.getZ() + 8 - player.getZ()) > 24
                    || Math.abs(origin.getY() + 8 - player.getY()) > 40) continue;
            var mesh = section.getSectionMesh();
            if (mesh == CompiledSectionMesh.UNCOMPILED) {
                fix$readyFrames = 0;
                return false;
            }
            if (mesh.hasRenderableLayers()) terrain = true;
        }
        if (!terrain) fix$readyFrames = 0;
        return terrain && ++fix$readyFrames >= 2 && elapsed >= 60;
    }
}
