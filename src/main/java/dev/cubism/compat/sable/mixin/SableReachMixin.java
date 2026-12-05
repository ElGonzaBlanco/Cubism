package dev.cubism.compat.sable.mixin;

import dev.cubism.compat.sable.SableCommonLink;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Allows players to break, place, and right-click blocks and entities on Sable sublevels located on another cube face.
 */
@Mixin(value = Player.class, priority = 1500)
public abstract class SableReachMixin extends LivingEntity {
	protected SableReachMixin(EntityType<? extends LivingEntity> type, Level level) {
		super(type, level);
	}

	@Shadow
	public abstract double blockInteractionRange();

	@Shadow
	public abstract double entityInteractionRange();

	@Inject(method = "canInteractWithBlock", at = @At("RETURN"), cancellable = true)
	private void cubism$reachSubLevelAcrossSeams(BlockPos pos, double buffer, CallbackInfoReturnable<Boolean> cir) {
		if (!cir.getReturnValueZ() && SableCommonLink.canInteractWithSubLevelBlock(this.level(), pos, this.getEyePosition(), this.blockInteractionRange() + buffer)) {
			cir.setReturnValue(true);
		}
	}

	@Inject(method = "canInteractWithEntity(Lnet/minecraft/world/phys/AABB;D)Z", at = @At("RETURN"), cancellable = true)
	private void cubism$reachSubLevelEntityAcrossSeams(AABB box, double buffer, CallbackInfoReturnable<Boolean> cir) {
		if (!cir.getReturnValueZ() && SableCommonLink.canInteractWithSubLevelBox(this.level(), box, this.getEyePosition(), this.entityInteractionRange() + buffer)) {
			cir.setReturnValue(true);
		}
	}
}
