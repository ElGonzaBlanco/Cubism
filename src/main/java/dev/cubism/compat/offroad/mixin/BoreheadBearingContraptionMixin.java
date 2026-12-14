package dev.cubism.compat.offroad.mixin;

import dev.cubism.compat.offroad.PlanetaryBoreheadAccess;
import dev.cubism.compat.offroad.PlanetaryCuttingWheelBlock;
import dev.ryanhcode.offroad.content.contraptions.borehead_contraption.BoreheadBearingContraption;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.apache.commons.lang3.tuple.Pair;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = BoreheadBearingContraption.class, remap = false)
public abstract class BoreheadBearingContraptionMixin implements PlanetaryBoreheadAccess {
	@Unique
	private int cubism$planetaryWheelAmount;

	@Inject(method = "addBlock", at = @At("TAIL"))
	private void cubism$countPlanetaryWheels(
		Level level,
		BlockPos pos,
		Pair<StructureTemplate.StructureBlockInfo, BlockEntity> pair,
		CallbackInfo ci
	) {
		if (pair.getKey().state().getBlock() instanceof PlanetaryCuttingWheelBlock) {
			this.cubism$planetaryWheelAmount++;
		}
	}

	@Override
	public int cubism$getPlanetaryWheelAmount() {
		return this.cubism$planetaryWheelAmount;
	}
}
