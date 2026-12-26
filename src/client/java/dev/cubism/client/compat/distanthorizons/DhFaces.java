package dev.cubism.client.compat.distanthorizons;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiTerrainRenderPass;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.IDhApiTerrainRenderer;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import com.seibel.distanthorizons.api.objects.math.DhApiMat4f;
import com.seibel.distanthorizons.common.wrappers.McObjectConverter_neoforge;
import com.seibel.distanthorizons.core.config.Config;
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
import net.minecraft.world.level.Level;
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
	private static int turnsPrimary = -1;
	private static IDhClientLevel ownerLevel;
	private static ClientRenderState spaceState;
	private static final java.util.concurrent.atomic.AtomicInteger GEN_FACE = new java.util.concurrent.atomic.AtomicInteger();
	private static final java.util.concurrent.atomic.AtomicInteger GEN_POLLS = new java.util.concurrent.atomic.AtomicInteger();
	private static int tickCount;
	private static int activeRenderFace = -1;
	private static boolean secondaryRender;
	private static double activeRenderCamX;
	private static double activeRenderCamY;
	private static double activeRenderCamZ;

	private DhFaces() {}

	public static int activeRenderFace() {
		return activeRenderFace;
	}

	public static boolean isSecondaryRender() {
		return secondaryRender;
	}

	public static double activeRenderCamX() {
		return activeRenderCamX;
	}

	public static double activeRenderCamY() {
		return activeRenderCamY;
	}

	public static double activeRenderCamZ() {
		return activeRenderCamZ;
	}

	public static void setPrimaryActiveRender(double camX, double camY, double camZ) {
		SeamLayout layout = SeamClient.layout;
		secondaryRender = false;
		activeRenderCamX = camX;
		activeRenderCamY = camY;
		activeRenderCamZ = camZ;
		if (layout == null) {
			activeRenderFace = -1;
			return;
		}
		activeRenderFace = layout.regionOfX(Mth.floor(camX));
	}

	public static void clearActiveRender() {
		activeRenderFace = -1;
		secondaryRender = false;
	}

	private static boolean dhRenderingEnabled() {
		return Boolean.TRUE.equals(Config.Client.quickEnableRendering.get());
	}

	/**
	 * Swaps DH's active {@link ClientRenderState} to the camera face's persistent state so crossing a seam
	 * never destroys or resets any face's quadtree or built VBOs.
	 */
	public static synchronized void syncPrimaryState(
		IDhClientLevel level, FullDataSourceProviderV2 dataProvider, AtomicReference<ClientRenderState> stateRef,
		boolean usePlayerPos
	) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null || level == null || dataProvider == null || !dhRenderingEnabled()) {
			return;
		}
		ClientRenderState current = stateRef.get();
		if (current == null) {
			return;
		}
		if (ownerLevel != null && ownerLevel != level) {
			closeAllExcept(current);
		}
		ownerLevel = level;
		Vec3 cam = refPos(usePlayerPos);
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
				target.quadtree.tryTick(new DhBlockPos2D(Mth.floor(cam.x), Mth.floor(cam.z)));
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

	private static Vec3 refPos(boolean usePlayerPos) {
		Minecraft mc = Minecraft.getInstance();
		var player = mc.player;
		if (usePlayerPos && player != null) {
			return player.position();
		}
		return mc.gameRenderer.getMainCamera().getPosition();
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
		if (!dhRenderingEnabled()) {
			if (ownerLevel == level) {
				closeAllExcept(primaryState);
				ownerLevel = null;
			}
			return;
		}
		if (ownerLevel != null && ownerLevel != level) {
			return;
		}
		Vec3 cam = refPos(true);
		int primary = layout.regionOfX(Mth.floor(cam.x));
		int viewDiameter = ClientRenderState.getViewDiameterInBlocks();
		tickCount++;
		for (int f = 0; f < FACES; f++) {
			if (f == primary) {
				continue;
			}
			ClientRenderState state = STATES[f];
			if (state != null && state.viewDiameterInBlocks != viewDiameter) {
				state.close();
				STATES[f] = null;
				state = null;
			}
			int[] m = layout.motion(f, primary);
			boolean visible = (m[4] != -1 || SeamClient.seesOpposite(layout, cam, viewDiameter * 0.5))
				&& !SeamClient.faceHidden(layout, cam, f);
			if (state == null && !visible) {
				continue;
			}
			boolean created = state == null;
			if (created) {
				state = new ClientRenderState(level, dataProvider);
				STATES[f] = state;
			}
			if (!created && !visible && ((tickCount + f) & 31) != 0) {
				continue;
			}
			Vector3d p = foldedCamera(m, cam);
			state.quadtree.tryTick(new DhBlockPos2D(Mth.floor(p.x), Mth.floor(p.z)));
		}
	}

	public static synchronized void onDataSourceUpdated(IDhClientLevel level, FullDataSourceV2 data) {
		reloadPos(level, data.getPos());
	}

	public static synchronized void reloadPos(IDhClientLevel level, long pos) {
		if (ownerLevel != null && level != null && ownerLevel != level) {
			return;
		}
		SeamLayout layout = SeamClient.layout;
		if (layout == null) {
			for (ClientRenderState state : STATES) {
				if (state != null) {
					state.quadtree.queuePosToReload(pos);
				}
			}
			return;
		}
		int sx = DhSectionPos.getMinCornerBlockX(pos);
		int sz = DhSectionPos.getMinCornerBlockZ(pos);
		int w = DhSectionPos.getBlockWidth(pos);
		int limit = layout.radius + layout.openHeight;
		if (sz + w <= -limit || sz >= limit) {
			return;
		}
		for (int f = 0; f < FACES; f++) {
			ClientRenderState state = STATES[f];
			if (state == null) {
				continue;
			}
			int ox = layout.offsetX(f);
			if (sx + w > ox - limit && sx < ox + limit) {
				state.quadtree.queuePosToReload(pos);
			}
		}
	}

	public static synchronized void clearRenderCache(IDhClientLevel level, boolean clearAll) {
		if (ownerLevel != null && level != null && ownerLevel != level) {
			return;
		}
		for (ClientRenderState state : STATES) {
			if (state != null) {
				state.quadtree.clearRenderDataCache(clearAll);
			}
		}
	}

	public static DhBlockPos2D nextGenerationTarget(Level targetLevel) {
		if (!dhRenderingEnabled() || targetLevel == null) {
			return null;
		}
		SeamLayout layout = SeamClient.layout;
		var clientLevel = Minecraft.getInstance().level;
		if (layout == null || clientLevel == null || !clientLevel.dimension().equals(targetLevel.dimension())
			|| SeamLayout.of(targetLevel) == null) {
			return null;
		}
		Vec3 cam = refPos(true);
		int primary = layout.regionOfX(Mth.floor(cam.x));
		// Rotate target face every 32 polls so DH's task queue doesn't thrash between faces every call.
		int start = (GEN_POLLS.getAndIncrement() & 31) == 0 ? GEN_FACE.getAndIncrement() : GEN_FACE.get();
		boolean includeHidden = (start & 7) == 0;
		for (int attempt = 0; attempt < FACES; attempt++) {
			int f = Math.floorMod(start + attempt, FACES);
			int[] m = layout.motion(f, primary);
			boolean visible = f == primary || primary < 0 || primary >= FACES
				|| ((m[4] != -1 || SeamClient.seesOpposite(layout, cam, ClientRenderState.getViewDiameterInBlocks() * 0.5))
					&& !SeamClient.faceHidden(layout, cam, f));
			if (visible || includeHidden) {
				if (attempt > 0) {
					GEN_FACE.set(f);
				}
				Vector3d p = foldedCamera(m, cam);
				return new DhBlockPos2D(Mth.floor(p.x), Mth.floor(p.z));
			}
		}
		return new DhBlockPos2D(Mth.floor(cam.x), Mth.floor(cam.z));
	}

	/** Keeps only LOD sections that overlap the face region owned by {@code handler}. */
	public static synchronized void filterSections(RenderBufferHandler handler, java.util.ArrayList<LodRenderSection> sections) {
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
		int half = layout.radius + layout.openHeight;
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

	public static synchronized void close(IDhClientLevel level, ClientRenderState activeRef) {
		if (ownerLevel != null && level != null && ownerLevel != level) {
			return;
		}
		closeAllExcept(activeRef);
		ownerLevel = null;
	}

	private static void closeAllExcept(ClientRenderState activeRef) {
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

	public static synchronized void renderSecondary(
		LodRenderer renderer, IDhApiTerrainRenderer terrainRenderer, RenderParam param, EDhApiTerrainRenderPass pass,
		Operation<Void> original
	) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null) {
			return;
		}
		DhApiMat4f origDhMv = new DhApiMat4f(param.dhModelViewMatrix);
		DhApiMat4f origDhMvmProj = new DhApiMat4f(param.dhMvmProjMatrix);
		DhApiMat4f origDhInvMvmProj = new DhApiMat4f(param.dhInverseMvmProjectionMatrix);
		DhApiMat4f origMcMv = new DhApiMat4f(param.mcModelViewMatrix);
		DhApiMat4f origMcInvMvmProj = new DhApiMat4f(param.mcInverseMvmProjectionMatrix);
		DhVec3d origCam = new DhVec3d(param.exactCameraPosition);
		RenderBufferHandler origHandler = param.renderBufferHandler;
		Vec3 cam = new Vec3(origCam.x, origCam.y, origCam.z);
		int primary = layout.regionOfX(Mth.floor(cam.x));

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
				DhMat4f turn = dhTurn(f, primary, m);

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

				activeRenderFace = f;
				secondaryRender = true;
				activeRenderCamX = p.x;
				activeRenderCamY = p.y;
				activeRenderCamZ = p.z;
				original.call(renderer, terrainRenderer, state.renderBufferHandler, param, pass);
			}
		} finally {
			activeRenderFace = -1;
			secondaryRender = false;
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

	private static DhMat4f dhTurn(int face, int primary, int[] m) {
		if (turnsPrimary != primary) {
			java.util.Arrays.fill(TURNS, null);
			turnsPrimary = primary;
		}
		DhMat4f cached = TURNS[face];
		if (cached != null) {
			return cached;
		}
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

	private static int spaceDepthProgram = -1;
	private static int spaceDepthUniformMvp = -1;
	private static final Matrix4f SPACE_MV = new Matrix4f();
	private static final Matrix4f SPACE_PROJ = new Matrix4f();
	private static final Matrix4f SPACE_MVP = new Matrix4f();
	private static final float[] SPACE_MAT_BUF = new float[16];

	private static boolean ensureSpaceDepthProgram() {
		if (spaceDepthProgram > 0) {
			return true;
		}
		int vs = org.lwjgl.opengl.GL20C.glCreateShader(org.lwjgl.opengl.GL20C.GL_VERTEX_SHADER);
		org.lwjgl.opengl.GL20C.glShaderSource(vs, "#version 150 core\nin vec3 Position;\nuniform mat4 uMvp;\nvoid main(){gl_Position=uMvp*vec4(Position,1.0);}");
		org.lwjgl.opengl.GL20C.glCompileShader(vs);
		if (org.lwjgl.opengl.GL20C.glGetShaderi(vs, org.lwjgl.opengl.GL20C.GL_COMPILE_STATUS) == 0) {
			org.lwjgl.opengl.GL20C.glDeleteShader(vs);
			return false;
		}
		int fs = org.lwjgl.opengl.GL20C.glCreateShader(org.lwjgl.opengl.GL20C.GL_FRAGMENT_SHADER);
		org.lwjgl.opengl.GL20C.glShaderSource(fs, "#version 150 core\nvoid main(){}");
		org.lwjgl.opengl.GL20C.glCompileShader(fs);
		if (org.lwjgl.opengl.GL20C.glGetShaderi(fs, org.lwjgl.opengl.GL20C.GL_COMPILE_STATUS) == 0) {
			org.lwjgl.opengl.GL20C.glDeleteShader(vs);
			org.lwjgl.opengl.GL20C.glDeleteShader(fs);
			return false;
		}
		int prog = org.lwjgl.opengl.GL20C.glCreateProgram();
		org.lwjgl.opengl.GL20C.glAttachShader(prog, vs);
		org.lwjgl.opengl.GL20C.glAttachShader(prog, fs);
		org.lwjgl.opengl.GL20C.glBindAttribLocation(prog, 0, "Position");
		org.lwjgl.opengl.GL20C.glLinkProgram(prog);
		org.lwjgl.opengl.GL20C.glDeleteShader(vs);
		org.lwjgl.opengl.GL20C.glDeleteShader(fs);
		if (org.lwjgl.opengl.GL20C.glGetProgrami(prog, org.lwjgl.opengl.GL20C.GL_LINK_STATUS) == 0) {
			org.lwjgl.opengl.GL20C.glDeleteProgram(prog);
			return false;
		}
		spaceDepthProgram = prog;
		spaceDepthUniformMvp = org.lwjgl.opengl.GL20C.glGetUniformLocation(prog, "uMvp");
		return true;
	}

	/**
	 * Writes each visible planet's true world-space depth into Distant Horizons' currently bound depth buffer
	 * before DH draws opaque LODs in {@code cubism:space}, using a raw GL program so Iris/MC FBO state is untouched.
	 */
	public static void renderSpacePlanetDepth(RenderParam param) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null || !dev.cubism.space.PlanetRegistry.isSpace(mc.level) || !ensureSpaceDepthProgram()) {
			return;
		}
		Matrix4f dhMv = SPACE_MV.set(param.dhModelViewMatrix.getValuesAsArray()).transpose();
		Matrix4f dhProj = SPACE_PROJ.set(param.dhProjectionMatrix.getValuesAsArray()).transpose();
		double camX = param.exactCameraPosition.x;
		double camY = param.exactCameraPosition.y;
		double camZ = param.exactCameraPosition.z;

		int prevProgram = GL11C.glGetInteger(org.lwjgl.opengl.GL20C.GL_CURRENT_PROGRAM);
		int prevVao = GL11C.glGetInteger(org.lwjgl.opengl.GL30C.GL_VERTEX_ARRAY_BINDING);
		boolean prevDepthTest = GL11C.glIsEnabled(GL11C.GL_DEPTH_TEST);
		boolean prevDepthMask = GL11C.glGetBoolean(GL11C.GL_DEPTH_WRITEMASK);
		int prevDepthFunc = GL11C.glGetInteger(GL11C.GL_DEPTH_FUNC);
		boolean prevCull = GL11C.glIsEnabled(GL11C.GL_CULL_FACE);

		GL11C.glColorMask(false, false, false, false);
		GL11C.glEnable(GL11C.GL_DEPTH_TEST);
		GL11C.glDepthFunc(GL11C.GL_LEQUAL);
		GL11C.glDepthMask(true);
		GL11C.glEnable(GL11C.GL_CULL_FACE);
		org.lwjgl.opengl.GL20C.glUseProgram(spaceDepthProgram);
		try {
			double worldTicks = dev.cubism.space.SolarSystem.worldTicks(mc.level, mc.getTimer().getGameTimeDeltaPartialTick(false));
			org.joml.Matrix4f rotMat = new org.joml.Matrix4f();
			for (dev.cubism.space.PlanetRegistry.PlanetEntry planet : dev.cubism.space.PlanetRegistry.all(true)) {
				if (!planet.visibleFromSpace()) {
					continue;
				}
				SeamLayout planetLayout = SeamLayout.ofClient(planet.dimension());
				com.mojang.blaze3d.vertex.VertexBuffer[] faces = dev.cubism.client.render.PlanetView.faceMeshes(planet.dimension(), planetLayout);
				if (faces == null || planetLayout == null) {
					continue;
				}
				Vec3 pPos = planet.positionAt(worldTicks);
				rotMat.set(planet.orientationAtF(worldTicks));
				SPACE_MVP.set(dhProj).mul(dhMv).translate(
					(float) (pPos.x - camX),
					(float) (pPos.y - camY),
					(float) (pPos.z - camZ)
				).mul(rotMat);
				SPACE_MVP.get(SPACE_MAT_BUF);
				org.lwjgl.opengl.GL20C.glUniformMatrix4fv(spaceDepthUniformMvp, false, SPACE_MAT_BUF);
				for (com.mojang.blaze3d.vertex.VertexBuffer vb : faces) {
					if (vb != null && !vb.isInvalid()) {
						vb.bind();
						vb.draw();
					}
				}
			}
			com.mojang.blaze3d.vertex.VertexBuffer sunVb = dev.cubism.client.render.CubeSky.sunCubeMesh();
			if (sunVb != null && !sunVb.isInvalid()) {
				float sunSpin = (float) ((worldTicks / 120000.0) * Math.PI * 2.0);
				float sunR = (float) dev.cubism.space.SolarSystem.SUN_RADIUS;
				SPACE_MVP.set(dhProj).mul(dhMv).translate(
					(float) (dev.cubism.space.SolarSystem.SUN_CENTER.x - camX),
					(float) (dev.cubism.space.SolarSystem.SUN_CENTER.y - camY),
					(float) (dev.cubism.space.SolarSystem.SUN_CENTER.z - camZ)
				).rotateY(sunSpin).rotateX((float) Math.toRadians(22.0)).rotateZ((float) Math.toRadians(14.0)).scale(sunR);
				SPACE_MVP.get(SPACE_MAT_BUF);
				org.lwjgl.opengl.GL20C.glUniformMatrix4fv(spaceDepthUniformMvp, false, SPACE_MAT_BUF);
				sunVb.bind();
				sunVb.draw();
			}
		} finally {
			org.lwjgl.opengl.GL30C.glBindVertexArray(prevVao);
			org.lwjgl.opengl.GL20C.glUseProgram(prevProgram);
			GL11C.glColorMask(true, true, true, true);
			GL11C.glDepthMask(prevDepthMask);
			GL11C.glDepthFunc(prevDepthFunc);
			if (!prevDepthTest) {
				GL11C.glDisable(GL11C.GL_DEPTH_TEST);
			}
			if (!prevCull) {
				GL11C.glDisable(GL11C.GL_CULL_FACE);
			}
		}
	}
}
