package dev.cubism.client.gui;

import dev.cubism.cube.CubePlanetMath;
import dev.cubism.worldgen.CubePregen;
import dev.cubism.worldgen.CubeSettings;
import dev.cubism.worldgen.FlatLayers;
import dev.cubism.worldgen.structure.StrongholdPositions;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.layouts.HeaderAndFooterLayout;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

/** Size, climate, pre-generation and edge rounding of the cube. Done gives the new settings to the Customize screen. */
final class CubeSettingsScreen extends Screen {
	private static final int WIDTH = 310;

	private final Screen parent;
	private final Consumer<CubeSettings> onDone;
	private HeaderAndFooterLayout layout = new HeaderAndFooterLayout(this);
	private CubeSettings settings;
	private StringWidget pregenLabel;
	private CycleButton<CubeSettings.Pregen> pregenButton;

	CubeSettingsScreen(Screen parent, CubeSettings settings, Consumer<CubeSettings> onDone) {
		super(Component.translatable("cubism.customize.settings.title"));
		this.parent = parent;
		this.settings = settings;
		this.onDone = onDone;
	}

	@Override
	protected void init() {
		this.layout = new HeaderAndFooterLayout(this);
		this.layout.addTitleHeader(this.title, this.font);
		LinearLayout content = this.layout.addToContents(LinearLayout.vertical().spacing(6));
		content.defaultCellSetting().alignHorizontallyCenter();
		int half = (WIDTH - 8) / 2;

		LinearLayout row1 = content.addChild(LinearLayout.horizontal().spacing(8));
		row1.addChild(CycleButton.<Integer>builder(CubeSettingsScreen::sizeName)
			.withValues(sizes(this.settings.diameterChunks()))
			.withInitialValue(this.settings.diameterChunks())
			.withTooltip(diameter -> Tooltip.create(Component.translatable(
				"cubism.customize.size.tooltip", diameter, diameter * 16, StrongholdPositions.count(diameter)
			)))
			.create(0, 0, half, 20, Component.translatable("cubism.customize.size"), (button, diameter) -> {
				this.update(this.settings.withDiameter(diameter).withPregen(defaultPregen(diameter)).clampEdgeRounding());
				this.pregenButton.setValue(this.settings.pregen());
			}));
		row1.addChild(CycleButton.<CubeSettings.ClimateMode>builder(
				mode -> Component.translatable("cubism.customize.climate.mode." + mode.getSerializedName())
			)
			.withValues(CubeSettings.ClimateMode.values())
			.withInitialValue(this.settings.climate())
			.create(0, 0, half, 20, Component.translatable("cubism.customize.climate"), (button, mode) -> this.update(this.settings.withClimate(mode))));

		LinearLayout row2 = content.addChild(LinearLayout.horizontal().spacing(8));
		row2.addChild(slider(
			half, CubeSettings.MIN_CLIMATE_SHIFT, CubeSettings.MAX_CLIMATE_SHIFT, this.settings.temperature(),
			shift -> climateText("cubism.customize.temperature", shift), shift -> this.update(this.settings.withTemperature(shift))
		));
		row2.addChild(slider(
			half, CubeSettings.MIN_CLIMATE_SHIFT, CubeSettings.MAX_CLIMATE_SHIFT, this.settings.humidity(),
			shift -> climateText("cubism.customize.humidity", shift), shift -> this.update(this.settings.withHumidity(shift))
		));

		LinearLayout row3 = content.addChild(LinearLayout.horizontal().spacing(8));
		row3.addChild(slider(
			half, CubeSettings.MIN_CLIMATE_SHIFT, CubeSettings.MAX_CLIMATE_SHIFT, this.settings.land(),
			shift -> climateText("cubism.customize.land", shift), shift -> this.update(this.settings.withLand(shift))
		));
		AbstractSliderButton rounding = row3.addChild(slider(
			half, CubePlanetMath.MIN_EDGE_ROUNDING, CubePlanetMath.MAX_EDGE_ROUNDING, this.settings.edgeRounding(),
			blocks -> Component.translatable("cubism.customize.edge_rounding", blocks),
			blocks -> this.update(this.settings.withEdgeRounding(blocks))
		));
		rounding.setTooltip(Tooltip.create(Component.translatable("cubism.customize.edge_rounding.tooltip")));

		LinearLayout row4 = content.addChild(LinearLayout.horizontal().spacing(8));
		IntSlider[] depthSliders = new IntSlider[2];
		depthSliders[0] = row4.addChild(slider(
			half, 1, CubePlanetMath.MAX_CRUST_DEPTH - 1, this.settings.deepslateDepth(),
			blocks -> Component.translatable("cubism.customize.deepslate_depth", blocks),
			blocks -> {
				int core = Math.max(blocks + 1, this.settings.coreDepth());
				this.update(this.settings.withLayerDepths(blocks, core));
				if (depthSliders[1] != null) depthSliders[1].setIntValue(core);
			}
		));
		depthSliders[1] = row4.addChild(slider(
			half, 2, CubePlanetMath.MAX_CRUST_DEPTH, this.settings.coreDepth(),
			blocks -> Component.translatable("cubism.customize.core_depth", blocks),
			blocks -> {
				int deepslate = Math.min(this.settings.deepslateDepth(), blocks - 1);
				this.update(this.settings.withLayerDepths(deepslate, blocks));
				if (depthSliders[0] != null) depthSliders[0].setIntValue(deepslate);
			}
		));

		LinearLayout row5 = content.addChild(LinearLayout.horizontal().spacing(8));
		this.pregenButton = row5.addChild(CycleButton.<CubeSettings.Pregen>builder(
				pregen -> Component.translatable("cubism.customize.pregen." + pregen.getSerializedName())
			)
			.withValues(CubeSettings.Pregen.values())
			.withInitialValue(this.settings.pregen())
			.create(0, 0, half, 20, Component.translatable("cubism.customize.pregen"), (button, pregen) -> this.update(this.settings.withPregen(pregen))));
		row5.addChild(CycleButton.onOffBuilder(this.settings.extraItemSources())
			.withTooltip(value -> Tooltip.create(Component.translatable("cubism.customize.extra_item_sources.tooltip")))
			.create(0, 0, half, 20, Component.translatable("cubism.customize.extra_item_sources"), (button, value) -> this.update(this.settings.withExtraItemSources(value))));

		LinearLayout row6 = content.addChild(LinearLayout.horizontal().spacing(4));
		BandButton[] bandButtons = new BandButton[3];
		int bandW = (WIDTH - 80 - 12) / 3;
		row6.addChild(CycleButton.onOffBuilder(this.settings.flat().isPresent())
			.create(0, 0, 80, 20, Component.translatable("cubism.customize.flat"), (button, on) -> {
				FlatLayers flat = on ? this.settings.flat().orElse(FlatLayers.DEFAULT) : null;
				this.update(this.settings.withFlat(Optional.ofNullable(flat)));
				for (int b = 0; b < 3; b++) {
					bandButtons[b].active = on;
					bandButtons[b].show((flat != null ? flat : FlatLayers.DEFAULT).band(b));
				}
			}));
		for (int b = 0; b < 3; b++) {
			int band = b;
			FlatLayers currentFlat = this.settings.flat().orElse(FlatLayers.DEFAULT);
			bandButtons[b] = row6.addChild(new BandButton(Component.translatable("cubism.customize.flat.band." + band), () -> {
				FlatLayers layers = this.settings.flat().orElse(FlatLayers.DEFAULT);
				this.minecraft.setScreen(new BlockPickerScreen(
					this, Component.translatable("cubism.customize.flat.band." + band), layers.band(band),
					picked -> {
						FlatLayers next = layers.withBand(band, picked);
						this.update(this.settings.withFlat(Optional.of(next)));
						bandButtons[band].show(picked);
					}
				));
			}));
			bandButtons[b].setWidth(bandW);
			bandButtons[b].active = this.settings.flat().isPresent();
			bandButtons[b].show(currentFlat.band(b));
		}

		this.pregenLabel = content.addChild(new StringWidget(WIDTH, 12, Component.empty(), this.font));
		this.update(this.settings);

		LinearLayout footer = this.layout.addToFooter(LinearLayout.horizontal().spacing(8));
		footer.addChild(Button.builder(CommonComponents.GUI_DONE, button -> {
			this.onDone.accept(this.settings);
			this.onClose();
		}).build());
		footer.addChild(Button.builder(CommonComponents.GUI_CANCEL, button -> this.onClose()).build());

		this.layout.visitWidgets(this::addRenderableWidget);
		this.repositionElements();
	}

	/** The sizes on offer, closer together at the small end, where a few chunks change a cube more. */
	private static final int[] SIZES = {24, 32, 48, 80, 128};
	private static final String[] SIZE_NAMES = {"tiny", "small", "medium", "large", "huge"};

	/** The three sizes, and the size of the world if a world preset gave it another one. */
	private static List<Integer> sizes(int current) {
		List<Integer> sizes = new ArrayList<>();
		for (int size : SIZES) {
			sizes.add(size);
		}
		if (!sizes.contains(current)) {
			sizes.add(current);
			sizes.sort(null);
		}
		return sizes;
	}

	private static Component sizeName(int diameter) {
		for (int i = 0; i < SIZES.length; i++) {
			if (SIZES[i] == diameter) {
				return Component.translatable("cubism.customize.size." + SIZE_NAMES[i]);
			}
		}
		return Component.translatable("cubism.customize.size.custom", diameter);
	}

	/** A whole small cube generates in moments. On a larger cube, the spawn face alone shows the planet sooner. */
	private static CubeSettings.Pregen defaultPregen(int diameter) {
		return diameter <= SIZES[1] ? CubeSettings.Pregen.CUBE : CubeSettings.Pregen.SPAWN_FACE;
	}

	private static Component climateText(String key, int shift) {
		return Component.translatable(key, shift == 0 ? Component.translatable("cubism.customize.climate.normal") : Component.literal(String.format("%+d%%", shift)));
	}

	private static final class IntSlider extends AbstractSliderButton {
		private final int min;
		private final int max;
		private final IntFunction<Component> text;
		private final IntConsumer onChange;
		private int current;

		IntSlider(int width, int min, int max, int initial, IntFunction<Component> text, IntConsumer onChange) {
			super(0, 0, width, 20, text.apply(initial), (double) (initial - min) / (max - min));
			this.min = min;
			this.max = max;
			this.text = text;
			this.onChange = onChange;
			this.current = initial;
		}

		void setIntValue(int value) {
			int clamped = Mth.clamp(value, this.min, this.max);
			if (clamped == this.current) return;
			this.current = clamped;
			this.value = (double) (clamped - this.min) / (this.max - this.min);
			this.updateMessage();
		}

		@Override
		protected void updateMessage() {
			this.setMessage(this.text.apply(this.current));
		}

		@Override
		protected void applyValue() {
			this.current = Mth.clamp(this.min + (int) Math.round(this.value * (this.max - this.min)), this.min, this.max);
			this.onChange.accept(this.current);
		}
	}

	private static IntSlider slider(int width, int min, int max, int initial, IntFunction<Component> text, IntConsumer onChange) {
		return new IntSlider(width, min, max, initial, text, onChange);
	}

	private void update(CubeSettings settings) {
		this.settings = settings;
		this.pregenLabel.setMessage(settings.pregen() == CubeSettings.Pregen.OFF
			? Component.translatable("cubism.customize.pregen.none")
			: Component.translatable("cubism.customize.pregen.columns", CubePregen.count(settings)));
	}

	@Override
	protected void repositionElements() {
		this.layout.arrangeElements();
	}

	@Override
	public void onClose() {
		this.minecraft.setScreen(this.parent);
	}
}
