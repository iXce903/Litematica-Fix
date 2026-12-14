package harness;

import fi.dy.masa.malilib.MaLiLibConfigs;
import fi.dy.masa.malilib.hotkeys.KeybindMulti;
import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.registry.Registry;
import java.lang.reflect.Method;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;

import static com.mojang.blaze3d.platform.InputConstants.*;

/** Exercise the transformed game input handlers, never the mod's callback directly. */
public final class ConfigChecks {
    private static final String FIX = "litematica_fix";
    private static final int LOCKS = MOD_CAPS_LOCK | MOD_NUM_LOCK;
    private final Minecraft mc;
    private final Method dispatch;
    private final boolean switcher;
    private int ticks;
    private Screen previous;

    public ConfigChecks(Minecraft mc) throws Exception {
        this.mc = mc;
        dispatch = KeyboardHandler.class.getDeclaredMethod("keyPress", long.class, int.class, KeyEvent.class);
        dispatch.setAccessible(true);
        switcher = MaLiLibConfigs.Generic.ENABLE_CONFIG_SWITCHER.getBooleanValue();
    }

    private void key(int code, int action, int mods) throws Exception {
        // GLFW passes a virtual key then scan code. SDL passes scan code then keycode.
        int secondary = switch (code) {
            case KEY_T -> KEY_T == 23 ? 't' : 20;
            case KEY_F -> KEY_T == 23 ? 'f' : 33;
            case KEY_J -> KEY_T == 23 ? 'j' : 36;
            case KEY_K -> KEY_T == 23 ? 'k' : 37;
            default -> 0;
        };
        var event = new KeyEvent(code, secondary, mods);
        // The test calls KeyboardHandler directly, after the platform event hook.
        KeybindMulti.onKeyInputPre(event, action);
        dispatch.invoke(mc.keyboardHandler, mc.getWindow().handle(), action, event);
    }

    private Screen screen() { return TestClient.screen(mc); }

    private void chord(int first, int second, int mods) throws Exception {
        key(first, PRESS, mods);
        if ((mods & MOD_CONTROL) == 0) key(first, REPEAT, mods);
        key(second, PRESS, mods);
        key(first, RELEASE, mods);
        key(second, RELEASE, mods);
    }

    private void expect(String id) {
        var current = screen();
        if (!(current instanceof GuiBase gui)) throw new AssertionError("Expected " + id + ", got " + current);
        var info = Registry.CONFIG_SCREEN.getModInfoFromConfigScreen(gui.getClass());
        if (info == null || !id.equals(info.modId())) throw new AssertionError(id + " != " + info);
        int performanceControls = net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("minecraft")
                .orElseThrow().getMetadata().getVersion().getFriendlyString().equals("26.3") ? 10 : 9;
        if (FIX.equals(id) && gui.children().size() != performanceControls && gui.children().size() != 11)
            throw new AssertionError("Controls: " + gui.children().size());
    }

    private void noLeaks() {
        if (mc.options.keyChat.isDown() || mc.options.keySwapOffhand.isDown()
                || mc.options.keyChat.consumeClick() || mc.options.keySwapOffhand.consumeClick())
            throw new AssertionError("Leaked T/F input");
    }

    private void click(int x, int y) {
        var event = new MouseButtonEvent(x, y, new MouseButtonInfo(MOUSE_BUTTON_LEFT, 0));
        var target = screen();
        target.mouseClicked(event, false);
        if (target == screen()) target.mouseReleased(event);
    }

    private void checkDimensionToggle(boolean expected) throws Exception {
        if (screen().children().size() != 10) return;
        var field = screen().getClass().getDeclaredField("fastDimension");
        field.setAccessible(true);
        if (field.getBoolean(screen()) != expected) throw new AssertionError("Unexpected dimension setting");
        control(9);
        if (field.getBoolean(screen()) == expected) throw new AssertionError("Dimension toggle failed");
    }

    private void control(int index) {
        var button = (AbstractWidget) screen().children().get(index);
        click(button.getX() + button.getWidth() / 2, button.getY() + button.getHeight() / 2);
    }

    private void dropdown() { click(screen().width - 36, 14); }

    private void tap(int code, int mods) throws Exception {
        key(code, PRESS, mods);
        key(code, RELEASE, mods);
    }

    private void checkSaved() throws Exception {
        var fix = Class.forName("litematica.fix.LitematicaFix");
        var load = fix.getDeclaredMethod("loadShortcut");
        load.setAccessible(true);
        Object binding = fix.getMethod("shortcut").invoke(null);
        if (!binding.equals(load.invoke(null))) throw new AssertionError("Binding did not round trip");
        System.out.println("CONFIG_PROBE saved and reread " + binding);
    }

    private void select(String id) {
        var ids = Registry.CONFIG_SCREEN.getAllModsWithConfigScreens().stream().map(m -> m.modId()).toList();
        int index = ids.indexOf(id);
        if (index < 0 || index != ids.lastIndexOf(id)) throw new AssertionError("Expected one " + id + " in " + ids);
        click(screen().width - 64, 33 + index * 18);
        expect(id);
        System.out.println("CONFIG_PROBE selected " + id + " from " + ids);
    }

    public void tick() throws Exception {
        if (Boolean.getBoolean("manualConfig")) {
            if (++ticks == 1) System.out.println("CONFIG_PROBE ready for window input");
            if (screen() != previous) {
                previous = screen();
                System.out.println("CONFIG_PROBE window input screen=" + previous);
                if (previous != null) TestClient.capture(mc);
            }
            if (ticks >= 3600) mc.stop();
            return;
        }
        switch (++ticks) {
            case 1 -> {
                if (screen() != null) throw new AssertionError("Not in game " + screen());
                chord(KEY_T, KEY_F, LOCKS);
                System.out.println("CONFIG_PROBE T+F locks=" + LOCKS + " screen=" + screen());
                if (Boolean.getBoolean("oldShortcut")) {
                    if (screen() != null) throw new AssertionError("Old bug not reproduced");
                    System.out.println("CONFIG_PROBE reproduced old shortcut failure");
                    mc.stop();
                    return;
                }
                expect(FIX);
                noLeaks();
            }
            case 6 -> { expect(FIX); TestClient.capture(mc); }
            case 9 -> {
                // Typing T and F into an existing screen must not replace it.
                Screen original = screen();
                chord(KEY_T, KEY_F, 0);
                if (original != screen()) throw new AssertionError("Shortcut inside GUI");
                control(0);
                expect(FIX);
                control(2);
                expect(FIX);
                checkDimensionToggle(false);
            }
            case 13 -> { TestClient.capture(mc); dropdown(); }
            case 17 -> TestClient.capture(mc);
            case 20 -> select("malilib");
            case 24 -> { expect("malilib"); dropdown(); }
            case 28 -> TestClient.capture(mc);
            case 31 -> select(FIX);
            case 34 -> { expect(FIX); dropdown(); }
            case 37 -> select("litematica");
            case 41 -> { expect("litematica"); dropdown(); }
            case 44 -> select(FIX);
            case 47 -> {
                expect(FIX);
                control(0);
                var preset = (AbstractWidget) screen().children().get(2);
                System.out.println("CONFIG_PROBE restored " + preset.getMessage().getString());
                if (!preset.getMessage().getString().contains(
                        net.minecraft.network.chat.Component.translatable("litematica_fix.config.profile1").getString()))
                    throw new AssertionError("Preset lost on switch");
                checkDimensionToggle(true);
                // Restore the original profile via real button clicks.
                for (int i = 0; i < 3; i++) control(2);
                control(1);
                if (screen() != null) throw new AssertionError("Done did not close");
                noLeaks();
            }
            case 51 -> {
                chord(KEY_F, KEY_T, 0);
                expect(FIX);
                noLeaks();
                screen().keyPressed(new KeyEvent(KEY_ESCAPE, 0, 0));
                if (screen() != null) throw new AssertionError("Escape did not close");
                chord(KEY_T, KEY_F, MOD_CONTROL);
                if (screen() != null) throw new AssertionError("Consumed Ctrl+T+F");
                mc.options.keyChat.consumeClick();
                mc.options.keySwapOffhand.consumeClick();
                noLeaks();
                System.out.println("CONFIG_PROBE reverse order, Escape and modifiers passed");
            }
            case 54 -> {
                key(KEY_F, PRESS, LOCKS);
                if (mc.options.keySwapOffhand.consumeClick()) throw new AssertionError("F fired early");
                key(KEY_F, RELEASE, LOCKS);
                if (!mc.options.keySwapOffhand.consumeClick()) throw new AssertionError("F did not fire");
                noLeaks();
                key(KEY_T, PRESS, LOCKS);
            }
            case 58 -> {
                if (screen() != null) throw new AssertionError("Chat opened too early");
                key(KEY_T, RELEASE, LOCKS);
            }
            case 62 -> {
                if (!(screen() instanceof ChatScreen)) throw new AssertionError("T did not open chat");
                chord(KEY_F, KEY_T, LOCKS);
                if (!(screen() instanceof ChatScreen)) throw new AssertionError("Chat was replaced");
                GuiBase.openGui(null);
                System.out.println("CONFIG_PROBE single F, single T and chat passed");
            }
            case 66 -> {
                MaLiLibConfigs.Generic.ENABLE_CONFIG_SWITCHER.setBooleanValue(false);
                chord(KEY_T, KEY_F, MOD_NUM_LOCK);
                expect(FIX);
                Screen original = screen();
                dropdown();
                click(screen().width - 64, 33);
                if (screen() != original) throw new AssertionError("Switcher did not respect MaLiLib setting");
                screen().onClose();
                MaLiLibConfigs.Generic.ENABLE_CONFIG_SWITCHER.setBooleanValue(switcher);
                noLeaks();
                System.out.println("CONFIG_PROBE disabled switcher respected");
            }
            case 70 -> key(KEY_T, PRESS, 0);
            case 74 -> {
                if (screen() != null) throw new AssertionError("Chat fired during held T");
                key(KEY_F, PRESS, 0);
                key(KEY_F, RELEASE, 0);
                key(KEY_T, RELEASE, 0);
                expect(FIX);
                noLeaks();
                var original = screen();
                dropdown();
                select(FIX);
                if (original != screen()) throw new AssertionError("Self-selection reset screen");
                screen().onClose();
                System.out.println("CONFIG_PROBE held chord and self-selection passed");
            }
            case 78 -> {
                if (screen() != null) throw new AssertionError("Unexpected screen after chord");
                noLeaks();
                chord(KEY_T, KEY_F, LOCKS);
                expect(FIX);
                control(9);
                tap(KEY_ESCAPE, 0);
                expect(FIX);
                control(9);
                chord(KEY_J, KEY_K, LOCKS);
            }
            case 82 -> {
                TestClient.capture(mc);
                control(1);
                checkSaved();
                chord(KEY_T, KEY_F, LOCKS);
                if (screen() != null || !mc.options.keyChat.consumeClick() || !mc.options.keySwapOffhand.consumeClick())
                    throw new AssertionError("Old T+F still intercepted");
                chord(KEY_K, KEY_J, 0);
                expect(FIX);
                control(10);
                tap(KEY_ESCAPE, 0);
                if (screen() != null) throw new AssertionError("Escape did not discard reset");
                chord(KEY_J, KEY_K, LOCKS);
                expect(FIX);
                System.out.println("CONFIG_PROBE custom chord, old keys released and discard passed");
            }
            case 86 -> {
                control(9);
                tap(KEY_K, MOD_CONTROL | LOCKS);
                dropdown();
                select("malilib");
                screen().onClose();
                checkSaved();
                tap(KEY_K, 0);
                if (screen() != null) throw new AssertionError("Missing modifier accepted");
                tap(KEY_K, Integer.lowestOneBit(MOD_CONTROL));
                expect(FIX);
                control(9);
                tap(KEY_J, 0);
                control(1);
                checkSaved();
                tap(KEY_J, LOCKS);
                expect(FIX);
                control(10);
                control(1);
                checkSaved();
                chord(KEY_T, KEY_F, LOCKS);
                expect(FIX);
                screen().onClose();
                noLeaks();
                System.out.println("CONFIG_PROBE modifier, single key and reset passed");
                System.out.println("CONFIG_PROBE PASS");
                mc.stop();
            }
        }
    }
}
