package dev.cubism.client.render;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.cubism.client.SeamClient;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL30C;

/**
 * Offscreen 6-face (3x2) sky reflection atlas holding Cubism's real rendered 3D planets, 3D asteroid belt,
 * and 3D rotating Sun in the camera face's world frame. Bound to Iris shaders as {@code cubism_skyReflTex} so
 * water and PBR reflections remain 100% real even when sky objects leave the viewport (e.g. while zooming or looking down).
 */
public final class SkyReflectionAtlas {
	public static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath("cubism", "dynamic/sky_refl");
	private static final int TILE = 512;
	private static final int WIDTH = TILE * 3;
	private static final int HEIGHT = TILE * 2;
	private static final float FOV_RAD = (float) Math.toRadians(90.0);

	private static final Matrix4f PROJ = new Matrix4f().perspective(FOV_RAD, 1.0F, 0.05F, 5000.0F);
	private static final Matrix4f[] FACE_VIEWS = {
		new Matrix4f().lookAt(0, 0, 0,  1,  0,  0, 0,  1,  0), // 0: +X -> (col 0, row 0)
		new Matrix4f().lookAt(0, 0, 0, -1,  0,  0, 0,  1,  0), // 1: -X -> (col 1, row 0)
		new Matrix4f().lookAt(0, 0, 0,  0,  1,  0, 0,  0, -1), // 2: +Y -> (col 2, row 0)
		new Matrix4f().lookAt(0, 0, 0,  0, -1,  0, 0,  0,  1), // 3: -Y -> (col 0, row 1)
		new Matrix4f().lookAt(0, 0, 0,  0,  0,  1, 0,  1,  0), // 4: +Z -> (col 1, row 1)
		new Matrix4f().lookAt(0, 0, 0,  0,  0, -1, 0,  1,  0), // 5: -Z -> (col 2, row 1)
	};

	private static int fboId;
	private static int colorTexId;
	private static int depthRboId;
	private static @Nullable AtlasTexture registeredTexture;
	private static boolean capturing;
	private static boolean initialized;
	private static int nextFace;
	private static int lastCamFace = Integer.MIN_VALUE;
	private static @Nullable ResourceKey<Level> lastDimension;

	private SkyReflectionAtlas() {}

	public static boolean isCapturing() {
		return capturing;
	}

	/** Ensures the offscreen FBO and Minecraft TextureManager binding exist before Iris loads/binds custom textures. */
	public static void ensureTexture() {
		if (colorTexId == 0) {
			colorTexId = GL11C.glGenTextures();
			GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, colorTexId);
			GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_RGBA16F, WIDTH, HEIGHT, 0, GL11C.GL_RGBA, GL11C.GL_FLOAT, 0L);
			GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_LINEAR);
			GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_LINEAR);
			GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_S, GL12C.GL_CLAMP_TO_EDGE);
			GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);
			GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, 0);

			depthRboId = GL30C.glGenRenderbuffers();
			GL30C.glBindRenderbuffer(GL30C.GL_RENDERBUFFER, depthRboId);
			GL30C.glRenderbufferStorage(GL30C.GL_RENDERBUFFER, GL30C.GL_DEPTH_COMPONENT24, WIDTH, HEIGHT);
			GL30C.glBindRenderbuffer(GL30C.GL_RENDERBUFFER, 0);

			int prevFbo = GL11C.glGetInteger(GL30C.GL_FRAMEBUFFER_BINDING);
			fboId = GL30C.glGenFramebuffers();
			GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, fboId);
			GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, colorTexId, 0);
			GL30C.glFramebufferRenderbuffer(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL30C.GL_RENDERBUFFER, depthRboId);
			GL11C.glDrawBuffer(GL30C.GL_COLOR_ATTACHMENT0);
			GL11C.glClearColor(0.0F, 0.0F, 0.0F, 0.0F);
			GL11C.glClear(GL11C.GL_COLOR_BUFFER_BIT | GL11C.GL_DEPTH_BUFFER_BIT);
			GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, prevFbo);
			initialized = false;
		}
		if (registeredTexture == null) {
			registeredTexture = new AtlasTexture(colorTexId);
			Minecraft.getInstance().getTextureManager().register(TEXTURE, registeredTexture);
		}
	}

	/** Captures 1 face per frame (or all 6 on initial/face/dimension change) of Cubism's real 3D sky objects. */
	public static void capture(float spaceVis, float rainBrightness) {
		if (!SeamClient.IRIS || !dev.cubism.client.compat.iris.IrisLink.shaderPackActive() || !CubeSky.active()) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) {
			return;
		}
		ensureTexture();
		if (fboId == 0) {
			return;
		}

		ResourceKey<Level> dim = mc.level.dimension();
		SeamLayout layout = SeamClient.layout;
		int camFace = layout != null && !CubeSky.interplanetary()
			? layout.regionOfX(Mth.floor(mc.gameRenderer.getMainCamera().getPosition().x))
			: -1;
		boolean fullRefresh = !initialized || camFace != lastCamFace || !dim.equals(lastDimension);
		lastCamFace = camFace;
		lastDimension = dim;

		int prevDrawFbo = GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING);
		int prevReadFbo = GL11C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING);
		int[] prevViewport = new int[4];
		GL11C.glGetIntegerv(GL11C.GL_VIEWPORT, prevViewport);
		boolean prevScissor = GL11C.glIsEnabled(GL11C.GL_SCISSOR_TEST);
		int[] prevScissorBox = new int[4];
		GL11C.glGetIntegerv(GL11C.GL_SCISSOR_BOX, prevScissorBox);
		float[] prevClearColor = new float[4];
		GL11C.glGetFloatv(GL11C.GL_COLOR_CLEAR_VALUE, prevClearColor);

		capturing = true;
		try {
			GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, fboId);
			GL11C.glEnable(GL11C.GL_SCISSOR_TEST);
			int count = fullRefresh ? 6 : 1;
			for (int i = 0; i < count; i++) {
				int face = fullRefresh ? i : nextFace;
				if (!fullRefresh) {
					nextFace = (nextFace + 1) % 6;
				}
				int vx = (face % 3) * TILE;
				int vy = (face / 3) * TILE;
				GL11C.glViewport(vx, vy, TILE, TILE);
				GL11C.glScissor(vx, vy, TILE, TILE);
				RenderSystem.colorMask(true, true, true, true);
				RenderSystem.depthMask(true);
				GL11C.glClearColor(0.0F, 0.0F, 0.0F, 0.0F);
				GL11C.glClear(GL11C.GL_COLOR_BUFFER_BIT | GL11C.GL_DEPTH_BUFFER_BIT);

				Matrix4f view = FACE_VIEWS[face];
				if (CubeSky.interplanetary()) {
					CubeSky.renderPlanet(view, PROJ);
				} else {
					CubeSky.renderOtherPlanets(view, PROJ, spaceVis);
					CubeSky.renderAsteroidRing(view, PROJ, spaceVis);
					CubeSky.renderSun(view, PROJ, rainBrightness, 1.0F);
				}
			}
			initialized = true;
		} finally {
			capturing = false;
			GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
			GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, prevReadFbo);
			GL11C.glViewport(prevViewport[0], prevViewport[1], prevViewport[2], prevViewport[3]);
			GL11C.glScissor(prevScissorBox[0], prevScissorBox[1], prevScissorBox[2], prevScissorBox[3]);
			if (!prevScissor) {
				GL11C.glDisable(GL11C.GL_SCISSOR_TEST);
			}
			GL11C.glClearColor(prevClearColor[0], prevClearColor[1], prevClearColor[2], prevClearColor[3]);
			RenderSystem.colorMask(true, true, true, true);
			RenderSystem.depthMask(false);
			RenderSystem.disableBlend();
			RenderSystem.defaultBlendFunc();
			RenderSystem.enableCull();
		}
	}

	/** Invalidates cached faces on dimension/world exit while keeping the registered texture handle valid. */
	public static void close() {
		initialized = false;
		nextFace = 0;
		lastCamFace = Integer.MIN_VALUE;
		lastDimension = null;
	}

	private static final class AtlasTexture extends AbstractTexture {
		AtlasTexture(int glId) {
			this.id = glId;
		}

		@Override
		public void load(ResourceManager resourceManager) {}

		@Override
		public void close() {
			// Managed by SkyReflectionAtlas.
		}
	}
}
