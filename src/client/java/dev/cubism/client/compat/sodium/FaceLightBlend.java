package dev.cubism.client.compat.sodium;

import com.mojang.blaze3d.platform.GlStateManager;
import dev.cubism.client.SeamClient;
import dev.cubism.client.compat.iris.CubeShaderPatch;
import dev.cubism.client.render.FaceLightmaps;
import dev.cubism.cube.SeamLayout;
import net.caffeinemc.mods.sodium.client.gl.shader.uniform.GlUniformFloat4v;
import net.caffeinemc.mods.sodium.client.gl.shader.uniform.GlUniformInt;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.ChunkShaderTextureSlot;
import net.caffeinemc.mods.sodium.client.util.TextureUtil;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.lwjgl.opengl.GL13C;

/**
 * Binds the active face's lightmap and its four neighbor face lightmaps for Sodium's patched terrain shader
 * (see {@link TerrainShaderPatch}).
 */
public final class FaceLightBlend {
	private static final float WIDTH = 32.0F;
	private static final int FIRST_NEIGHBOR_UNIT = 4;
	private static final float[] FRAME_VALUES = new float[4];
	private static final float[] ZERO_FRAME = {0.0F, 0.0F, 0.0F, 0.0F};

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
