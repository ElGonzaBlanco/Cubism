package dev.cubism.client.compat.sable.mixin;

import dev.cubism.client.SeamClient;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamInteraction;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.network.client.ClientSableInterpolationState;
import dev.ryanhcode.sable.network.client.SubLevelSnapshotInterpolator;
import dev.ryanhcode.sable.network.packets.PacketReceiveMode;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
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
		if (interpolator.buffer.isEmpty()) {
			return;
		}
		Pose3dc prev = interpolator.buffer.get(interpolator.buffer.size() - 1).pose();
		int fromFace = layout.regionAt(Mth.floor(prev.position().x()), Mth.floor(prev.position().z()));
		int toFace = layout.regionAt(Mth.floor(pose.position().x()), Mth.floor(pose.position().z()));
		if (fromFace < 0 || fromFace >= SeamLayout.FACES.length || toFace < 0 || toFace >= SeamLayout.FACES.length || fromFace == toFace) {
			return;
		}
		int[] m = layout.motion(fromFace, toFace);
		Quaterniond rot = new Matrix3d(
			m[0], m[3], m[6],
			m[1], m[4], m[7],
			m[2], m[5], m[8]
		).getNormalizedRotation(new Quaterniond());
		for (int i = 0; i < interpolator.buffer.size(); i++) {
			SubLevelSnapshotInterpolator.Snapshot snap = interpolator.buffer.get(i);
			Pose3dc old = snap.pose();
			Vec3 moved = SeamInteraction.move(m, new Vec3(old.position().x(), old.position().y(), old.position().z()));
			Pose3d folded = new Pose3d(old);
			folded.position().set(moved.x, moved.y, moved.z);
			folded.orientation().set(new Quaterniond(rot).mul(old.orientation()).normalize());
			interpolator.buffer.set(i, new SubLevelSnapshotInterpolator.Snapshot(snap.gameTick(), folded));
		}
		Pose3d logical = subLevel.logicalPose();
		Vec3 movedLog = SeamInteraction.move(m, new Vec3(logical.position().x(), logical.position().y(), logical.position().z()));
		logical.position().set(movedLog.x, movedLog.y, movedLog.z);
		logical.orientation().set(new Quaterniond(rot).mul(logical.orientation()).normalize());
		subLevel.updateLastPose();
		subLevel.forceUpdateBounds();
	}
}
