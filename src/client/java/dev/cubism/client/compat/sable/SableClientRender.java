package dev.cubism.client.compat.sable;

import dev.cubism.client.CubeFlight;
import dev.cubism.client.SeamClient;
import dev.cubism.client.compat.iris.IrisFaceUniforms;
import dev.cubism.client.compat.sodium.SeamFaces;
import dev.cubism.compat.sable.SableCommonLink;
import dev.cubism.cube.SeamLayout;
import dev.cubism.gravity.GravityEntityAccess;
import dev.cubism.network.CubeNetworking;
import dev.cubism.seam.SeamCrossing;
import dev.cubism.seam.SeamInteraction;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.network.client.SubLevelSnapshotInterpolator;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.render.dispatcher.SubLevelRenderDispatcher;
import foundry.veil.api.client.render.CullFrustum;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3d;
import org.joml.Matrix4f;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * Culls and renders Sable {@link ClientSubLevel}s across visible cube faces using {@link SeamFaces}'s folded transforms.
 */
public final class SableClientRender {
	private static final Logger LOGGER = LoggerFactory.getLogger("cubism-sable");
	public static boolean folding;
	public static int debugCameraFrames;

	private SableClientRender() {}

	private static List<ClientSubLevel> inFace(Iterable<ClientSubLevel> all, SeamLayout layout, int face) {
		List<ClientSubLevel> list = new ArrayList<>();
		for (ClientSubLevel sub : all) {
			Vector3dc p = sub.renderPose().position();
			int region = layout.regionAt(Mth.floor(p.x()), Mth.floor(p.z()));
			if (region < 0) {
				region = layout.regionOfX(Mth.floor(p.x()));
			}
			if (region == face) {
				list.add(sub);
			}
		}
		return list;
	}

	public static void updateCulling(
		SubLevelRenderDispatcher dispatcher, Iterable<ClientSubLevel> all,
		double camX, double camY, double camZ, CullFrustum primaryFrustum, boolean isSpectator
	) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null || !SeamClient.SODIUM || !SeamFaces.active()) {
			dispatcher.updateCulling(all, camX, camY, camZ, primaryFrustum, isSpectator);
			return;
		}
		int primary = SeamFaces.primary();
		List<ClientSubLevel> primaryList = inFace(all, layout, primary);
		if (!primaryList.isEmpty()) {
			dispatcher.updateCulling(primaryList, camX, camY, camZ, primaryFrustum, isSpectator);
		}
		for (int f = 0; f <= SeamLayout.SPACE; f++) {
			if (f == primary || !SeamFaces.isDrawn(f)) {
				continue;
			}
			List<ClientSubLevel> secondary = inFace(all, layout, f);
			if (!secondary.isEmpty()) {
				Vector3d p = SeamFaces.facePosition(f);
				dispatcher.updateCulling(secondary, p.x, p.y, p.z, new FoldedCullFrustum(primaryFrustum, SeamFaces.faceMotion(f)), isSpectator);
			}
		}
	}

	public static void renderSectionLayer(
		SubLevelRenderDispatcher dispatcher, Iterable<ClientSubLevel> all, RenderType layer, ShaderInstance shader,
		double camX, double camY, double camZ, Matrix4f modelView, Matrix4f projection, float partialTicks
	) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null || !SeamClient.SODIUM || !SeamFaces.active()) {
			dispatcher.renderSectionLayer(all, layer, shader, camX, camY, camZ, modelView, projection, partialTicks);
			return;
		}
		int primary = SeamFaces.primary();
		List<ClientSubLevel> primaryList = inFace(all, layout, primary);
		if (!primaryList.isEmpty()) {
			dispatcher.renderSectionLayer(primaryList, layer, shader, camX, camY, camZ, modelView, projection, partialTicks);
		}
		boolean iris = SeamClient.IRIS && dev.cubism.client.compat.iris.CubeShaderPatch.packInUse();
		boolean beganIris = false;
		try {
			for (int f = 0; f <= SeamLayout.SPACE; f++) {
				if (f == primary || !SeamFaces.isDrawn(f)) {
					continue;
				}
				List<ClientSubLevel> secondary = inFace(all, layout, f);
				if (secondary.isEmpty()) {
					continue;
				}
				int[] m = SeamFaces.faceMotion(f);
				if (iris) {
					IrisFaceUniforms.beginFace(m);
					beganIris = true;
				}
				Vector3d p = SeamFaces.facePosition(f);
				Matrix4f turnedMV = new Matrix4f(modelView).mul(SeamFaces.turnMatrixFor(f, m));
				dispatcher.renderSectionLayer(secondary, layer, shader, p.x, p.y, p.z, turnedMV, projection, partialTicks);
			}
		} finally {
			if (beganIris) {
				IrisFaceUniforms.endFaces();
			}
		}
	}

	public static void renderAfterSections(
		SubLevelRenderDispatcher dispatcher, Iterable<ClientSubLevel> all,
		double camX, double camY, double camZ, Matrix4f modelView, Matrix4f projection, float partialTicks
	) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null || !SeamClient.SODIUM || !SeamFaces.active()) {
			dispatcher.renderAfterSections(all, camX, camY, camZ, modelView, projection, partialTicks);
			return;
		}
		int primary = SeamFaces.primary();
		List<ClientSubLevel> primaryList = inFace(all, layout, primary);
		if (!primaryList.isEmpty()) {
			dispatcher.renderAfterSections(primaryList, camX, camY, camZ, modelView, projection, partialTicks);
		}
		boolean iris = SeamClient.IRIS && dev.cubism.client.compat.iris.CubeShaderPatch.packInUse();
		boolean beganIris = false;
		try {
			for (int f = 0; f <= SeamLayout.SPACE; f++) {
				if (f == primary || !SeamFaces.isDrawn(f)) {
					continue;
				}
				List<ClientSubLevel> secondary = inFace(all, layout, f);
				if (secondary.isEmpty()) {
					continue;
				}
				int[] m = SeamFaces.faceMotion(f);
				if (iris) {
					IrisFaceUniforms.beginFace(m);
					beganIris = true;
				}
				Vector3d p = SeamFaces.facePosition(f);
				Matrix4f turnedMV = new Matrix4f(modelView).mul(SeamFaces.turnMatrixFor(f, m));
				dispatcher.renderAfterSections(secondary, p.x, p.y, p.z, turnedMV, projection, partialTicks);
			}
		} finally {
			if (beganIris) {
				IrisFaceUniforms.endFaces();
			}
		}
	}

	/**
	 * Temporarily folds the {@link ClientSubLevel}'s {@code renderPose} into {@code camPos}'s face when straddling
	 * a seam or space, returning a restore callback or null when no folding is needed.
	 */
	public static @Nullable Runnable foldRenderPoseIntoCameraFace(ClientLevel level, BlockPos plotPos, Vec3 camPos) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null
			|| !(Sable.HELPER.getContaining(level, plotPos) instanceof ClientSubLevel sub)
			|| !(sub.renderPose() instanceof Pose3d rp)) {
			return null;
		}
		int camFace = SeamInteraction.regionFace(layout, camPos.x, camPos.z);
		int subFace = SeamInteraction.regionFace(layout, rp.position().x(), rp.position().z());
		if (camFace < 0 || subFace < 0 || camFace == subFace) {
			return null;
		}
		if (camFace < SeamLayout.FACES.length && subFace < SeamLayout.FACES.length && !layout.sharesSeam(camFace, subFace)) {
			return null;
		}
		Pose3d saved = new Pose3d(rp);
		SableCommonLink.applyMotion(rp, layout.motion(subFace, camFace));
		return () -> rp.set(saved);
	}

	/** Folds a {@link ClientSubLevel}'s snapshot buffer, logical pose, and render pose across a seam. */
	public static void foldSubLevel(ClientSubLevel subLevel, SeamLayout layout, int fromFace, int toFace) {
		int[] m = layout.motion(fromFace, toFace);
		Quaterniond rot = new Matrix3d(
			m[0], m[3], m[6],
			m[1], m[4], m[7],
			m[2], m[5], m[8]
		).getNormalizedRotation(new Quaterniond());
		SubLevelSnapshotInterpolator interpolator = subLevel.getInterpolator();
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
		if (subLevel.renderPose() instanceof Pose3d render) {
			Vec3 movedRen = SeamInteraction.move(m, new Vec3(render.position().x(), render.position().y(), render.position().z()));
			render.position().set(movedRen.x, movedRen.y, movedRen.z);
			render.orientation().set(new Quaterniond(rot).mul(render.orientation()).normalize());
		}
		subLevel.updateLastPose();
		subLevel.forceUpdateBounds();
	}

	/** Atomically folds a crossing {@link ClientSubLevel} and any seated local player in the same frame. */
	public static void handleCross(CubeNetworking.SubLevelCrossPayload payload) {
		ClientLevel level = Minecraft.getInstance().level;
		SeamLayout layout = SeamClient.layout;
		int fromFace = payload.fromFace();
		int toFace = payload.toFace();
		if (level == null || layout == null || fromFace < 0 || fromFace > SeamLayout.SPACE || toFace < 0 || toFace > SeamLayout.SPACE || fromFace == toFace) {
			return;
		}
		ClientSubLevel targetSub = SubLevelContainer.getContainer(level).getSubLevel(payload.subLevelId()) instanceof ClientSubLevel s ? s : null;
		LOGGER.info("client handleCross: sub={} {}->{} found={} seated={}", payload.subLevelId(), fromFace, toFace, targetSub != null, payload.seated());
		if (targetSub != null) {
			Vector3dc p = targetSub.logicalPose().position();
			int subFace = layout.regionAt(Mth.floor(p.x()), Mth.floor(p.z()));
			if (subFace < 0) {
				subFace = layout.regionOfX(Mth.floor(p.x()));
			}
			if (subFace == fromFace) {
				foldSubLevel(targetSub, layout, fromFace, toFace);
			}
		}
		if (payload.seated() && Minecraft.getInstance().player instanceof LocalPlayer player) {
			int playerFace = layout.regionAt(Mth.floor(player.getX()), Mth.floor(player.getZ()));
			if (playerFace < 0) {
				if (targetSub != null) {
					Vector3dc sp = targetSub.logicalPose().position();
					player.setPos(sp.x(), sp.y(), sp.z());
					player.xo = player.xOld = sp.x();
					player.yo = player.yOld = sp.y();
					player.zo = player.zOld = sp.z();
					level.getChunkSource().updateViewCenter(SectionPos.blockToSectionCoord(sp.x()), SectionPos.blockToSectionCoord(sp.z()));
				}
				return;
			}
			if (playerFace != toFace) {
				if (toFace == SeamLayout.SPACE) {
					((GravityEntityAccess) player).cubism$setSpaceFace(playerFace);
				}
				int[] m = layout.motion(playerFace, toFace);
				SeamCrossing.Turned turned = SeamCrossing.turned(layout, player, playerFace, toFace);
				Vec3 movedOld = SeamInteraction.move(m, player.position());
				player.setPos(turned.position());
				player.xo = movedOld.x;
				player.yo = movedOld.y;
				player.zo = movedOld.z;
				player.xOld = movedOld.x;
				player.yOld = movedOld.y;
				player.zOld = movedOld.z;
				player.setDeltaMovement(turned.velocity());
				level.getChunkSource().updateViewCenter(SectionPos.blockToSectionCoord(player.getX()), SectionPos.blockToSectionCoord(player.getZ()));
				CubeFlight.crossedByPacket(player, m);
				debugCameraFrames = 6;
				LOGGER.info("  client player moved to ({}, {}, {}) playerFace={} keptRot=({},{})",
					String.format("%.1f", player.getX()), String.format("%.1f", player.getY()), String.format("%.1f", player.getZ()), playerFace,
					String.format("%.1f", player.getYRot()), String.format("%.1f", player.getXRot()));
			}
		}
	}
}
