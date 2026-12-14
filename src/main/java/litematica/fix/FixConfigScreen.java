package litematica.fix;

import com.mojang.blaze3d.platform.InputConstants;
import fi.dy.masa.litematica.config.Configs;
import fi.dy.masa.malilib.MaLiLibConfigs;
import fi.dy.masa.malilib.config.options.ConfigInteger;
import fi.dy.masa.malilib.gui.GuiBase;
import fi.dy.masa.malilib.gui.widgets.WidgetDropDownList;
import fi.dy.masa.malilib.registry.Registry;
import fi.dy.masa.malilib.render.GuiContext;
import fi.dy.masa.malilib.util.data.ModInfo;
import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;
import ml.mypals.litematicafastmove.config.FastMoveConfig;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

public final class FixConfigScreen extends GuiBase {
    private boolean selected = LitematicaFix.isEnabled();
    private boolean entities = LitematicaFix.entityPreview();
    private boolean iris = LitematicaFix.shaderSetting();
    private boolean fast = FastMoveConfig.isFastMoveEnabled();
    private boolean fastDimension = FastMoveConfig.FAST_DIMENSION.getBooleanValue();
    private boolean smooth = FastMoveConfig.MOVE_SMOOTHING_MS.getDoubleValue() > 0;
    private boolean parallel = FastMoveConfig.MESH_BUILDER_THREADS.getIntegerValue() != 1;
    private int delay = FastMoveConfig.COMMIT_DELAY_MS.getIntegerValue();
    private Component error;
    private ConfigShortcut shortcut = LitematicaFix.shortcut();
    private Button shortcutButton;
    private Button resetButton;
    private boolean recording;
    private ConfigShortcut candidate;
    private boolean performance;
    private static final int[][] PRESETS = {
        {0, 0, 0, 0, 0, 0}, {12, 6, 8, 6, 4, 1}, {8, 4, 6, 4, 3, 2}, {6, -1, 4, 2, 2, 3}
    };
    private static final String[] DISTANCES = {"blocks", "lines", "faces", "entities", "tiles"};
    private static final List<ConfigInteger> OPTIONS = List.of(
            FastMoveConfig.BLOCKS, FastMoveConfig.LINES, FastMoveConfig.FACES, FastMoveConfig.ENTITIES,
            FastMoveConfig.TILES, FastMoveConfig.SORT_MODE);
    private final int[] values = OPTIONS.stream().mapToInt(v -> v.getIntegerValue()).toArray();

    private static Component label(String key) {
        return Component.translatable("litematica_fix.config." + key);
    }

    private int preset() {
        for (int i = 0; i < PRESETS.length; i++)
            if (java.util.Arrays.equals(values, PRESETS[i])) return i;
        return 4;
    }

    private void applyPreset(int index) {
        System.arraycopy(PRESETS[index], 0, values, 0, values.length);
        rebuildWidgets();
    }

    private void renderOptions(int x, int y) {
        addRenderableWidget(Button.builder(Component.translatable("litematica_fix.config.preset", label("profile" + preset())),
                b -> applyPreset((preset() + 1) % PRESETS.length)).bounds(x, y, 300, 20).build());
        for (int i = 0; i < DISTANCES.length; i++) {
            int slot = i;
            var choices = new java.util.TreeSet<>(List.of(0, 2, 3, 4, 6, 8, 10, 12, 16, 20, 24, 32, 48, 64, values[i]));
            if (i > 0) choices.add(-1);
            addRenderableWidget(CycleButton.<Integer>builder(v -> v == 0 ? label("inherit") :
                    v < 0 ? CommonComponents.OPTION_OFF : Component.translatable("litematica_fix.config.chunks", v), values[i])
                    .withValues(choices).create(x, y + 22 * (i + 1), 300, 20, label(DISTANCES[i]),
                            (b, v) -> {
                                values[slot] = v;
                                rebuildWidgets();
                            }));
        }
        addRenderableWidget(CycleButton.<Integer>builder(v -> label("sort" + v), values[5])
                .withValues(0, 1, 2, 3).create(x, y + 132, 300, 20, label("sort"), (b, v) -> {
                    values[5] = v;
                    rebuildWidgets();
                }));
        if (FastMoveConfig.SUPPORTS_FAST_DIMENSION) toggle("fastDimension", fastDimension, y + 154, v -> fastDimension = v);
    }

    public FixConfigScreen(Screen parent) {
        setTitle(LitematicaFix.MOD_INFO.modName());
        setParent(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return true;
    }

    private void addConfigSwitcher() {
        if (!MaLiLibConfigs.Generic.ENABLE_CONFIG_SWITCHER.getBooleanValue()) return;
        // Use the same widget, placement and live mod list as GuiConfigsBase.
        addWidget(new WidgetDropDownList<ModInfo>(width - 155, 6, 130, 18, 200, 10,
                Registry.CONFIG_SCREEN.getAllModsWithConfigScreens(), ModInfo::modName) {
            @Override
            protected void setSelectedEntry(int index) {
                super.setSelectedEntry(index);
                ModInfo target = getSelectedEntry();
                setSelectedEntry(LitematicaFix.MOD_INFO);
                if (target == null || target.modId().equals(LitematicaFix.MOD_INFO.modId())) return;
                if (target.configScreenSupplier() != null && applyChanges()) {
                    GuiBase.openGui(target.configScreenSupplier().get());
                }
            }
        }.setSelectedEntry(LitematicaFix.MOD_INFO));
    }

    @Override
    public void initGui() {
        super.initGui();
        recording = false;
        candidate = null;
        addConfigSwitcher();
        int x = width / 2 - 150;
        int y = height / 2 - (performance && !FastMoveConfig.SUPPORTS_FAST_DIMENSION ? 80 : 92);
        int footer = y + (performance && !FastMoveConfig.SUPPORTS_FAST_DIMENSION ? 158 : 180);
        addRenderableWidget(Button.builder(label(performance ? "general" : "performance"), b -> {
            performance = !performance;
            rebuildWidgets();
        }).bounds(x, footer, 148, 20).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, button -> save())
                .bounds(x + 152, footer, 148, 20).build());
        if (performance) {
            renderOptions(x, y);
            return;
        }
        toggle("fixServuxPasteRouting", selected, y, v -> selected = v);
        toggle("entityPreview", entities, y + 22, v -> entities = v);
        toggle("fast", fast, y + 44, v -> fast = v);
        toggle("smooth", smooth, y + 66, v -> smooth = v);
        toggle("parallel", parallel, y + 88, v -> parallel = v);
        var delays = new java.util.TreeSet<>(List.of(0, 250, 500, 1000, 1500, 2000, 3000, 5000, delay));
        addRenderableWidget(CycleButton.<Integer>builder(v -> Component.literal(v + " ms"), delay)
                .withValues(delays).create(x, y + 110, 300, 20,
                Component.translatable("litematica_fix.config.delay"), (button, value) -> delay = value));
        toggle("iris", iris, y + 132, v -> iris = v);
        shortcutButton = addRenderableWidget(Button.builder(Component.empty(), b -> {
            recording = true;
            b.setMessage(label("record"));
        }).bounds(x, y + 154, 232, 20).build());
        resetButton = addRenderableWidget(Button.builder(label("reset"), b -> setShortcut(ConfigShortcut.DEFAULT))
                .bounds(x + 236, y + 154, 64, 20).build());
        setShortcut(shortcut);
    }

    private void setShortcut(ConfigShortcut value) {
        shortcut = value;
        candidate = null;
        recording = false;
        shortcutButton.setMessage(Component.translatable("litematica_fix.config.shortcut", value.display()));
        resetButton.active = !value.equals(ConfigShortcut.DEFAULT);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (recording) setShortcut(shortcut);
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (!recording) return super.keyPressed(event);
        if (event.key() == InputConstants.KEY_ESCAPE) {
            setShortcut(shortcut);
            return true;
        }
        var key = InputConstants.getKey(event);
        if (!ConfigShortcut.bindable(key)) return true;
        var options = minecraft.options;
        if ((event.modifiers() & InputConstants.MOD_SUPER) != 0 || options.keyDebugModifier.matches(event)
                || options.keyFullscreen.matches(event) || options.keyScreenshot.matches(event)) {
            candidate = null;
            shortcutButton.setMessage(label("reserved"));
            return true;
        }
        if (candidate == null) {
            candidate = new ConfigShortcut(ConfigShortcut.modifiersOf(event), key, null);
            shortcutButton.setMessage(Component.literal("> ").append(candidate.display()).append(" <"));
        } else if (!candidate.contains(key) && candidate.matchesModifiers(event)) {
            setShortcut(new ConfigShortcut(candidate.modifiers(), candidate.first(), key));
        }
        return true;
    }

    @Override
    public boolean keyReleased(KeyEvent event) {
        if (!recording) return super.keyReleased(event);
        // Releasing the first key without pressing a second records a single key.
        if (candidate != null && candidate.contains(InputConstants.getKey(event))) setShortcut(candidate);
        return true;
    }

    private void toggle(String key, boolean initial, int y, Consumer<Boolean> update) {
        addRenderableWidget(CycleButton.onOffBuilder(initial).create(width / 2 - 150, y, 300, 20,
                Component.translatable("litematica_fix.config." + key), (button, value) -> update.accept(value)));
    }

    @Override
    protected void clearWidgets() {
        // GuiBase owns the MaLiLib widgets, Screen owns the vanilla cycle buttons.
        super.clearWidgets();
        List.copyOf(children()).forEach(this::removeWidget);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        GuiContext context = GuiContext.fromGuiGraphics(graphics);
        context.nextStratum();
        drawScreenBackground(context, mouseX, mouseY);
        drawTitle(context, mouseX, mouseY, delta);
        for (var child : children()) {
            if (child instanceof Renderable widget) widget.extractRenderState(graphics, mouseX, mouseY, delta);
        }
        // The switcher must cover the vanilla buttons when its list is expanded.
        context.nextStratum();
        drawWidgets(context, mouseX, mouseY);
        drawHoveredWidget(context, mouseX, mouseY);
        if (error != null) {
            graphics.centeredText(font, error, width / 2, height - 10, 0xFFFF5555);
        }
    }

    private void save() {
        if (applyChanges()) onClose();
    }

    private boolean applyChanges() {
        if (selected != LitematicaFix.isEnabled() || entities != LitematicaFix.entityPreview()
                || iris != LitematicaFix.shaderSetting() || !shortcut.equals(LitematicaFix.shortcut())) {
            try {
                LitematicaFix.saveSetting(selected, entities, iris, shortcut);
            } catch (IOException | IllegalArgumentException exception) {
                error = Component.translatable("litematica_fix.config.save_error");
                return false;
            }
        }
        boolean changed = fast != FastMoveConfig.isFastMoveEnabled();
        if (changed) {
            var manager = fi.dy.masa.litematica.data.DataManager.getSchematicPlacementManager();
            if (manager != null) ((ml.mypals.litematicafastmove.sync.IFastMoveManager) manager).litematicafastmove$commitAll();
            FastMoveConfig.ENABLE_FAST_MOVE.setBooleanValue(fast);
        }
        if (smooth != (FastMoveConfig.MOVE_SMOOTHING_MS.getDoubleValue() > 0)) {
            FastMoveConfig.MOVE_SMOOTHING_MS.setDoubleValue(smooth ? 60 : 0);
            changed = true;
        }
        if (parallel != (FastMoveConfig.MESH_BUILDER_THREADS.getIntegerValue() != 1)) {
            FastMoveConfig.MESH_BUILDER_THREADS.setIntegerValue(parallel ? 0 : 1);
            changed = true;
        }
        if (delay != FastMoveConfig.COMMIT_DELAY_MS.getIntegerValue()) {
            FastMoveConfig.COMMIT_DELAY_MS.setIntegerValue(delay);
            changed = true;
        }
        for (int i = 0; i < values.length; i++) {
            if (values[i] != OPTIONS.get(i).getIntegerValue()) {
                OPTIONS.get(i).setIntegerValue(values[i]);
                changed = true;
            }
        }
        if (FastMoveConfig.SUPPORTS_FAST_DIMENSION && fastDimension != FastMoveConfig.FAST_DIMENSION.getBooleanValue()) {
            FastMoveConfig.FAST_DIMENSION.setBooleanValue(fastDimension);
            changed = true;
        }
        if (changed) Configs.saveToFile();
        return true;
    }

    @Override
    public void onClose() {
        GuiBase.openGui(getParent());
    }
}
