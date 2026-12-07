package dev.cubism.compat.sable.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.compat.sable.SableCommonLink;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamInteraction;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.system.SubLevelTrackingSystem;
import foundry.veil.api.network.VeilPacketManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3dc;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Keeps players tracking Sable sublevels across cube face seams by folding the player position into the sublevel's region.
 */
@Mixin(value = SubLevelTrackingSystem.class, remap = false)
public abstract class SubLevelTrackingSystemMixin {
	@Unique private static final Logger CUBISM_LOGGER = LoggerFactory.getLogger("cubism-sable");
	@Shadow @Final private ServerLevel level;

	@Inject(method = "sendRemoval", at = @At("HEAD"))
	private void cubism$traceRemoval(VeilPacketManager.PacketSink sink, ServerSubLevel subLevel, CallbackInfo ci) {
		Vector3dc p = subLevel.logicalPose().position();
		CUBISM_LOGGER.warn("sendRemoval: sub={} pos=({}, {}, {}) removed={}", subLevel.getUniqueId(), p.x(), p.y(), p.z(), subLevel.isRemoved());
	}

	@WrapOperation(
		method = "shouldLoad",
		at = @At(value = "INVOKE", target = "Lorg/joml/Vector3dc;distanceSquared(DDD)D")
	)
	private double cubism$seamTrackingDistance(
		Vector3dc subPos, double px, double py, double pz, Operation<Double> original, @Local(argsOnly = true) Player player
	) {
		if (SableCommonLink.isRidingSubLevelAt(this.level, player, subPos)) {
			return 0.0;
		}
		SeamLayout layout = SeamLayout.of(this.level);
		if (layout == null) {
			return original.call(subPos, px, py, pz);
		}
		Vec3 moved = SeamInteraction.intoRegionOf(layout, new Vec3(px, py, pz), subPos.x(), subPos.z());
		return original.call(subPos, moved.x, moved.y, moved.z);
	}
}
