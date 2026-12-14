package dev.cubism.compat.offroad;

import com.mojang.serialization.MapCodec;
import dev.ryanhcode.offroad.content.blocks.rock_cutting_wheel.RockCuttingWheelBlock;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.DirectionalBlock;

import java.util.List;

/**
 * Upgraded Rock Cutting Wheel crafted with {@code cubism:dense_ice_alloy}.
 * Recognized natively by Offroad's Borehead Bearing contraption and required to breach {@code #cubism:planetary_crust}.
 */
public class PlanetaryCuttingWheelBlock extends RockCuttingWheelBlock {
	public static final MapCodec<PlanetaryCuttingWheelBlock> PLANETARY_CODEC = simpleCodec(PlanetaryCuttingWheelBlock::new);

	public PlanetaryCuttingWheelBlock(Properties properties) {
		super(properties);
	}

	@Override
	protected MapCodec<? extends DirectionalBlock> codec() {
		return PLANETARY_CODEC;
	}

	@Override
	public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
		super.appendHoverText(stack, context, tooltip, flag);
		tooltip.add(Component.translatable("tooltip.cubism.planetary_cutting_wheel.1"));
		tooltip.add(Component.translatable("tooltip.cubism.planetary_cutting_wheel.2"));
	}
}
