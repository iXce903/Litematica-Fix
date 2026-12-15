package ml.mypals.litematicafastmove.mixin;

import ml.mypals.litematicafastmove.DimensionTransition;
import ml.mypals.litematicafastmove.config.FastMoveConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
abstract class DimensionTransitionMixin {
    @Inject(method = "handleRespawn", at = @At("HEAD"))
    private void fix$transition(ClientboundRespawnPacket packet, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread()) return;
        DimensionTransition.end();
        if (FastMoveConfig.FAST_DIMENSION.getBooleanValue() && mc.level != null
                && mc.options.chunkSectionFadeInTime().get() > 0.0
                && mc.level.dimension() != packet.commonPlayerSpawnInfo().dimension()) {
            DimensionTransition.begin();
        }
    }

    @Inject(method = {"notifyPlayerLoaded", "clearLevel"}, at = @At("HEAD"))
    private void fix$end(CallbackInfo ci) {
        DimensionTransition.end();
    }
}
