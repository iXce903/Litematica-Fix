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

    public FixConfigScreen(Screen parent) {
        super(Component.literal("Litematica Fix"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int x = width / 2 - 150;
        int y = height / 2 - 80;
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
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, button -> save())
                .bounds(width / 2 - 75, y + 158, 150, 20).build());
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
        Configs.saveToFile();
        onClose();
    }

    @Override
    public void onClose() {
        GuiBase.openGui(parent);
    }
}
