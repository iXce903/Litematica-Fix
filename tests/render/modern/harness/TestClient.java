package harness;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.Screen;

public final class TestClient {
    public static Screen screen(Minecraft mc) { return mc.gui.screen(); }
    public static boolean ready(Minecraft mc) { return mc.gui.overlay() == null; }
    public static void capture(Minecraft mc, String file) {
        Screenshot.grab(mc.gameDirectory, file, mc.gameRenderer.mainRenderTarget(), 1, ignored -> {});
    }
    public static void capture(Minecraft mc) { Screenshot.grab(mc, false); }
}

