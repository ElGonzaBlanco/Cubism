package dev.cubism.mixin.entity;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.suits.EnvironmentHazardHandler;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LivingEntity.class)
public abstract class LivingEntityOxygenMixin {
	@WrapOperation(
		method = "baseTick",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;increaseAirSupply(I)I")
	)
	private int cubism$preventVacuumAirRefill(LivingEntity instance, int currentAir, Operation<Integer> original) {
		if ((Object) this instanceof Player player && EnvironmentHazardHandler.isSuffocatingInVacuum(player)) {
			return currentAir;
		}
		return original.call(instance, currentAir);
	}
}
