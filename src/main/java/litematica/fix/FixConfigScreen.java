package litematica.fix;

import java.io.IOException;
import ml.mypals.litematicafastmove.config.FastMoveConfig;
import fi.dy.masa.litematica.config.Configs;
import java.util.function.Consumer;
import fi.dy.masa.malilib.gui.GuiBase;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

public final class FixConfigScreen extends Screen {
    private final Screen parent;
    private boolean selected = LitematicaFix.isEnabled();
    private boolean entities = LitematicaFix.entityPreview();
    private boolean iris = LitematicaFix.shaderSetting();
    private boolean fast = FastMoveConfig.isFastMoveEnabled();
    private boolean smooth = FastMoveConfig.MOVE_SMOOTHING_MS.getDoubleValue() > 0;
    private boolean parallel = FastMoveConfig.MESH_BUILDER_THREADS.getIntegerValue() != 1;
    private int delay = FastMoveConfig.COMMIT_DELAY_MS.getIntegerValue();
    private Component error;
    private boolean performance;
    private static final int[][] PRESETS = {
        {0, 0, 0, 0, 0, 0}, {12, 6, 8, 6, 4, 1}, {8, 4, 6, 4, 3, 2}, {6, -1, 4, 2, 2, 3}
    };
    private static final String[] DISTANCES = {"blocks", "lines", "faces", "entities", "tiles"};
    private static final java.util.List<fi.dy.masa.malilib.config.options.ConfigInteger> OPTIONS = java.util.List.of(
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
            var choices = new java.util.TreeSet<>(java.util.List.of(0, 2, 3, 4, 6, 8, 10, 12, 16, 20, 24, 32, 48, 64, values[i]));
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
    }

    public FixConfigScreen(Screen parent) {
        super(Component.literal("Litematica Fix"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int x = width / 2 - 150;
        int y = height / 2 - 80;
        addRenderableWidget(Button.builder(label(performance ? "general" : "performance"), b -> {
            performance = !performance;
            rebuildWidgets();
        }).bounds(x, y + 158, 148, 20).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, button -> save())
                .bounds(x + 152, y + 158, 148, 20).build());
        if (performance) {
            renderOptions(x, y);
            return;
        }
        toggle("fixServuxPasteRouting", selected, y, v -> selected = v);
        toggle("entityPreview", entities, y + 22, v -> entities = v);
        toggle("fast", fast, y + 44, v -> fast = v);
        toggle("smooth", smooth, y + 66, v -> smooth = v);
        toggle("parallel", parallel, y + 88, v -> parallel = v);
        var delays = new java.util.TreeSet<>(java.util.List.of(0, 250, 500, 1000, 1500, 2000, 3000, 5000, delay));
        addRenderableWidget(CycleButton.<Integer>builder(v -> Component.literal(v + " ms"), delay)
                .withValues(delays).create(x, y + 110, 300, 20,
                Component.translatable("litematica_fix.config.delay"), (button, value) -> delay = value));
        toggle("iris", iris, y + 132, v -> iris = v);
    }

    private void toggle(String key, boolean initial, int y, Consumer<Boolean> update) {
        addRenderableWidget(CycleButton.onOffBuilder(initial).create(width / 2 - 150, y, 300, 20,
                Component.translatable("litematica_fix.config." + key), (button, value) -> update.accept(value)));
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.centeredText(font, title, width / 2, height / 2 - 101, 0xFFFFFFFF);
        if (error != null) {
            graphics.centeredText(font, error, width / 2, height / 2 + 102, 0xFFFF5555);
        }
    }

    private void save() {
        if (selected != LitematicaFix.isEnabled() || entities != LitematicaFix.entityPreview() || iris != LitematicaFix.shaderSetting()) {
            try {
                LitematicaFix.saveSetting(selected, entities, iris);
            } catch (IOException | IllegalArgumentException exception) {
                error = Component.translatable("litematica_fix.config.save_error");
                return;
            }
        }
        if (fast != FastMoveConfig.isFastMoveEnabled()) {
            var manager = fi.dy.masa.litematica.data.DataManager.getSchematicPlacementManager();
            if (manager != null) ((ml.mypals.litematicafastmove.sync.IFastMoveManager) manager).litematicafastmove$commitAll();
            FastMoveConfig.ENABLE_FAST_MOVE.setBooleanValue(fast);
        }
        if (smooth != (FastMoveConfig.MOVE_SMOOTHING_MS.getDoubleValue() > 0))
            FastMoveConfig.MOVE_SMOOTHING_MS.setDoubleValue(smooth ? 60 : 0);
        if (parallel != (FastMoveConfig.MESH_BUILDER_THREADS.getIntegerValue() != 1))
            FastMoveConfig.MESH_BUILDER_THREADS.setIntegerValue(parallel ? 0 : 1);
        FastMoveConfig.COMMIT_DELAY_MS.setIntegerValue(delay);
        for (int i = 0; i < values.length; i++) OPTIONS.get(i).setIntegerValue(values[i]);
        Configs.saveToFile();
        onClose();
    }

    @Override
    public void onClose() {
        GuiBase.openGui(parent);
    }
}
