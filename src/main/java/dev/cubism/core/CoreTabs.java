package dev.cubism.core;

import dev.cubism.CubismMod;
import dev.cubism.gas.GasFluids;
import dev.cubism.gas.GasHarvesterBlockEntity;
import dev.cubism.gas.SkyMantaEntity;
import dev.cubism.gravity.GravityLock;
import dev.cubism.space.SpaceResources;
import dev.cubism.suits.SpaceSuits;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Dedicated creative mode tab for all Cubism items and blocks. */
public final class CoreTabs {
	private static final DeferredRegister<CreativeModeTab> CREATIVE_MODE_TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, CubismMod.MOD_ID);

	public static final DeferredHolder<CreativeModeTab, CreativeModeTab> MOD_TAB = CREATIVE_MODE_TABS.register(
		"mod_tab",
		() -> CreativeModeTab.builder()
			.title(Component.translatable("itemGroup.cubism.mod_tab"))
			.icon(() -> new ItemStack(SpaceSuits.SPACE_HELMET.get()))
			.displayItems((parameters, output) -> {
				output.accept(SpaceSuits.SPACE_HELMET.get());
				output.accept(SpaceSuits.SPACE_CHESTPLATE.get());
				output.accept(SpaceSuits.SPACE_LEGGINGS.get());
				output.accept(SpaceSuits.SPACE_BOOTS.get());
				output.accept(SpaceSuits.COLD_HELMET.get());
				output.accept(SpaceSuits.COLD_CHESTPLATE.get());
				output.accept(SpaceSuits.COLD_LEGGINGS.get());
				output.accept(SpaceSuits.COLD_BOOTS.get());
				output.accept(GravityLock.HEAVY_BOOTS.get());
				output.accept(GravityLock.HEAVY_UPGRADE_TEMPLATE.get());
				output.accept(CoreBlocks.BUDDING_BEDROCK_ITEM.get());
				output.accept(CoreBlocks.SHIP_TRANSPONDER_ITEM.get());
				output.accept(CoreBlocks.SHIP_RECALL_PAD_ITEM.get());
				output.accept(SpaceResources.SPACE_ORE_ITEM.get());
				output.accept(SpaceResources.RAW_SPACE_ORE.get());
				output.accept(SpaceResources.SPACE_INGOT.get());
				output.accept(SpaceResources.DENSE_ICE_ORE_ITEM.get());
				output.accept(SpaceResources.DENSE_ICE_ALLOY.get());
				output.accept(SpaceResources.NETHER_CRUST_ITEM.get());
				output.accept(SpaceResources.SUB_CRUST_ORE_ITEM.get());
				output.accept(SpaceResources.RAW_SUB_CRUST_METAL.get());
				output.accept(SpaceResources.SUB_CRUST_INGOT.get());
				output.accept(SpaceResources.PLANETARY_CUTTING_WHEEL_ITEM.get());
				output.accept(GasHarvesterBlockEntity.ITEM.get());
				output.accept(GasFluids.CONDENSED_GAS_BUCKET.get());
				output.accept(SkyMantaEntity.SKY_MEMBRANE.get());
				output.accept(SkyMantaEntity.SKY_MANTA_SPAWN_EGG.get());
			})
			.build()
	);

	private CoreTabs() {}

	public static void register(IEventBus modEventBus) {
		CREATIVE_MODE_TABS.register(modEventBus);
	}
}
