package dev.cubism.client.compat.sable;

import dev.cubism.client.SeamClient;
import dev.cubism.client.compat.iris.IrisFaceUniforms;
import dev.cubism.client.compat.sodium.SeamFaces;
import dev.cubism.compat.sable.SableCommonLink;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamInteraction;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.render.dispatcher.SubLevelRenderDispatcher;
import foundry.veil.api.client.render.CullFrustum;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Culls and renders Sable {@link ClientSubLevel}s across visible cube faces using {@link SeamFaces}'s folded transforms.
 */
public final class SableClientRender {
	public static boolean folding;

	private SableClientRender() {}

	private static List<ClientSubLevel> inFace(Iterable<ClientSubLevel> all, SeamLayout layout, int face) {
		List<ClientSubLevel> list = new ArrayList<>();
		for (ClientSubLevel sub : all) {
			Vector3dc p = sub.renderPose().position();
			if (layout.regionAt(Mth.floor(p.x()), Mth.floor(p.z())) == face) {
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
		if (layout == null || !SeamFaces.active()) {
			dispatcher.updateCulling(all, camX, camY, camZ, primaryFrustum, isSpectator);
			return;
		}
		int primary = SeamFaces.primary();
		List<ClientSubLevel> primaryList = inFace(all, layout, primary);
		if (!primaryList.isEmpty()) {
			dispatcher.updateCulling(primaryList, camX, camY, camZ, primaryFrustum, isSpectator);
		}
		for (int f = 0; f < SeamLayout.FACES.length; f++) {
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
		if (layout == null || !SeamFaces.active()) {
			dispatcher.renderSectionLayer(all, layer, shader, camX, camY, camZ, modelView, projection, partialTicks);
			return;
		}
		int primary = SeamFaces.primary();
		List<ClientSubLevel> primaryList = inFace(all, layout, primary);
		if (!primaryList.isEmpty()) {
			dispatcher.renderSectionLayer(primaryList, layer, shader, camX, camY, camZ, modelView, projection, partialTicks);
		}
		boolean iris = SeamClient.IRIS;
		boolean beganIris = false;
		for (int f = 0; f < SeamLayout.FACES.length; f++) {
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
		if (beganIris) {
			IrisFaceUniforms.endFaces();
		}
	}

	public static void renderAfterSections(
		SubLevelRenderDispatcher dispatcher, Iterable<ClientSubLevel> all,
		double camX, double camY, double camZ, Matrix4f modelView, Matrix4f projection, float partialTicks
	) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null || !SeamFaces.active()) {
			dispatcher.renderAfterSections(all, camX, camY, camZ, modelView, projection, partialTicks);
			return;
		}
		int primary = SeamFaces.primary();
		List<ClientSubLevel> primaryList = inFace(all, layout, primary);
		if (!primaryList.isEmpty()) {
			dispatcher.renderAfterSections(primaryList, camX, camY, camZ, modelView, projection, partialTicks);
		}
		boolean iris = SeamClient.IRIS;
		boolean beganIris = false;
		for (int f = 0; f < SeamLayout.FACES.length; f++) {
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
		if (beganIris) {
			IrisFaceUniforms.endFaces();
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
}
