package litematica.fix.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import fi.dy.masa.litematica.data.EntityDataManager;
import fi.dy.masa.litematica.network.ServuxLitematicaHandler;
import fi.dy.masa.litematica.network.ServuxLitematicaPacket;
import fi.dy.masa.malilib.network.IClientPayloadData;
import litematica.fix.LitematicaFix;
import litematica.fix.ServuxPasteCapability;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = ServuxLitematicaHandler.class, remap = false)
abstract class ServuxPastePacketsMixin {
    @WrapOperation(method = "encodeClientData", at = @At(value = "INVOKE",
            target = "Lfi/dy/masa/litematica/data/EntityDataManager;isEnabled()Z"))
    private boolean litematicaFix$allowPasteRequests(EntityDataManager manager, Operation<Boolean> original,
                                                     IClientPayloadData data) {
        if (original.call(manager)) {
            return true;
        }
        if (!(data instanceof ServuxLitematicaPacket packet)) {
            return false;
        }
        return switch (packet.getType()) {
            case PACKET_C2S_METADATA_REQUEST -> LitematicaFix.wantsPasteOnly();
            case PACKET_C2S_NBT_RESPONSE_START -> ((ServuxPasteCapability) manager).litematicaFix$canPasteWithServux()
                    && "LitematicaPaste".equals(packet.getCompound().getStringOrDefault("Task", ""));
            default -> false;
        };
    }

    @WrapOperation(method = "decodeClientData", at = @At(value = "INVOKE",
            target = "Lfi/dy/masa/litematica/data/EntityDataManager;isEnabled()Z"))
    private boolean litematicaFix$allowPasteReplies(EntityDataManager manager, Operation<Boolean> original,
                                                   Identifier channel, IClientPayloadData data) {
        if (original.call(manager)) {
            return true;
        }
        if (!(data instanceof ServuxLitematicaPacket packet)) {
            return false;
        }
        return switch (packet.getType()) {
            case PACKET_S2C_METADATA -> LitematicaFix.wantsPasteOnly();
            case PACKET_S2C_TASK_STATUS_SYNC -> ((ServuxPasteCapability) manager).litematicaFix$canPasteWithServux();
            default -> false;
        };
    }
}
