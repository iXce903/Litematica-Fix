package litematica.fix.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.platform.InputConstants;
import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.util.GuiUtils;
import litematica.fix.FixConfigScreen;
import litematica.fix.LitematicaFix;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
abstract class KeyboardMixin {
    @Unique private InputConstants.Key litematicaFix$pending;

    // Let MaLiLib, debug shortcuts and vanilla's continuous key state run normally.
    // Defer only the discrete action. SDL can report lock bits even without a modifier.
    @WrapWithCondition(method = "keyPress", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/KeyMapping;click(Lcom/mojang/blaze3d/platform/InputConstants$Key;)V"))
    private boolean litematicaFix$deferClick(InputConstants.Key mapping, @Local(argsOnly = true) int action,
                                             @Local(argsOnly = true) KeyEvent event) {
        var shortcut = LitematicaFix.shortcut();
        if (!shortcut.contains(mapping)) return true;
        var client = Minecraft.getInstance();
        if (client.level == null || GuiUtils.getCurrentScreen() != null) return true;
        if (action == InputConstants.REPEAT) return !mapping.equals(litematicaFix$pending);
        if (action != InputConstants.PRESS || !shortcut.matchesModifiers(event)
                || client.options.keyDebugModifier.isDown()) return true;

        // The event stream preserves ordering even if both keys are up by the time
        // the client processes a batch of input. Do not poll the hardware again.
        if (shortcut.second() == null || (litematicaFix$pending != null && !mapping.equals(litematicaFix$pending))) {
            litematicaFix$pending = null;
            GuiBase.openGui(new FixConfigScreen(null));
        } else {
            litematicaFix$pending = mapping;
        }
        return false;
    }

    @Inject(method = "keyPress", at = @At("HEAD"))
    private void litematicaFix$release(long window, int action, KeyEvent event, CallbackInfo ci) {
        var pending = litematicaFix$pending;
        if (pending == null || window != Minecraft.getInstance().getWindow().handle()) return;
        if (GuiUtils.getCurrentScreen() != null || Minecraft.getInstance().level == null) {
            litematicaFix$pending = null;
        } else if (action == InputConstants.RELEASE && pending.equals(InputConstants.getKey(event))) {
            litematicaFix$pending = null;
            KeyMapping.click(pending);
        }
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void litematicaFix$clearInterruptedChord(CallbackInfo ci) {
        if (litematicaFix$pending == null) return;
        var client = Minecraft.getInstance();
        if (client.level == null || GuiUtils.getCurrentScreen() != null || !client.isWindowActive()) {
            litematicaFix$pending = null;
        }
    }
}
