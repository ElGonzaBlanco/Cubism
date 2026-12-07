package dev.cubism.client.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/** A button for one band of a flat cube, with the icon and name of its block. */
final class BandButton extends AbstractButton {
	private final Runnable onPress;
	private Block block = Blocks.AIR;

	BandButton(Component band, Runnable onPress) {
		super(0, 0, 100, 20, Component.empty());
		this.onPress = onPress;
		this.setTooltip(Tooltip.create(band));
	}

	void show(Block block) {
		this.block = block;
		this.setMessage(BlockPickerScreen.name(block));
	}

	@Override
	public void onPress() {
		this.onPress.run();
	}

	@Override
	public void renderString(GuiGraphics graphics, net.minecraft.client.gui.Font font, int color) {
		// Rendered shifted right of the block icon in renderWidget.
	}

	@Override
	protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float a) {
		super.renderWidget(graphics, mouseX, mouseY, a);
		graphics.renderFakeItem(BlockPickerScreen.icon(this.block), this.getX() + 2, this.getY() + 2);
		renderScrollingString(
			graphics, Minecraft.getInstance().font, this.getMessage(),
			this.getX() + 20, this.getY(), this.getX() + this.getWidth() - 2, this.getY() + this.getHeight(), 0xFFFFFFFF
		);
	}

	@Override
	protected void updateWidgetNarration(NarrationElementOutput output) {
		this.defaultButtonNarrationText(output);
	}
}
