package dev.cubism.compat.sable.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.cubism.compat.sable.SableCommonLink;
import dev.ryanhcode.sable.api.math.LevelReusedVectors;
import dev.ryanhcode.sable.sublevel.entity_collision.SubLevelEntityCollision;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;

import java.util.List;

/**
 * Collides entities against Sable sublevels on seam-sharing neighbor cube faces (and space) by temporarily folding
 * each nearby neighbor sublevel's pose and live query bounds into the entity's own face for the collision pass.
 */
@Mixin(value = SubLevelEntityCollision.class, remap = false)
public abstract class SubLevelEntityCollisionMixin {
	@WrapMethod(method = "collide")
	private static SubLevelEntityCollision.CollisionInfo cubism$collideAcrossSeams(
		Entity entity, Vec3 delta, Vec3 inheritedVelocity, LevelReusedVectors sink,
		Operation<SubLevelEntityCollision.CollisionInfo> original
	) {
		if (entity instanceof ServerPlayer) {
			return original.call(entity, delta, inheritedVelocity, sink);
		}
		AABB swept = entity.getBoundingBox().expandTowards(delta).expandTowards(inheritedVelocity).inflate(2.0);
		List<SableCommonLink.SavedSubLevelPose> saved = SableCommonLink.foldNearbyIntoEntityFace(entity, swept, true, true);
		try {
			return original.call(entity, delta, inheritedVelocity, sink);
		} finally {
			SableCommonLink.restoreAll(saved);
		}
	}
}
