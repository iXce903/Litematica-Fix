package litematica.fix;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.InputConstants.Key;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

import static com.mojang.blaze3d.platform.InputConstants.*;

/** Store Minecraft key names, since the native codes differ between GLFW and SDL. */
public record ConfigShortcut(int modifiers, Key first, Key second) {
    public static final ConfigShortcut DEFAULT = new ConfigShortcut(0,
            InputConstants.getKey(new KeyEvent(KEY_T, 0, 0)), InputConstants.getKey(new KeyEvent(KEY_F, 0, 0)));

    public ConfigShortcut {
        if (!bindable(first) || (second != null && (!bindable(second) || first.equals(second)))) {
            throw new IllegalArgumentException("Invalid shortcut keys");
        }
    }

    static boolean bindable(Key key) {
        String name = key.getName();
        return name.startsWith("key.keyboard.") && !key.equals(UNKNOWN) && key.getValue() != KEY_ESCAPE
                && !name.endsWith(".shift") && !name.endsWith(".control")
                && !name.endsWith(".alt") && !name.endsWith(".win");
    }

    // SDL distinguishes left/right modifiers. Ignore Caps/Num Lock on both platforms.
    static int modifiersOf(KeyEvent event) {
        int mods = event.modifiers();
        return ((mods & MOD_CONTROL) != 0 ? MOD_CONTROL : 0) | ((mods & MOD_SHIFT) != 0 ? MOD_SHIFT : 0)
                | ((mods & MOD_ALT) != 0 ? MOD_ALT : 0) | (mods & MOD_SUPER);
    }

    public boolean contains(Key key) {
        return first.equals(key) || key.equals(second);
    }

    public boolean matchesModifiers(KeyEvent event) {
        return modifiers == modifiersOf(event);
    }

    private String prefix() {
        return ((modifiers & MOD_CONTROL) != 0 ? "Ctrl+" : "")
                + ((modifiers & MOD_SHIFT) != 0 ? "Shift+" : "")
                + ((modifiers & MOD_ALT) != 0 ? "Alt+" : "");
    }

    Component display() {
        var text = Component.literal(prefix()).append(first.getDisplayName());
        return second == null ? text : text.append(" + ").append(second.getDisplayName());
    }

    String encode() {
        return prefix() + first.getName() + (second == null ? "" : "+" + second.getName());
    }

    static ConfigShortcut decode(String value) {
        int mods = 0;
        Key first = null, second = null;
        for (String part : value.split("\\+", -1)) {
            switch (part) {
                case "Ctrl" -> mods |= MOD_CONTROL;
                case "Shift" -> mods |= MOD_SHIFT;
                case "Alt" -> mods |= MOD_ALT;
                default -> {
                    if (!part.startsWith("key.keyboard.") || second != null) throw new IllegalArgumentException(value);
                    if (first == null) first = InputConstants.getKey(part);
                    else second = InputConstants.getKey(part);
                }
            }
        }
        if (first == null) throw new IllegalArgumentException(value);
        return new ConfigShortcut(mods, first, second);
    }
}
