package dev.cubism.client.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import dev.cubism.client.SeamClient;
import dev.cubism.cube.SeamLayout;
import dev.cubism.time.CubeTime;
import dev.cubism.time.CubeTimeLevel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;

/**
 * Per-face lightmaps and cloud tinting in orbit using each face's local time at its center.
 */
public final class FaceLightmaps {
	private static final int FACES = SeamLayout.FACES.length;
	private static final DynamicTexture[] MAPS = new DynamicTexture[FACES];
	private static boolean ready;

	private FaceLightmaps() {}

	public static boolean ready() {
		return ready;
	}

	public static void close() {
		ready = false;
		for (int f = 0; f < FACES; f++) {
			if (MAPS[f] != null) {
				MAPS[f].close();
				MAPS[f] = null;
			}
		}
	}

	/** Updates the 6 per-face lightmaps right after the camera lightmap updates. */
	public static void update(Minecraft mc, GameRenderer renderer, ClientLevel level, float partialTicks, float blockLightRedFlicker) {
		SeamLayout layout = SeamClient.layout;
		float orbit = CubeSky.orbit();
		ready = false;
		if (layout == null || orbit <= 0.0F || level == null || mc.player == null) {
			return;
		}
		CubeTime.State time = ((CubeTimeLevel) level).cubism$cubeTime();
		if (time == null) {
			return;
		}

		float cameraSkyDarken = level.getSkyDarken(1.0F);
		boolean flash = level.getSkyFlashTime() > 0;
		float darknessScale = mc.options.darknessEffectScale().get().floatValue();
		MobEffectInstance darkness = mc.player.getEffect(MobEffects.DARKNESS);
		float darknessGamma = darkness != null ? darkness.getBlendFactor(mc.player, partialTicks) * darknessScale : 0.0F;
		float darknessFactor = calculateDarknessScale(mc.player, darknessGamma, partialTicks) * darknessScale;
		float waterVision = mc.player.getWaterVision();
		float nightVision = mc.player.hasEffect(MobEffects.NIGHT_VISION)
			? GameRenderer.getNightVisionScale(mc.player, partialTicks)
			: (waterVision > 0.0F && mc.player.hasEffect(MobEffects.CONDUIT_POWER) ? waterVision : 0.0F);
		float blockFlicker = blockLightRedFlicker + 1.5F;
		boolean forceBright = level.effects().forceBrightLightmap();
		float darkenWorld = renderer.getDarkenWorldAmount(partialTicks);
		float gamma = mc.options.gamma().get().floatValue();

		Vector3f skyColor = new Vector3f();
		Vector3f pixel = new Vector3f();
		Vector3f tmp = new Vector3f();
		for (int f = 0; f < FACES; f++) {
			if (MAPS[f] == null) {
				MAPS[f] = new DynamicTexture(16, 16, false);
				MAPS[f].bind();
				GlStateManager._texParameter(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_LINEAR);
				GlStateManager._texParameter(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_LINEAR);
				GlStateManager._texParameter(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_S, GL12C.GL_CLAMP_TO_EDGE);
				GlStateManager._texParameter(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);
			}
			int offset = CubeTime.offsetTicks(layout, layout.offsetX(f) + 0.5, layout.centerY + layout.radius, 0.5);
			long ticks = Math.floorMod(Math.round(CubeTime.planetTicks(level, level.getDayTime())) + offset, CubeTime.DAY_TICKS);
			float ownSkyDarken = time.sampleAt(ticks, () -> level.getSkyDarken(1.0F));
			float skyDarken = Mth.lerp(orbit, cameraSkyDarken, ownSkyDarken);
			float skyFactor = flash ? 1.0F : skyDarken * 0.95F + 0.05F;
			skyColor.set(skyDarken, skyDarken, 1.0F).lerp(new Vector3f(1.0F, 1.0F, 1.0F), 0.35F);

			NativeImage pixels = MAPS[f].getPixels();
			if (pixels == null) {
				continue;
			}
			for (int i = 0; i < 16; i++) {
				for (int j = 0; j < 16; j++) {
					float skyB = LightTexture.getBrightness(level.dimensionType(), i) * skyFactor;
					float blockB = LightTexture.getBrightness(level.dimensionType(), j) * blockFlicker;
					float g = blockB * ((blockB * 0.6F + 0.4F) * 0.6F + 0.4F);
					float b = blockB * (blockB * blockB * 0.6F + 0.4F);
					pixel.set(blockB, g, b);
					if (forceBright) {
						pixel.lerp(tmp.set(0.99F, 1.12F, 1.0F), 0.25F);
						clampColor(pixel);
					} else {
						tmp.set(skyColor).mul(skyB);
						pixel.add(tmp);
						pixel.lerp(tmp.set(0.75F, 0.75F, 0.75F), 0.04F);
						if (darkenWorld > 0.0F) {
							tmp.set(pixel).mul(0.7F, 0.6F, 0.6F);
							pixel.lerp(tmp, darkenWorld);
						}
					}

					level.effects().adjustLightmapColors(level, partialTicks, skyDarken, blockFlicker, skyB, j, i, pixel);

					if (nightVision > 0.0F) {
						float max = Math.max(pixel.x(), Math.max(pixel.y(), pixel.z()));
						if (max < 1.0F) {
							tmp.set(pixel).mul(1.0F / max);
							pixel.lerp(tmp, nightVision);
						}
					}
					if (!forceBright) {
						if (darknessFactor > 0.0F) {
							pixel.add(-darknessFactor, -darknessFactor, -darknessFactor);
						}
						clampColor(pixel);
					}
					tmp.set(notGamma(pixel.x), notGamma(pixel.y), notGamma(pixel.z));
					pixel.lerp(tmp, Math.max(0.0F, gamma - darknessGamma));
					pixel.lerp(tmp.set(0.75F, 0.75F, 0.75F), 0.04F);
					clampColor(pixel);
					pixel.mul(255.0F);
					int rCol = (int) pixel.x();
					int gCol = (int) pixel.y();
					int bCol = (int) pixel.z();
					pixels.setPixelRGBA(j, i, 0xFF000000 | bCol << 16 | gCol << 8 | rCol);
				}
			}
			MAPS[f].upload();
		}
		ready = true;
	}

	private static float calculateDarknessScale(LivingEntity entity, float gamma, float partialTicks) {
		float scale = 0.45F * gamma;
		return Math.max(0.0F, Mth.cos(((float) entity.tickCount - partialTicks) * (float) Math.PI * 0.025F) * scale);
	}

	private static void clampColor(Vector3f v) {
		v.set(Mth.clamp(v.x, 0.0F, 1.0F), Mth.clamp(v.y, 0.0F, 1.0F), Mth.clamp(v.z, 0.0F, 1.0F));
	}

	private static float notGamma(float v) {
		float inv = 1.0F - v;
		return 1.0F - inv * inv * inv * inv;
	}

	/** OpenGL texture ID for {@code face}, or {@code fallback} when face lightmaps are inactive. */
	public static int textureId(int face, int fallback) {
		if (!ready || face < 0 || face >= FACES || MAPS[face] == null) {
			return fallback;
		}
		return MAPS[face].getId();
	}

	/**
	 * The lightmap texture IDs of the faces across the +X, -X, +Z and -Z edges of {@code face} in its storage frame.
	 */
	public static int[] neighbors(int face, int fallback) {
		int[] ids = {fallback, fallback, fallback, fallback};
		SeamLayout layout = SeamClient.layout;
		if (!ready || layout == null || face < 0 || face >= FACES) {
			return ids;
		}
		int[] m = layout.rotation(face);
		int[][] sides = {{m[0], m[3], m[6]}, {-m[0], -m[3], -m[6]}, {m[2], m[5], m[8]}, {-m[2], -m[5], -m[8]}};
		for (int side = 0; side < 4; side++) {
			for (int other = 0; other < FACES; other++) {
				int[] n = layout.rotation(other);
				if (MAPS[other] != null && n[1] == sides[side][0] && n[4] == sides[side][1] && n[7] == sides[side][2]) {
					ids[side] = MAPS[other].getId();
				}
			}
		}
		return ids;
	}

	/** Returns the cloud color for {@code face}, blended from camera color to the face's local-time color as {@link CubeSky#orbit()} increases. */
	public static Vec3 cloudColor(ClientLevel level, SeamLayout layout, int face, Vec3 cameraColor, float partialTicks) {
		float orbit = CubeSky.orbit();
		if (orbit <= 0.0F || face < 0 || face >= FACES) {
			return cameraColor;
		}
		CubeTime.State time = ((CubeTimeLevel) level).cubism$cubeTime();
		if (time == null) {
			return cameraColor;
		}
		int offset = CubeTime.offsetTicks(layout, layout.offsetX(face) + 0.5, layout.centerY + layout.radius, 0.5);
		long ticks = Math.floorMod(Math.round(CubeTime.planetTicks(level, level.getDayTime())) + offset, CubeTime.DAY_TICKS);
		Vec3 own = time.sampleAt(ticks, () -> level.getCloudColor(partialTicks));
		return cameraColor.lerp(own, orbit);
	}
}
