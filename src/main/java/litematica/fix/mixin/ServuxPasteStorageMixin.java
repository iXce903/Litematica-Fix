package litematica.fix.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import fi.dy.masa.litematica.Reference;
import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.litematica.data.EntityDataManager;
import fi.dy.masa.litematica.network.ServuxLitematicaHandler;
import fi.dy.masa.litematica.network.ServuxLitematicaPacket;
import fi.dy.masa.malilib.config.options.ConfigBoolean;
import fi.dy.masa.malilib.util.data.tag.CompoundData;
import litematica.fix.LitematicaFix;
import litematica.fix.ServuxPasteCapability;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = EntityDataManager.class, remap = false)
abstract class ServuxPasteStorageMixin implements ServuxPasteCapability {
    @Unique private ClientPacketListener litematicaFix$confirmedConnection;
    @Unique private ClientPacketListener litematicaFix$requestedConnection;

    @Unique private int litematicaFix$attempts;
    @Unique private long litematicaFix$retryAt;

    @Inject(method = "onClientTick", at = @At("RETURN"))
    private void litematicaFix$negotiatePasteOnly(Minecraft client, CallbackInfo callback) {
        if (!LitematicaFix.wantsPasteOnly()) {
            return;
        }
        var connection = client.getConnection();
        if (connection == this.litematicaFix$confirmedConnection) return;
        long now = System.nanoTime();
        boolean first = connection != this.litematicaFix$requestedConnection;
        if (first) {
            this.litematicaFix$requestedConnection = connection;
            this.litematicaFix$attempts = 0;
        } else if (this.litematicaFix$attempts < 0 || this.litematicaFix$attempts >= 3 || now - this.litematicaFix$retryAt < 0) {
            return;
        }

        // Only repeat the metadata handshake. Never repeat a paste request.
        this.litematicaFix$retryAt = now + (2_000_000_000L << this.litematicaFix$attempts++);
        var handler = ServuxLitematicaHandler.getInstance();
        if (first) handler.registerPlayReceiver(ServuxLitematicaPacket.Payload.ID, handler::receivePlayPayload);
        var metadata = new CompoundData();
        metadata.putInt("version", ServuxLitematicaPacket.PROTOCOL_VERSION);
        handler.encodeClientData(ServuxLitematicaPacket.MetadataRequest(metadata));
    }

    @Inject(method = "receiveServuxMetadata", at = @At("HEAD"), cancellable = true)
    private void litematicaFix$acceptPasteMetadata(CompoundData metadata, CallbackInfoReturnable<Boolean> callback) {
        var connection = Minecraft.getInstance().getConnection();
        if (LitematicaFix.wantsPasteOnly() && this.litematicaFix$requestedConnection == connection) {
            if (this.litematicaFix$attempts < 0 || metadata.getIntOrDefault("version", -1) != ServuxLitematicaPacket.PROTOCOL_VERSION
                    || !metadata.getStringOrDefault("servux", "").startsWith("servux-" + Reference.MOD_TYPE + "-")) {
                this.litematicaFix$attempts = -1;
                this.litematicaFix$confirmedConnection = null;
                callback.setReturnValue(false);
                return;
            }
            this.litematicaFix$attempts = 0;
            this.litematicaFix$confirmedConnection = connection;
            callback.setReturnValue(true);
        }
    }

    @Inject(method = "receiveServuxMetadata", at = @At("RETURN"))
    private void litematicaFix$trackSyncMetadata(CompoundData metadata, CallbackInfoReturnable<Boolean> callback) {
        if (callback.getReturnValueZ()) {
            this.litematicaFix$confirmedConnection = Minecraft.getInstance().getConnection();
        }
    }

    @WrapOperation(method = "onClientTick", at = @At(value = "INVOKE",
            target = "Lfi/dy/masa/litematica/network/ServuxLitematicaHandler;unregisterPlayReceiver()V"))
    private void litematicaFix$keepPasteReceiver(ServuxLitematicaHandler<?> handler, Operation<Void> original) {
        if (!litematicaFix$canPasteWithServux()) {
            this.litematicaFix$confirmedConnection = null;
            this.litematicaFix$requestedConnection = null;
            original.call(handler);
        }
    }

    @WrapOperation(method = "receiveServuxTaskStatusSync", at = @At(value = "INVOKE",
            target = "Lfi/dy/masa/litematica/data/EntityDataManager;hasServuxServer()Z"))
    private boolean litematicaFix$acceptPasteStatus(EntityDataManager manager, Operation<Boolean> original) {
        return original.call(manager) || litematicaFix$canPasteWithServux();
    }

    @Inject(method = "reset", at = @At("HEAD"))
    private void litematicaFix$resetPasteConnection(boolean logout, CallbackInfo callback) {
        if (logout) {
            this.litematicaFix$confirmedConnection = null;
            this.litematicaFix$requestedConnection = null;
        }
    }

    @Inject(method = "onEntityDataSyncToggled", at = @At("HEAD"))
    private void litematicaFix$resetAfterSyncEnabled(ConfigBoolean config, CallbackInfo callback) {
        if (config.getBooleanValue() && !config.getLastBooleanValue()) {
            this.litematicaFix$confirmedConnection = null;
            this.litematicaFix$requestedConnection = null;
        }
    }

    @Inject(method = "onPacketFailure", at = @At("HEAD"))
    private void litematicaFix$clearFailedConfirmation(CallbackInfo callback) {
        this.litematicaFix$confirmedConnection = null;
    }

    @Override
    public boolean litematicaFix$canPasteWithServux() {
        return LitematicaFix.wantsPasteOnly()
                && this.litematicaFix$confirmedConnection == Minecraft.getInstance().getConnection();
    }
}
