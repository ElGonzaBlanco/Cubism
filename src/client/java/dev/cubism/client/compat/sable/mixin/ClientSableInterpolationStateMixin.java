package dev.cubism.client.compat.sable.mixin;

import dev.cubism.client.SeamClient;
import dev.cubism.client.compat.sable.SableClientRender;
import dev.cubism.cube.SeamLayout;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.network.client.ClientSableInterpolationState;
import dev.ryanhcode.sable.network.client.SubLevelSnapshotInterpolator;
import dev.ryanhcode.sable.network.packets.PacketReceiveMode;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * When a {@link ClientSubLevel} crosses a cube face seam, folds its buffered interpolation snapshots into the new
 * face so it never lerps across the 2048-block storage gap.
 */
@Mixin(value = ClientSableInterpolationState.class, remap = false)
public abstract class ClientSableInterpolationStateMixin {
	@Inject(method = "receiveSnapshot", at = @At("HEAD"))
	private void cubism$foldSnapshotsOnCrossing(
		ClientSubLevel subLevel, int tick, Pose3dc pose, PacketReceiveMode mode, CallbackInfo ci
	) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null) {
			return;
		}
		SubLevelSnapshotInterpolator interpolator = subLevel.getInterpolator();
		Pose3dc prev = interpolator.buffer.isEmpty()
			? subLevel.logicalPose()
			: interpolator.buffer.get(interpolator.buffer.size() - 1).pose();
		int fromFace = layout.regionAt(Mth.floor(prev.position().x()), Mth.floor(prev.position().z()));
		if (fromFace < 0) {
			fromFace = layout.regionOfX(Mth.floor(prev.position().x()));
		}
		int toFace = layout.regionAt(Mth.floor(pose.position().x()), Mth.floor(pose.position().z()));
		if (toFace < 0) {
			toFace = layout.regionOfX(Mth.floor(pose.position().x()));
		}
		if (fromFace < 0 || fromFace > SeamLayout.SPACE || toFace < 0 || toFace > SeamLayout.SPACE || fromFace == toFace) {
			return;
		}
		if (fromFace < SeamLayout.FACES.length && toFace < SeamLayout.FACES.length && !layout.sharesSeam(fromFace, toFace)) {
			return;
		}
		SableClientRender.foldSubLevel(subLevel, layout, fromFace, toFace);
	}
}
