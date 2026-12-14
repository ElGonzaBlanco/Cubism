package dev.cubism.gas;

import dev.cubism.CubismMod;
import net.minecraft.core.registries.Registries;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.SoundActions;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.fluids.BaseFlowingFluid;
import net.neoforged.neoforge.fluids.FluidType;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/** Custom fluids for the Gas Giant: swim-able {@code dense_gas} ocean and harvested {@code condensed_gas}. */
public final class GasFluids {
	private static final DeferredRegister<FluidType> FLUID_TYPES =
		DeferredRegister.create(NeoForgeRegistries.Keys.FLUID_TYPES, CubismMod.MOD_ID);
	private static final DeferredRegister<Fluid> FLUIDS =
		DeferredRegister.create(Registries.FLUID, CubismMod.MOD_ID);
	private static final DeferredRegister.Blocks BLOCKS =
		DeferredRegister.createBlocks(CubismMod.MOD_ID);
	private static final DeferredRegister.Items ITEMS =
		DeferredRegister.createItems(CubismMod.MOD_ID);

	public static final DeferredHolder<FluidType, FluidType> DENSE_GAS_TYPE = FLUID_TYPES.register(
		"dense_gas",
		() -> new FluidType(
			FluidType.Properties.create()
				.descriptionId("block.cubism.dense_gas")
				.density(1400)
				.viscosity(2200)
				.canSwim(true)
				.canDrown(false)
				.fallDistanceModifier(0.0F)
				.motionScale(0.025D)
				.supportsBoating(true)
				.sound(SoundActions.BUCKET_FILL, SoundEvents.BUCKET_FILL)
				.sound(SoundActions.BUCKET_EMPTY, SoundEvents.BUCKET_EMPTY)
		)
	);

	public static final DeferredHolder<Fluid, FlowingFluid> DENSE_GAS = FLUIDS.register(
		"dense_gas", () -> new BaseFlowingFluid.Source(GasFluids.DENSE_GAS_PROPS)
	);
	public static final DeferredHolder<Fluid, FlowingFluid> DENSE_GAS_FLOWING = FLUIDS.register(
		"dense_gas_flowing", () -> new BaseFlowingFluid.Flowing(GasFluids.DENSE_GAS_PROPS)
	);
	public static final DeferredBlock<LiquidBlock> DENSE_GAS_BLOCK = BLOCKS.register(
		"dense_gas",
		() -> new LiquidBlock(DENSE_GAS.get(), BlockBehaviour.Properties.ofFullCopy(Blocks.WATER).noLootTable())
	);

	private static final BaseFlowingFluid.Properties DENSE_GAS_PROPS = new BaseFlowingFluid.Properties(
		DENSE_GAS_TYPE, DENSE_GAS, DENSE_GAS_FLOWING
	)
		.block(DENSE_GAS_BLOCK)
		.slopeFindDistance(2)
		.levelDecreasePerBlock(2);

	public static final DeferredHolder<FluidType, FluidType> CONDENSED_GAS_TYPE = FLUID_TYPES.register(
		"condensed_gas",
		() -> new FluidType(
			FluidType.Properties.create()
				.descriptionId("fluid.cubism.condensed_gas")
				.density(850)
				.viscosity(1200)
				.canSwim(true)
				.canDrown(false)
				.fallDistanceModifier(0.1F)
				.sound(SoundActions.BUCKET_FILL, SoundEvents.BUCKET_FILL)
				.sound(SoundActions.BUCKET_EMPTY, SoundEvents.BUCKET_EMPTY)
		)
	);

	public static final DeferredHolder<Fluid, FlowingFluid> CONDENSED_GAS = FLUIDS.register(
		"condensed_gas", () -> new BaseFlowingFluid.Source(GasFluids.CONDENSED_GAS_PROPS)
	);
	public static final DeferredHolder<Fluid, FlowingFluid> CONDENSED_GAS_FLOWING = FLUIDS.register(
		"condensed_gas_flowing", () -> new BaseFlowingFluid.Flowing(GasFluids.CONDENSED_GAS_PROPS)
	);
	public static final DeferredBlock<LiquidBlock> CONDENSED_GAS_BLOCK = BLOCKS.register(
		"condensed_gas",
		() -> new LiquidBlock(CONDENSED_GAS.get(), BlockBehaviour.Properties.ofFullCopy(Blocks.WATER).noLootTable())
	);
	public static final DeferredItem<Item> CONDENSED_GAS_BUCKET = ITEMS.register(
		"condensed_gas_bucket",
		() -> new BucketItem(CONDENSED_GAS.get(), new Item.Properties().craftRemainder(Items.BUCKET).stacksTo(1))
	);

	private static final BaseFlowingFluid.Properties CONDENSED_GAS_PROPS = new BaseFlowingFluid.Properties(
		CONDENSED_GAS_TYPE, CONDENSED_GAS, CONDENSED_GAS_FLOWING
	)
		.bucket(CONDENSED_GAS_BUCKET)
		.block(CONDENSED_GAS_BLOCK);

	private GasFluids() {}

	public static void register(IEventBus modEventBus) {
		FLUID_TYPES.register(modEventBus);
		FLUIDS.register(modEventBus);
		BLOCKS.register(modEventBus);
		ITEMS.register(modEventBus);

		NeoForge.EVENT_BUS.addListener((PlayerTickEvent.Post event) -> {
			Player player = event.getEntity();
			if (!player.isInFluidType(DENSE_GAS_TYPE.get())) {
				return;
			}
			player.resetFallDistance();
			Vec3 vel = player.getDeltaMovement();
			if (player.getY() < 32.0) {
				player.setDeltaMovement(vel.x, Math.max(vel.y + 0.05, 0.14), vel.z);
			} else if (vel.y > 0.02 && vel.y < 0.35) {
				player.setDeltaMovement(vel.x, vel.y + 0.03, vel.z);
			}
		});
	}
}
