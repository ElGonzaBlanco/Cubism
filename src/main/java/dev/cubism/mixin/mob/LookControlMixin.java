package dev.cubism.mixin.mob;

import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.control.LookControl;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A mob looks at a point of another face region where the point shows. All look targets pass here: entities, and
 * the position trackers of brain-based mobs.
 */
@Mixin(LookControl.class)
public abstract class LookControlMixin {
	@Shadow @Final protected Mob mob;

	@Shadow
	public abstract void setLookAt(double x, double y, double z, float yMaxRotSpeed, float xMaxRotAngle);

	@org.spongepowered.asm.mixin.Unique private boolean cubism$lookingAcrossSeam;

	@Inject(method = "setLookAt(DDDFF)V", at = @At("HEAD"), cancellable = true)
	private void cubism$lookAcrossSeam(double x, double y, double z, float yMaxRotSpeed, float xMaxRotAngle, CallbackInfo ci) {
		if (this.cubism$lookingAcrossSeam) {
			return;
		}
		SeamLayout layout = SeamLayout.of(this.mob.level());
		int[] m = layout == null ? null : SeamInteraction.regionMotion(layout, x, z, this.mob.getX(), this.mob.getZ());
		if (m != null) {
			Vec3 shown = SeamInteraction.move(m, new Vec3(x, y, z));
			this.cubism$lookingAcrossSeam = true;
			try {
				this.setLookAt(shown.x, shown.y, shown.z, yMaxRotSpeed, xMaxRotAngle);
			} finally {
				this.cubism$lookingAcrossSeam = false;
			}
			ci.cancel();
		}
	}
}
