package dev.cubism.compat.sable;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.companion.math.BoundingBox3dc;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.mixinterface.clip_overwrite.ClipContextExtension;
import dev.ryanhcode.sable.mixinterface.clip_overwrite.LevelPoseProviderExtension;
import dev.ryanhcode.sable.mixinterface.entity.entity_sublevel_collision.EntityMovementExtension;
import dev.ryanhcode.sable.mixinterface.entity.entity_sublevel_collision.LivingEntityMovementExtension;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.plot.LevelPlot;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamInteraction;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Common-side calls into Sable. Only reached when Sable is installed. */
public final class SableCommonLink {
	private SableCommonLink() {}

	/** Squared distance from {@code from} to {@code target}, projecting sublevel plot positions into world space. */
	public static double distanceSquared(Level level, Vec3 from, Vec3 target) {
		return Sable.HELPER.distanceSquaredWithSubLevels(level, from, target);
	}

	/** True when {@code pos} is inside Sable's sublevel plot grid rather than the main world. */
	public static boolean isPlotPos(Level level, BlockPos pos) {
		return SubLevelContainer.getContainer(level).inBounds(pos);
	}

	/** True when any sublevel's bounding box intersects the segment AABB from {@code a} to {@code b}. */
	public static boolean hasSubLevelNearSegment(Level level, Vec3 a, Vec3 b) {
		BoundingBox3d box = new BoundingBox3d(
			Math.min(a.x, b.x) - 1.0, Math.min(a.y, b.y) - 1.0, Math.min(a.z, b.z) - 1.0,
			Math.max(a.x, b.x) + 1.0, Math.max(a.y, b.y) + 1.0, Math.max(a.z, b.z) + 1.0
		);
		return SubLevelContainer.getContainer(level).queryIntersecting(box).iterator().hasNext();
	}

	/** True when any sublevel's bounding box intersects {@code box}. */
	public static boolean hasSubLevelNearBox(Level level, AABB box) {
		BoundingBox3d bb = new BoundingBox3d(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
		return SubLevelContainer.getContainer(level).queryIntersecting(bb).iterator().hasNext();
	}

	/**
	 * Raycasts Sable sublevels in {@code context}'s origin face and any seam-sharing/space neighbor faces while ignoring
	 * out-of-wedge main-world blocks, returning whichever of {@code worldHit} or the sublevel hit is closer.
	 */
	public static BlockHitResult clipSubLevels(
		Level level, SeamLayout layout, ClipContext context, Supplier<BlockHitResult> originalClip, BlockHitResult worldHit
	) {
		ClipContextExtension ext = context instanceof ClipContextExtension c ? c : null;
		if (ext != null && ext.sable$doNotProject()) {
			return worldHit;
		}
		Vec3 from = context.getFrom();
		Vec3 to = context.getTo();
		int face = SeamInteraction.regionFace(layout, from.x, from.z);
		List<SavedSubLevelPose> saved = face < 0 ? null : foldNearbyInFace(level, layout, face, null, new AABB(from, to).inflate(2.0), true, true);
		LevelPoseProviderExtension poseExt = level instanceof LevelPoseProviderExtension p ? p : null;
		boolean wasIgnoreMain = ext != null && ext.sable$isIgnoreMainLevel();
		if (ext != null) {
			ext.sable$setIgnoreMainLevel(true);
		}
		if (poseExt != null) {
			poseExt.sable$pushPoseSupplier(sub -> ((SubLevel) sub).logicalPose());
		}
		try {
			BlockHitResult subHit = originalClip.get();
			if (subHit.getType() == HitResult.Type.MISS) {
				return worldHit;
			}
			if (worldHit.getType() == HitResult.Type.MISS) {
				return subHit;
			}
			double worldDistSq = worldHit.getLocation().distanceToSqr(from);
			double subDistSq = Sable.HELPER.distanceSquaredWithSubLevels(level, from, subHit.getLocation());
			return subDistSq < worldDistSq ? subHit : worldHit;
		} finally {
			if (poseExt != null) {
				poseExt.sable$popPoseSupplier();
			}
			if (ext != null) {
				ext.sable$setIgnoreMainLevel(wasIgnoreMain);
			}
			restoreAll(saved);
		}
	}

	/** True when {@code eye} on another cube face is within {@code maxRange} of sublevel box {@code box}. */
	public static boolean canInteractWithSubLevelBox(Level level, AABB box, Vec3 eye, double maxRange) {
		SeamLayout layout = SeamLayout.of(level);
		if (layout == null) {
			return false;
		}
		SubLevel sub = Sable.HELPER.getContaining(level, box.getBottomCenter());
		if (sub == null) {
			return false;
		}
		int playerFace = SeamInteraction.regionFace(layout, eye.x, eye.z);
		Vector3d subPos = sub.logicalPose().position();
		int subFace = SeamInteraction.regionFace(layout, subPos.x(), subPos.z());
		if (playerFace < 0 || subFace < 0 || playerFace == subFace) {
			return false;
		}
		if (playerFace < SeamLayout.FACES.length && subFace < SeamLayout.FACES.length && !layout.sharesSeam(playerFace, subFace)) {
			return false;
		}
		Vec3 foldedEye = SeamInteraction.move(layout.motion(playerFace, subFace), eye);
		Vec3 localEye = sub.logicalPose().transformPositionInverse(foldedEye);
		return box.distanceToSqr(localEye) < maxRange * maxRange;
	}

	/** True when {@code eye} on another cube face is within {@code maxRange} of sublevel block {@code pos}. */
	public static boolean canInteractWithSubLevelBlock(Level level, BlockPos pos, Vec3 eye, double maxRange) {
		return canInteractWithSubLevelBox(level, new AABB(pos), eye, maxRange);
	}

	/** True when {@code entity} is currently standing on / tracking a Sable sublevel. */
	public static boolean isTrackingSubLevel(Entity entity) {
		return entity instanceof EntityMovementExtension ext && ext.sable$getTrackingSubLevel() != null;
	}

	/** Rotates {@code entity}'s Sable inherited velocity across a seam when present. */
	public static void rotateInheritedVelocity(Entity entity, int[] m) {
		if (entity instanceof LivingEntityMovementExtension ext) {
			Vector3d vel = ext.sable$getInheritedVelocity();
			if (vel != null && vel.lengthSquared() > 0.0) {
				Vec3 rotated = SeamInteraction.rotate(m, new Vec3(vel.x, vel.y, vel.z));
				vel.set(rotated.x, rotated.y, rotated.z);
			}
		}
	}

	/**
	 * Returns the rigid seam motion from {@code tracking}'s current face into {@code targetFace}, or null when
	 * {@code entity} is not tracking a sublevel or both already lie on the same / non-seam-sharing face.
	 */
	public static int @Nullable [] trackingSubLevelMotion(Entity entity, int targetFace) {
		if (targetFace < 0 || !(entity instanceof EntityMovementExtension ext)) {
			return null;
		}
		SubLevel tracking = ext.sable$getTrackingSubLevel();
		SeamLayout layout = tracking == null || tracking.isRemoved() ? null : SeamLayout.of(entity.level());
		if (layout == null) {
			return null;
		}
		Vector3d pos = tracking.logicalPose().position();
		int subFace = SeamInteraction.regionFace(layout, pos.x(), pos.z());
		if (subFace < 0 || subFace == targetFace) {
			return null;
		}
		if (targetFace < SeamLayout.FACES.length && subFace < SeamLayout.FACES.length && !layout.sharesSeam(targetFace, subFace)) {
			return null;
		}
		return layout.motion(subFace, targetFace);
	}

	/**
	 * Temporarily folds {@code entity}'s tracked sublevel into {@code entity}'s current face when they straddle a
	 * shared seam (or space), returning null if no folding was needed.
	 */
	public static @Nullable SavedSubLevelPose foldTrackingIntoEntityFace(Entity entity, boolean foldLast, boolean foldBounds) {
		if (!(entity instanceof EntityMovementExtension ext)) {
			return null;
		}
		SubLevel tracking = ext.sable$getTrackingSubLevel();
		SeamLayout layout = tracking == null || tracking.isRemoved() ? null : SeamLayout.of(entity.level());
		if (layout == null) {
			return null;
		}
		Vec3 pos = entity.position();
		int face = SeamInteraction.regionFace(layout, pos.x, pos.z);
		return face < 0 ? null : foldIntoFace(tracking, layout, face, null, foldLast, foldBounds);
	}

	/** True when {@code player} is riding a vehicle inside or tracking the sublevel whose logical position is at {@code subPos}. */
	public static boolean isRidingSubLevelAt(Level level, Player player, Vector3dc subPos) {
		if (!player.isPassenger()) {
			return false;
		}
		Entity root = player.getRootVehicle();
		SubLevel ridden = Sable.HELPER.getContaining(level, root.blockPosition());
		if (ridden == null && root instanceof EntityMovementExtension ext) {
			ridden = ext.sable$getTrackingSubLevel();
		}
		return ridden != null && !ridden.isRemoved() && ridden.logicalPose().position().distanceSquared(subPos) < 1.0;
	}

	/** True when {@code pos} lies in the plot belonging to {@code subLevel}. */
	public static boolean isInSubLevelPlot(Level level, BlockPos pos, SubLevel subLevel) {
		SubLevelContainer container = SubLevelContainer.getContainer(level);
		if (!container.inBounds(pos)) {
			return false;
		}
		LevelPlot plot = container.getPlot(new ChunkPos(pos));
		return plot != null && plot.getSubLevel() == subLevel;
	}

	/** Temporarily folds the sublevel containing {@code plotPos} (if any) into {@code player}'s current face. */
	public static @Nullable SavedSubLevelPose foldContainingIntoPlayerFace(
		Level level, BlockPos plotPos, Entity player, boolean foldLast, boolean foldBounds
	) {
		SeamLayout layout = SeamLayout.of(level);
		SubLevel sub = layout == null ? null : Sable.HELPER.getContaining(level, plotPos);
		if (sub == null || sub.isRemoved()) {
			return null;
		}
		int face = SeamInteraction.regionFace(layout, player.getX(), player.getZ());
		return face < 0 ? null : foldIntoFace(sub, layout, face, null, foldLast, foldBounds);
	}

	/** Applies a Cubism seam motion {@code m} to a Sable {@link Pose3d} in place. */
	public static void applyMotion(Pose3d pose, int[] m) {
		Quaterniond rot = new Matrix3d(
			m[0], m[3], m[6],
			m[1], m[4], m[7],
			m[2], m[5], m[8]
		).getNormalizedRotation(new Quaterniond());
		Vec3 movedPos = SeamInteraction.move(m, new Vec3(pose.position().x(), pose.position().y(), pose.position().z()));
		pose.position().set(movedPos.x, movedPos.y, movedPos.z);
		pose.orientation().set(rot.mul(pose.orientation()).normalize());
	}

	/**
	 * Temporarily folds every sublevel on a shared neighbor face (or space) whose folded bounds intersect
	 * {@code queryBox} (plus any tracked sublevel) into {@code entity}'s current face.
	 */
	public static @Nullable List<SavedSubLevelPose> foldNearbyIntoEntityFace(
		Entity entity, AABB queryBox, boolean foldLast, boolean foldBounds
	) {
		Level level = entity.level();
		SeamLayout layout = SeamLayout.of(level);
		if (layout == null) {
			return null;
		}
		Vec3 pos = entity.position();
		int face = SeamInteraction.regionFace(layout, pos.x, pos.z);
		if (face < 0) {
			return null;
		}
		SubLevel tracking = entity instanceof EntityMovementExtension ext ? ext.sable$getTrackingSubLevel() : null;
		return foldNearbyInFace(level, layout, face, tracking, queryBox, foldLast, foldBounds);
	}

	private static @Nullable List<SavedSubLevelPose> foldNearbyInFace(
		Level level, SeamLayout layout, int face, @Nullable SubLevel tracking, AABB queryBox, boolean foldLast, boolean foldBounds
	) {
		SubLevelContainer container = SubLevelContainer.getContainer(level);
		if (container == null) {
			return null;
		}
		List<SavedSubLevelPose> saved = null;
		for (SubLevel sub : container.getAllSubLevels()) {
			SavedSubLevelPose entry = foldIntoFace(sub, layout, face, sub == tracking ? null : queryBox, foldLast, foldBounds);
			if (entry != null) {
				if (saved == null) {
					saved = new ArrayList<>(2);
				}
				saved.add(entry);
			}
		}
		return saved;
	}

	/** Restores a list returned by {@link #foldNearbyIntoEntityFace} in reverse order. */
	public static void restoreAll(@Nullable List<SavedSubLevelPose> saved) {
		if (saved == null) {
			return;
		}
		for (int i = saved.size() - 1; i >= 0; i--) {
			saved.get(i).restore();
		}
	}

	/**
	 * Temporarily folds {@code sub} from its own face into {@code targetFace} if it lies on a seam-sharing neighbor
	 * face (or space) and, when {@code queryBox != null}, its folded bounding box intersects {@code queryBox}.
	 */
	public static @Nullable SavedSubLevelPose foldIntoFace(
		SubLevel sub, SeamLayout layout, int targetFace, @Nullable AABB queryBox, boolean foldLast, boolean foldBounds
	) {
		Pose3d pose = sub.logicalPose();
		int subFace = SeamInteraction.regionFace(layout, pose.position().x(), pose.position().z());
		if (subFace < 0 || subFace == targetFace) {
			return null;
		}
		if (targetFace < SeamLayout.FACES.length && subFace < SeamLayout.FACES.length && !layout.sharesSeam(targetFace, subFace)) {
			return null;
		}
		int[] m = layout.motion(subFace, targetFace);
		BoundingBox3dc bb = sub.boundingBox();
		AABB foldedBB = new AABB(
			SeamInteraction.move(m, new Vec3(bb.minX(), bb.minY(), bb.minZ())),
			SeamInteraction.move(m, new Vec3(bb.maxX(), bb.maxY(), bb.maxZ()))
		);
		if (queryBox != null && !foldedBB.intersects(queryBox)) {
			return null;
		}
		Pose3d last = foldLast && sub.lastPose() instanceof Pose3d lp ? lp : null;
		BoundingBox3d liveBounds = foldBounds && bb instanceof BoundingBox3d b3d ? b3d : null;
		SavedSubLevelPose snapshot = new SavedSubLevelPose(
			sub,
			new Pose3d(pose),
			last != null ? new Pose3d(last) : null,
			liveBounds,
			liveBounds != null ? new BoundingBox3d(liveBounds) : null,
			foldBounds
		);
		applyMotion(pose, m);
		if (last != null) {
			applyMotion(last, m);
		}
		if (foldBounds) {
			if (liveBounds != null) {
				// Updating liveBounds directly also updates ClientSubLevel.sweptBounds without clobbering lastGlobalBounds.
				liveBounds.set(foldedBB.minX, foldedBB.minY, foldedBB.minZ, foldedBB.maxX, foldedBB.maxY, foldedBB.maxZ);
			} else {
				sub.updateBoundingBox();
			}
		}
		return snapshot;
	}

	/** Snapshot of a temporarily folded sublevel's pose and live query bounds so collision can restore it cleanly. */
	public record SavedSubLevelPose(
		SubLevel sub,
		Pose3d pose,
		@Nullable Pose3d lastPose,
		@Nullable BoundingBox3d liveBounds,
		@Nullable BoundingBox3d savedBounds,
		boolean foldBounds
	) {
		public void restore() {
			this.sub.logicalPose().set(this.pose);
			if (this.lastPose != null && this.sub.lastPose() instanceof Pose3d last) {
				last.set(this.lastPose);
			}
			if (this.liveBounds != null && this.savedBounds != null) {
				this.liveBounds.set(this.savedBounds);
			} else if (this.foldBounds) {
				this.sub.updateBoundingBox();
			}
		}
	}
}
