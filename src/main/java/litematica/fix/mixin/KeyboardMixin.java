package litematica.fix.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.util.GuiUtils;
import litematica.fix.FixConfigScreen;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import fi.dy.masa.malilib.hotkeys.KeybindMulti;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
abstract class KeyboardMixin {
    @Unique private int litematicaFix$pendingKey = -1;
    @Unique private InputConstants.Key litematicaFix$pendingMapping;

    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void litematicaFix$openConfig(long window, int action, KeyEvent event, CallbackInfo callback) {
        var client = Minecraft.getInstance();
        if (client.level == null || GuiUtils.getCurrentScreen() != null) {
            litematicaFix$pendingKey = -1;
            return;
        }
        int key = event.key();
        if (key != InputConstants.KEY_T && key != InputConstants.KEY_F) {
            return;
        }

        // Defer the first key's discrete action until release, allowing either chord order.
        if (action == InputConstants.RELEASE && key == litematicaFix$pendingKey) {
            litematicaFix$pendingKey = -1;
            KeyMapping.click(InputConstants.getKey(event));
        } else if (action == InputConstants.PRESS && event.modifiers() == 0
                && !KeybindMulti.isKeyDown(InputConstants.KEY_F3)) {
            int other = key == InputConstants.KEY_T ? InputConstants.KEY_F : InputConstants.KEY_T;
            if (litematicaFix$pendingKey == other && KeybindMulti.isKeyDown(other)) {
                litematicaFix$pendingKey = -1;
                KeyMapping.set(litematicaFix$pendingMapping, false);
                GuiBase.openGui(new FixConfigScreen(null));
            } else {
                litematicaFix$pendingKey = key;
                litematicaFix$pendingMapping = InputConstants.getKey(event);
                KeyMapping.set(litematicaFix$pendingMapping, true);
            }
            callback.cancel();
        } else if (action == InputConstants.REPEAT && key == litematicaFix$pendingKey) {
            callback.cancel();
        }
    }
}
