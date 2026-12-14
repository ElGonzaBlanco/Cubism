package dev.cubism.compat.offroad;

import com.simibubi.create.api.behaviour.movement.MovementBehaviour;
import dev.cubism.space.SpaceResources;
import dev.ryanhcode.offroad.content.blocks.rock_cutting_wheel.RockCuttingWheelActor;
import dev.ryanhcode.offroad.index.OffroadBlockEntityTypes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.event.BlockEntityTypeAddBlocksEvent;

/** Guarded integration with Create Aeronautics / Offroad's Borehead Bearing and Rock Cutting Wheels. */
public final class OffroadCompat {
	private OffroadCompat() {}

	public static Block createPlanetaryWheelBlock(BlockBehaviour.Properties properties) {
		return new PlanetaryCuttingWheelBlock(properties);
	}

	public static void register(IEventBus modEventBus) {
		modEventBus.addListener((FMLCommonSetupEvent event) ->
			event.enqueueWork(() ->
				MovementBehaviour.REGISTRY.register(SpaceResources.PLANETARY_CUTTING_WHEEL.get(), new RockCuttingWheelActor())
			)
		);
		modEventBus.addListener((BlockEntityTypeAddBlocksEvent event) ->
			event.modify(OffroadBlockEntityTypes.ROCKCUTTING_WHEEL_BLOCK_ENTITY.get(), SpaceResources.PLANETARY_CUTTING_WHEEL.get())
		);
	}
}
