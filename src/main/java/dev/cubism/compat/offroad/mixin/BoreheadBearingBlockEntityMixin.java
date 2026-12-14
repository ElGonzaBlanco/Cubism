package dev.cubism.compat.offroad.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.compat.offroad.PlanetaryBoreheadAccess;
import dev.cubism.space.SpaceResources;
import dev.ryanhcode.offroad.content.blocks.borehead_bearing.BoreheadBearingBlockEntity;
import dev.ryanhcode.offroad.content.entities.BoreheadContraptionEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = BoreheadBearingBlockEntity.class, remap = false)
public abstract class BoreheadBearingBlockEntityMixin {
	@Shadow
	public abstract BoreheadContraptionEntity getMovedContraption();

	@Shadow
	public abstract float getRotationSpeed();

	@WrapOperation(
		method = "updateMiningBlocks",
		at = @At(
			value = "INVOKE",
			target = "Lcom/simibubi/create/content/kinetics/base/BlockBreakingKineticBlockEntity;isBreakable(Lnet/minecraft/world/level/block/state/BlockState;F)Z"
		)
	)
	private boolean cubism$allowPlanetaryCrustInUpdate(
		BlockState state,
		float hardness,
		Operation<Boolean> original
	) {
		if (state.is(SpaceResources.PLANETARY_CRUST_TAG)) {
			BoreheadContraptionEntity moved = this.getMovedContraption();
			return moved != null
				&& moved.getContraption() instanceof PlanetaryBoreheadAccess access
				&& access.cubism$getPlanetaryWheelAmount() > 0;
		}
		return original.call(state, hardness);
	}

	@Inject(method = "getBreakingSpeed", at = @At("HEAD"), cancellable = true)
	private void cubism$gatePlanetaryCrustSpeed(
		Level level,
		BlockPos pos,
		BlockState state,
		CallbackInfoReturnable<Float> cir
	) {
		if (!state.is(SpaceResources.PLANETARY_CRUST_TAG)) {
			return;
		}
		BoreheadContraptionEntity moved = this.getMovedContraption();
		if (moved != null
			&& moved.getContraption() instanceof PlanetaryBoreheadAccess access
			&& access.cubism$getPlanetaryWheelAmount() > 0) {
			float rpm = Math.abs(this.getRotationSpeed());
			// MultiMiningServerManager divides speed by block hardness (80.0F for nether_crust) to reach 10.0F.
			// At 64 RPM: 11.52 / 80.0 = 0.144/tick (~3.5s per block).
			cir.setReturnValue(Math.max(2.0F, rpm * 0.18F));
			if (level instanceof ServerLevel serverLevel
				&& ((serverLevel.getGameTime() + pos.asLong()) & 3L) == 0L) {
				double cx = pos.getX() + 0.5;
				double cy = pos.getY() + 0.5;
				double cz = pos.getZ() + 0.5;
				serverLevel.sendParticles(
					new BlockParticleOption(ParticleTypes.BLOCK, state),
					cx, cy, cz, 4, 0.35, 0.35, 0.35, 0.08
				);
				serverLevel.sendParticles(ParticleTypes.CRIT, cx, cy, cz, 2, 0.3, 0.3, 0.3, 0.12);
				serverLevel.playSound(
					null, pos, SoundEvents.GRINDSTONE_USE, SoundSource.BLOCKS,
					0.35F, 0.85F + serverLevel.random.nextFloat() * 0.3F
				);
			}
		} else {
			cir.setReturnValue(0.0F);
		}
	}

	@Inject(method = "getBreakingSpeed", at = @At("RETURN"), cancellable = true)
	private void cubism$doubleSpeedWithPlanetaryWheel(
		Level level,
		BlockPos pos,
		BlockState state,
		CallbackInfoReturnable<Float> cir
	) {
		if (state.is(SpaceResources.PLANETARY_CRUST_TAG)) {
			return;
		}
		BoreheadContraptionEntity moved = this.getMovedContraption();
		if (moved != null
			&& moved.getContraption() instanceof PlanetaryBoreheadAccess access
			&& access.cubism$getPlanetaryWheelAmount() > 0) {
			cir.setReturnValue(cir.getReturnValueF() * 2.0F);
		}
	}
}
