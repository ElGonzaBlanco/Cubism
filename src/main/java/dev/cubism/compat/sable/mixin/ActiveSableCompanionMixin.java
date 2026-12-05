package dev.cubism.compat.sable.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamInteraction;
import dev.ryanhcode.sable.ActiveSableCompanion;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3dc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Folds projected sublevel/world coordinates across cube seams when Sable measures distances (pick reach, interaction),
 * including overhanging contraption blocks that protrude past a face panel's border.
 */
@Mixin(value = ActiveSableCompanion.class, remap = false)
public abstract class ActiveSableCompanionMixin {
	@WrapOperation(
		method = "distanceSquaredWithSubLevels",
		at = @At(value = "INVOKE", target = "Lorg/joml/Vector3dc;distanceSquared(Lorg/joml/Vector3dc;)D")
	)
	private double cubism$foldProjectedDistance(Vector3dc p1, Vector3dc p2, Operation<Double> original, @Local(argsOnly = true) Level level) {
		double d = original.call(p1, p2);
		SeamLayout layout = SeamLayout.of(level);
		if (layout == null || d <= 256.0) {
			return d;
		}
		int f1 = SeamInteraction.regionFace(layout, p1.x(), p1.z());
		int f2 = SeamInteraction.regionFace(layout, p2.x(), p2.z());
		if (f1 >= 0 && f2 >= 0 && f1 != f2) {
			Vec3 moved = SeamInteraction.move(layout.motion(f1, f2), new Vec3(p1.x(), p1.y(), p1.z()));
			double folded = moved.distanceToSqr(p2.x(), p2.y(), p2.z());
			if (folded <= 256.0) {
				return folded;
			}
			d = Math.min(d, folded);
		}
		int known = f1 >= 0 ? f1 : f2;
		if (known >= 0) {
			int regions = layout.hasSpace() ? SeamLayout.SPACE + 1 : SeamLayout.FACES.length;
			for (int other = 0; other < regions; other++) {
				if (other == known || known < SeamLayout.FACES.length && other < SeamLayout.FACES.length && !layout.sharesSeam(known, other)) {
					continue;
				}
				int[] m = f1 >= 0 ? layout.motion(f1, other) : layout.motion(other, f2);
				d = Math.min(d, SeamInteraction.move(m, new Vec3(p1.x(), p1.y(), p1.z())).distanceToSqr(p2.x(), p2.y(), p2.z()));
			}
		}
		return d;
	}
}
