package dev.cubism.client.mixin.render;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.client.CubeFlight;
import dev.cubism.client.SeamClient;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamInteraction;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.function.Predicate;

/**
 * The crosshair target moves to the owner position after the pick, starts at the eye that the camera shows,
 * and finds entities stored in neighbor face regions where the seam shows them.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
	@WrapOperation(
		method = "pick(Lnet/minecraft/world/entity/Entity;DDF)Lnet/minecraft/world/phys/HitResult;",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getEyePosition(F)Lnet/minecraft/world/phys/Vec3;")
	)
	private Vec3 cubism$pickFromShownEye(Entity camera, float partialTicks, Operation<Vec3> original) {
		return CubeFlight.eyePosition(camera, partialTicks, original.call(camera, partialTicks));
	}

	@WrapOperation(
		method = "pick(Lnet/minecraft/world/entity/Entity;DDF)Lnet/minecraft/world/phys/HitResult;",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/projectile/ProjectileUtil;getEntityHitResult(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;D)Lnet/minecraft/world/phys/EntityHitResult;")
	)
	private @Nullable EntityHitResult cubism$pickAcrossSeams(
		Entity camera, Vec3 from, Vec3 to, AABB box, Predicate<Entity> matching, double maxDistanceSq, Operation<EntityHitResult> original
	) {
		EntityHitResult nearest = original.call(camera, from, to, box, matching, maxDistanceSq);
		SeamLayout layout = SeamLayout.of(camera.level());
		int face = layout == null ? -1 : SeamInteraction.regionFace(layout, from.x, from.z);
		if (face < 0) {
			return nearest;
		}
		double nearestSq = nearest == null ? maxDistanceSq : nearest.getLocation().distanceToSqr(from);
		int regions = layout.hasSpace() ? SeamLayout.SPACE + 1 : SeamLayout.FACES.length;
		for (int other = 0; other < regions; other++) {
			int[] there = layout.motion(face, other);
			if (other == face || there[4] == -1 && face != SeamLayout.SPACE && other != SeamLayout.SPACE) {
				continue;
			}
			Vec3 movedFrom = SeamInteraction.move(there, from);
			Vec3 movedTo = SeamInteraction.move(there, to);
			EntityHitResult hit = original.call(camera, movedFrom, movedTo, new AABB(movedFrom, movedTo).inflate(1.0), matching, nearestSq);
			if (hit != null) {
				Vec3 shown = SeamInteraction.move(layout.motion(other, face), hit.getLocation());
				double distanceSq = shown.distanceToSqr(from);
				if (distanceSq < nearestSq) {
					nearest = new EntityHitResult(hit.getEntity(), shown);
					nearestSq = distanceSq;
				}
			}
		}
		return nearest;
	}

	@ModifyReturnValue(method = "pick(Lnet/minecraft/world/entity/Entity;DDF)Lnet/minecraft/world/phys/HitResult;", at = @At("RETURN"))
	private HitResult cubism$targetOwnerBlock(HitResult hit) {
		return SeamClient.layout == null ? hit : SeamInteraction.toOwner(SeamClient.layout, hit);
	}
}
