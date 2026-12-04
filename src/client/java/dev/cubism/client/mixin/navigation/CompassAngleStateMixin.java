package dev.cubism.client.mixin.navigation;

import dev.cubism.client.SeamClient;
import dev.cubism.cube.SeamLayout;
import dev.cubism.cube.SeamPaths;
import net.minecraft.client.renderer.item.CompassItemPropertyFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** A compass points the way over the edges to a target on another face, as the straight line in the unfolded plane. */
@Mixin(CompassItemPropertyFunction.class)
public abstract class CompassAngleStateMixin {
	@ModifyVariable(method = "getAngleFromEntityToPos", at = @At("HEAD"), argsOnly = true)
	private BlockPos cubism$unfoldTarget(BlockPos target, Entity entity) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null || target == null || entity == null) {
			return target;
		}
		Vec3 aimed = SeamPaths.aim(layout, entity.position(), Vec3.atCenterOf(target));
		return BlockPos.containing(aimed);
	}
}
