package dev.cubism.client.compat.distanthorizons;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiTerrainRenderPass;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.IDhApiTerrainRenderer;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import com.seibel.distanthorizons.api.objects.math.DhApiMat4f;
import com.seibel.distanthorizons.common.wrappers.McObjectConverter_neoforge;
import com.seibel.distanthorizons.core.dataObjects.fullData.sources.FullDataSourceV2;
import com.seibel.distanthorizons.core.file.fullDatafile.V2.FullDataSourceProviderV2;
import com.seibel.distanthorizons.core.level.ClientLevelModule.ClientRenderState;
import com.seibel.distanthorizons.core.level.IDhClientLevel;
import com.seibel.distanthorizons.core.pos.DhSectionPos;
import com.seibel.distanthorizons.core.render.QuadTree.LodRenderSection;
import com.seibel.distanthorizons.core.render.RenderBufferHandler;
import com.seibel.distanthorizons.core.render.RenderParam;
import com.seibel.distanthorizons.core.render.renderer.LodRenderer;
import com.seibel.distanthorizons.core.util.math.DhMat4f;
import com.seibel.distanthorizons.core.util.math.DhVec3d;
import com.seibel.distanthorizons.core.pos.blockPos.DhBlockPos2D;
import dev.cubism.client.SeamClient;
import dev.cubism.client.compat.iris.IrisFaceUniforms;
import dev.cubism.client.render.FaceLightmaps;
import dev.cubism.cube.SeamLayout;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;

/**
 * One Distant Horizons quadtree and render buffer handler per cube face.
 * DH's own {@link ClientRenderState} handles the camera face; this class ticks and renders the other faces
 * using each face's folded camera position, folded ModelView matrix, and per-face lighting.
 */
public final class DhFaces {
	private static final int FACES = SeamLayout.FACES.length;
	private static final ClientRenderState[] STATES = new ClientRenderState[FACES];
	private static final DhMat4f[] TURNS = new DhMat4f[FACES];
	private static ClientRenderState spaceState;
	private static int genFace;

	private DhFaces() {}

	/**
	 * Swaps DH's active {@link ClientRenderState} to the camera face's persistent state so crossing a seam
	 * never destroys or resets any face's quadtree or built VBOs.
	 */
	public static synchronized void syncPrimaryState(
		IDhClientLevel level, FullDataSourceProviderV2 dataProvider, AtomicReference<ClientRenderState> stateRef
	) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null || level == null || dataProvider == null) {
			return;
		}
		ClientRenderState current = stateRef.get();
		if (current == null) {
			return;
		}
		Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
		int primary = layout.regionOfX(Mth.floor(cam.x));
		int viewDiameter = ClientRenderState.getViewDiameterInBlocks();

		if (primary >= 0 && primary < FACES) {
			if (current != spaceState && !isTrackedState(current)) {
				// First time syncing: adopt DH's initial state if it's on this face, else keep it as spaceState.
				STATES[primary] = current;
			}
			ClientRenderState target = STATES[primary];
			if (target != null && target.viewDiameterInBlocks != viewDiameter) {
				target.close();
				target = null;
			}
			if (target == null) {
				target = new ClientRenderState(level, dataProvider);
				STATES[primary] = target;
			}
			if (current != target) {
				stateRef.set(target);
			}
		} else {
			if (!isTrackedState(current)) {
				spaceState = current;
			}
			if (spaceState == null || spaceState.viewDiameterInBlocks != viewDiameter) {
				if (spaceState != null) {
					spaceState.close();
				}
				spaceState = new ClientRenderState(level, dataProvider);
			}
			if (current != spaceState) {
				stateRef.set(spaceState);
			}
		}
	}

	private static boolean isTrackedState(ClientRenderState state) {
		for (ClientRenderState s : STATES) {
			if (s == state) {
				return true;
			}
		}
		return false;
	}

	public static synchronized void tickSecondary(
		IDhClientLevel level, FullDataSourceProviderV2 dataProvider, ClientRenderState primaryState
	) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null || level == null || dataProvider == null || primaryState == null) {
			return;
		}
		Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
		int primary = layout.regionOfX(Mth.floor(cam.x));
		int viewDiameter = ClientRenderState.getViewDiameterInBlocks();
		for (int f = 0; f < FACES; f++) {
			if (f == primary) {
				continue;
			}
			int[] m = layout.motion(f, primary);
			Vector3d p = foldedCamera(m, cam);
			ClientRenderState state = STATES[f];
			if (state != null && state.viewDiameterInBlocks != viewDiameter) {
				state.close();
				state = null;
			}
			if (state == null) {
				state = new ClientRenderState(level, dataProvider);
				STATES[f] = state;
			}
			state.quadtree.tryTick(new DhBlockPos2D(Mth.floor(p.x), Mth.floor(p.z)));
		}
	}

	public static synchronized void onDataSourceUpdated(FullDataSourceV2 data) {
		long pos = data.getPos();
		for (ClientRenderState state : STATES) {
			if (state != null) {
				state.quadtree.queuePosToReload(pos);
			}
		}
	}

	public static synchronized void reloadPos(long pos) {
		for (ClientRenderState state : STATES) {
			if (state != null) {
				state.quadtree.queuePosToReload(pos);
			}
		}
	}

	public static synchronized void clearRenderCache(boolean clearAll) {
		for (ClientRenderState state : STATES) {
			if (state != null) {
				state.quadtree.clearRenderDataCache(clearAll);
			}
		}
	}

	public static DhBlockPos2D nextGenerationTarget() {
		SeamLayout layout = SeamClient.layout;
		if (layout == null) {
			return null;
		}
		int f = genFace;
		genFace = (genFace + 1) % FACES;
		Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
		int primary = layout.regionOfX(Mth.floor(cam.x));
		Vector3d p = foldedCamera(layout.motion(f, primary), cam);
		return new DhBlockPos2D(Mth.floor(p.x), Mth.floor(p.z));
	}

	/** Keeps only LOD sections that overlap the face region owned by {@code handler}. */
	public static void filterSections(RenderBufferHandler handler, java.util.ArrayList<LodRenderSection> sections) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null || sections.isEmpty()) {
			return;
		}
		int face = -1;
		for (int f = 0; f < FACES; f++) {
			if (STATES[f] != null && STATES[f].renderBufferHandler == handler) {
				face = f;
				break;
			}
		}
		if (face < 0) {
			Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
			face = layout.regionOfX(Mth.floor(cam.x));
		}
		if (face < 0 || face >= FACES) {
			sections.clear();
			return;
		}
		int half = layout.radius + 32;
		int minX = layout.offsetX(face) - half;
		int maxX = layout.offsetX(face) + half;
		int minZ = -half;
		int maxZ = half;
		sections.removeIf(section -> {
			if (section == null) {
				return true;
			}
			long pos = section.pos;
			int sx = DhSectionPos.getMinCornerBlockX(pos);
			int sz = DhSectionPos.getMinCornerBlockZ(pos);
			int w = DhSectionPos.getBlockWidth(pos);
			return sx + w <= minX || sx >= maxX || sz + w <= minZ || sz >= maxZ;
		});
	}

	public static synchronized void close(ClientRenderState activeRef) {
		for (int f = 0; f < FACES; f++) {
			if (STATES[f] != null && STATES[f] != activeRef) {
				STATES[f].close();
			}
			STATES[f] = null;
		}
		if (spaceState != null && spaceState != activeRef) {
			spaceState.close();
		}
		spaceState = null;
	}

	public static void renderSecondary(
		LodRenderer renderer, IDhApiTerrainRenderer terrainRenderer, RenderParam param, EDhApiTerrainRenderPass pass,
		Operation<Void> original
	) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null) {
			return;
		}
		Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
		int primary = layout.regionOfX(Mth.floor(cam.x));

		DhApiMat4f origDhMv = new DhApiMat4f(param.dhModelViewMatrix);
		DhApiMat4f origDhMvmProj = new DhApiMat4f(param.dhMvmProjMatrix);
		DhApiMat4f origDhInvMvmProj = new DhApiMat4f(param.dhInverseMvmProjectionMatrix);
		DhApiMat4f origMcMv = new DhApiMat4f(param.mcModelViewMatrix);
		DhApiMat4f origMcInvMvmProj = new DhApiMat4f(param.mcInverseMvmProjectionMatrix);
		DhVec3d origCam = new DhVec3d(param.exactCameraPosition);
		RenderBufferHandler origHandler = param.renderBufferHandler;

		boolean useIris = SeamClient.IRIS;
		boolean bindFaceLightmap = !useIris && FaceLightmaps.ready();
		int prevActiveTex = 0;
		int prevBoundTex0 = 0;
		if (bindFaceLightmap) {
			prevActiveTex = GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE);
			GL13C.glActiveTexture(GL13C.GL_TEXTURE0);
			prevBoundTex0 = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
		}

		try {
			for (int f = 0; f < FACES; f++) {
				ClientRenderState state = STATES[f];
				if (f == primary || state == null) {
					continue;
				}
				int[] m = layout.motion(f, primary);
				double dhReach = state.viewDiameterInBlocks * 0.5;
				if ((m[4] == -1 && !SeamClient.seesOpposite(layout, cam, dhReach)) || SeamClient.faceHidden(layout, cam, f)) {
					continue;
				}
				Vector3d p = foldedCamera(m, cam);
				DhMat4f turn = dhTurn(f, m);

				param.exactCameraPosition.set(p.x, p.y, p.z);
				param.dhModelViewMatrix.set(origDhMv);
				param.dhModelViewMatrix.multiply(turn);
				param.dhMvmProjMatrix.set(param.dhProjectionMatrix);
				param.dhMvmProjMatrix.multiply(param.dhModelViewMatrix);
				param.dhInverseMvmProjectionMatrix.set(param.dhMvmProjMatrix);
				if (param.dhInverseMvmProjectionMatrix.canInvert()) {
					param.dhInverseMvmProjectionMatrix.invert();
				}

				param.mcModelViewMatrix.set(origMcMv);
				param.mcModelViewMatrix.multiply(turn);
				param.mcInverseMvmProjectionMatrix.set(param.mcProjectionMatrix);
				param.mcInverseMvmProjectionMatrix.multiply(param.mcModelViewMatrix);
				if (param.mcInverseMvmProjectionMatrix.canInvert()) {
					param.mcInverseMvmProjectionMatrix.invert();
				}

				param.renderBufferHandler = state.renderBufferHandler;
				param.apiCopy.update(param);

				if (pass == EDhApiTerrainRenderPass.OPAQUE) {
					state.renderBufferHandler.buildRenderList(param);
				}
				if (useIris) {
					IrisFaceUniforms.beginFace(m);
				} else if (bindFaceLightmap) {
					GL13C.glActiveTexture(GL13C.GL_TEXTURE0);
					GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, FaceLightmaps.textureId(f, prevBoundTex0));
				}

				original.call(renderer, terrainRenderer, state.renderBufferHandler, param, pass);
			}
		} finally {
			param.dhModelViewMatrix.set(origDhMv);
			param.dhMvmProjMatrix.set(origDhMvmProj);
			param.dhInverseMvmProjectionMatrix.set(origDhInvMvmProj);
			param.mcModelViewMatrix.set(origMcMv);
			param.mcInverseMvmProjectionMatrix.set(origMcInvMvmProj);
			param.exactCameraPosition.set(origCam);
			param.renderBufferHandler = origHandler;
			param.apiCopy.update(param);
			if (useIris) {
				IrisFaceUniforms.endFaces();
			}
			if (bindFaceLightmap) {
				GL13C.glActiveTexture(GL13C.GL_TEXTURE0);
				GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, prevBoundTex0);
				GL13C.glActiveTexture(prevActiveTex);
			}
		}
	}

	private static DhMat4f dhTurn(int face, int[] m) {
		Matrix4f turn = new Matrix4f(m[0], m[3], m[6], 0, m[1], m[4], m[7], 0, m[2], m[5], m[8], 0, 0, 0, 0, 1);
		DhMat4f converted = McObjectConverter_neoforge.convert(turn);
		TURNS[face] = converted;
		return converted;
	}

	private static Vector3d foldedCamera(int[] m, Vec3 camera) {
		double cx = camera.x - m[9], cy = camera.y - m[10], cz = camera.z - m[11];
		return new Vector3d(
			m[0] * cx + m[3] * cy + m[6] * cz,
			m[1] * cx + m[4] * cy + m[7] * cz,
			m[2] * cx + m[5] * cy + m[8] * cz
		);
	}
}
