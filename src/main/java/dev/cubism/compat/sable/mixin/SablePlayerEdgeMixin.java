package dev.cubism.compat.sable.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.cubism.compat.sable.SableCommonLink;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;

import java.util.List;

/**
 * Folds nearby seam-sharing sublevels (and any tracked sublevel) into the player's face while sneaking/edge-checking
 * so Sable's {@code maybeBackOffFromEdge} finds deck blocks across a seam instead of letting the player slip off.
 */
@Mixin(value = Player.class, priority = 1500)
public abstract class SablePlayerEdgeMixin {
	@WrapMethod(method = "maybeBackOffFromEdge")
	private Vec3 cubism$foldEdgeCheckAcrossSeams(Vec3 delta, MoverType moverType, Operation<Vec3> original) {
		Player self = (Player) (Object) this;
		AABB queryBox = self.getBoundingBox().expandTowards(delta).inflate(2.0);
		List<SableCommonLink.SavedSubLevelPose> saved = SableCommonLink.foldNearbyIntoEntityFace(self, queryBox, true, true);
		try {
			return original.call(delta, moverType);
		} finally {
			SableCommonLink.restoreAll(saved);
		}
	}
}
