package dev.cubism.client.compat.sodium;

import com.mojang.blaze3d.platform.GlStateManager;
import dev.cubism.client.SeamClient;
import dev.cubism.client.compat.iris.CubeShaderPatch;
import dev.cubism.client.render.CubeSky;
import dev.cubism.client.render.FaceLightmaps;
import dev.cubism.cube.SeamLayout;
import net.caffeinemc.mods.sodium.client.gl.shader.uniform.GlUniformFloat3v;
import net.caffeinemc.mods.sodium.client.gl.shader.uniform.GlUniformFloat4v;
import net.caffeinemc.mods.sodium.client.gl.shader.uniform.GlUniformInt;
import net.caffeinemc.mods.sodium.client.gl.shader.uniform.GlUniformMatrix4f;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.ChunkShaderTextureSlot;
import net.caffeinemc.mods.sodium.client.util.TextureUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;
import org.lwjgl.opengl.GL13C;

/**
 * Binds the active face's lightmap and its four neighbor face lightmaps, plus {@code cubism:space} sunlight
 * uniforms for Sodium's patched terrain shader (see {@link TerrainShaderPatch}).
 */
public final class FaceLightBlend {
	private static final float WIDTH = 32.0F;
	private static final int FIRST_NEIGHBOR_UNIT = 4;
	private static final float[] FRAME_VALUES = new float[4];
	private static final float[] ZERO_FRAME = {0.0F, 0.0F, 0.0F, 0.0F};
	private static final float[] SPACE_SUN_VALUES = new float[4];
	private static final float[] ZERO_SPACE_SUN = {0.0F, 1.0F, 0.0F, 0.0F};
	private static final float[] SPACE_CAM_VALUES = new float[4];
	private static final float[] PLANET_CENTER_VALUES = new float[3];
	private static final Matrix4f INV_VIEW = new Matrix4f();

	private FaceLightBlend() {}

	public static void bind(
		@Nullable GlUniformInt[] neighborUniforms,
		@Nullable GlUniformFloat4v frameUniform,
		@Nullable GlUniformInt mainLightUniform
	) {
		int fallback = TextureUtil.getLightTextureId();
		SeamLayout layout = SeamClient.layout;
		int face = SeamFaces.currentFace();
		boolean on = layout != null
			&& FaceLightmaps.ready()
			&& face >= 0
			&& face < SeamLayout.FACES.length
			&& !(SeamClient.IRIS && CubeShaderPatch.packInUse());

		boolean changedTexUnit = false;
		if (on && mainLightUniform != null) {
			int faceTex = FaceLightmaps.textureId(face, fallback);
			if (faceTex != fallback) {
				GlStateManager._activeTexture(GL13C.GL_TEXTURE0 + ChunkShaderTextureSlot.LIGHT.ordinal());
				GlStateManager._bindTexture(faceTex);
				changedTexUnit = true;
			}
		}

		if (neighborUniforms != null) {
			int[] others = on ? FaceLightmaps.neighbors(face, fallback) : null;
			for (int side = 0; side < 4; side++) {
				if (neighborUniforms[side] != null) {
					int unit = FIRST_NEIGHBOR_UNIT + side;
					GlStateManager._activeTexture(GL13C.GL_TEXTURE0 + unit);
					GlStateManager._bindTexture(others != null ? others[side] : fallback);
					neighborUniforms[side].setInt(unit);
					changedTexUnit = true;
				}
			}
		}

		if (changedTexUnit) {
			GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
		}

		if (frameUniform != null) {
			if (on) {
				Vec3 cam = SeamFaces.cameraPos(face);
				FRAME_VALUES[0] = (float) (cam.x - layout.offsetX(face));
				FRAME_VALUES[1] = (float) (cam.y - layout.centerY);
				FRAME_VALUES[2] = (float) cam.z;
				FRAME_VALUES[3] = WIDTH;
				frameUniform.set(FRAME_VALUES);
			} else {
				frameUniform.set(ZERO_FRAME);
			}
		}
	}

	/** Binds unified sunlight and Overworld-cube shadow uniforms for {@code cubism:space} when Iris is inactive. */
	public static void bindSpace(
		@Nullable GlUniformFloat4v spaceSunUniform,
		@Nullable GlUniformFloat4v spaceCamUniform,
		@Nullable GlUniformFloat3v planetCenterUniform,
		@Nullable GlUniformMatrix4f invViewUniform
	) {
		boolean spaceOn = CubeSky.interplanetary() && !(SeamClient.IRIS && CubeShaderPatch.packInUse());
		if (spaceSunUniform != null) {
			if (spaceOn) {
				Vector3fc sun = CubeSky.sun();
				SPACE_SUN_VALUES[0] = sun.x();
				SPACE_SUN_VALUES[1] = sun.y();
				SPACE_SUN_VALUES[2] = sun.z();
				SPACE_SUN_VALUES[3] = 1.0F;
				spaceSunUniform.set(SPACE_SUN_VALUES);
			} else {
				spaceSunUniform.set(ZERO_SPACE_SUN);
			}
		}
		if (!spaceOn) {
			return;
		}
		if (spaceCamUniform != null) {
			Vector3fc cam = CubeSky.interplanetaryCam();
			SPACE_CAM_VALUES[0] = cam.x();
			SPACE_CAM_VALUES[1] = cam.y();
			SPACE_CAM_VALUES[2] = cam.z();
			SPACE_CAM_VALUES[3] = CubeSky.closestPlanetRadius();
			spaceCamUniform.set(SPACE_CAM_VALUES);
		}
		if (planetCenterUniform != null) {
			Vector3f center = CubeSky.closestPlanetCenter();
			PLANET_CENTER_VALUES[0] = center.x;
			PLANET_CENTER_VALUES[1] = center.y;
			PLANET_CENTER_VALUES[2] = center.z;
			planetCenterUniform.set(PLANET_CENTER_VALUES);
		}
		if (invViewUniform != null) {
			INV_VIEW.rotation(Minecraft.getInstance().gameRenderer.getMainCamera().rotation());
			invViewUniform.set(INV_VIEW);
		}
	}

	/** Restores the default lightmap texture on unit 2 and active texture unit 0 after folded faces draw. */
	public static void restoreLightTexture() {
		if (!FaceLightmaps.ready()) {
			return;
		}
		GlStateManager._activeTexture(GL13C.GL_TEXTURE0 + ChunkShaderTextureSlot.LIGHT.ordinal());
		GlStateManager._bindTexture(TextureUtil.getLightTextureId());
		GlStateManager._activeTexture(GL13C.GL_TEXTURE0);
	}
}
