package litematica.fix;

import java.io.IOException;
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
    private Component error;

    public FixConfigScreen(Screen parent) {
        super(Component.literal("Litematica Fix"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int buttonWidth = Math.min(300, width - 20);
        addRenderableWidget(CycleButton.onOffBuilder(selected).create((width - buttonWidth) / 2,
                height / 2 - 10, buttonWidth, 20, Component.translatable("litematica_fix.config.fixServuxPasteRouting"),
                (button, value) -> selected = value));
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, button -> save())
                .bounds(width / 2 - 75, height / 2 + 24, 150, 20).build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.centeredText(font, title, width / 2, height / 2 - 36, 0xFFFFFFFF);
        if (error != null) {
            graphics.centeredText(font, error, width / 2, height / 2 + 52, 0xFFFF5555);
        }
    }

    private void save() {
        if (selected != LitematicaFix.isEnabled()) {
            try {
                LitematicaFix.saveSetting(selected);
            } catch (IOException | IllegalArgumentException exception) {
                error = Component.translatable("litematica_fix.config.save_error");
                return;
            }
        }
        onClose();
    }

    @Override
    public void onClose() {
        GuiBase.openGui(parent);
    }
}
