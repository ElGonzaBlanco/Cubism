package dev.cubism.client.gui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.function.Consumer;

/** A compass icon that switches the direction markers of the cube preview on and off. */
final class CompassToggle extends AbstractWidget {
	private static final int SIZE = 20;
	private static final ResourceLocation ICON = ResourceLocation.withDefaultNamespace("textures/item/compass_16.png");
	private final Consumer<Boolean> onChange;
	private boolean on = true;

	CompassToggle(Consumer<Boolean> onChange) {
		super(0, 0, SIZE, SIZE, Component.translatable("cubism.customize.compass"));
		this.onChange = onChange;
		this.setTooltip(Tooltip.create(Component.translatable("cubism.customize.compass.tooltip")));
	}

	@Override
	public void onClick(double mouseX, double mouseY) {
		this.on = !this.on;
		this.onChange.accept(this.on);
	}

	@Override
	protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float a) {
		int x = this.getX();
		int y = this.getY();
		float shade = this.on ? 1.0F : this.isHovered() ? 0.69F : 0.44F;
		graphics.setColor(shade, shade, shade, 1.0F);
		graphics.blit(ICON, x + 2, y + 2, 0.0F, 0.0F, 16, 16, 16, 16);
		graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
	}

	@Override
	protected void updateWidgetNarration(NarrationElementOutput output) {
		this.defaultButtonNarrationText(output);
	}
}
