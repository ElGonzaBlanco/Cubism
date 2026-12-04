package dev.cubism.client.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamInteraction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/**
 * Rain and snow of the cube: neighbor faces near the camera add their own columns, and columns over a rounded edge
 * lean along the surface normal so rain/snow meets seamlessly at 45 degrees along diagonals.
 */
public final class CubeWeather {
	private static final double EDGE = 32.0;
	private static final double CENTER = 0.5;
	private static final ResourceLocation RAIN_LOCATION = ResourceLocation.withDefaultNamespace("textures/environment/rain.png");
	private static final ResourceLocation SNOW_LOCATION = ResourceLocation.withDefaultNamespace("textures/environment/snow.png");
	private static final Tesselator SNOW_TESSELATOR = new Tesselator(65536);

	private CubeWeather() {}

	public static void render(
		ClientLevel level, SeamLayout layout, LightTexture lightTexture, float partialTick,
		double camX, double camY, double camZ, int ticks, boolean fancy
	) {
		float rainLevel = level.getRainLevel(partialTick);
		if (rainLevel <= 0.0F) {
			return;
		}
		lightTexture.turnOnLightLayer();
		RenderSystem.disableCull();
		RenderSystem.enableBlend();
		RenderSystem.enableDepthTest();
		RenderSystem.depthMask(Minecraft.useShaderTransparency());
		RenderSystem.setShader(GameRenderer::getParticleShader);

		Tesselator tesselator = Tesselator.getInstance();
		int radius = fancy ? 10 : 5;
		float radiusSq = radius * radius;
		Vec3 cameraPos = new Vec3(camX, camY, camZ);
		int cameraFace = layout.regionOfX(Mth.floor(camX));
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		RandomSource random = RandomSource.create();
		double[] lean = new double[2];
		BufferBuilder rainBuilder = null;
		BufferBuilder snowBuilder = null;

		for (int face = 0; face < SeamLayout.FACES.length; face++) {
			int[] toCamera = layout.motion(face, cameraFace);
			if (face != cameraFace && toCamera[4] == -1) {
				continue;
			}
			Vec3 camera = face == cameraFace ? cameraPos : SeamInteraction.move(layout.motion(cameraFace, face), cameraPos);
			if (face != cameraFace && !reaches(layout, face, camera, radius)) {
				continue;
			}
			int cx = Mth.floor(camera.x);
			int cy = Mth.floor(camera.y);
			int cz = Mth.floor(camera.z);
			for (int z = cz - radius; z <= cz + radius; z++) {
				for (int x = cx - radius; x <= cx + radius; x++) {
					if (!open(level, layout, face, x + 0.5, cy, z + 0.5, false)) {
						continue;
					}
					int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
					pos.set(x, Math.max(cy, surfaceY), z);
					Biome.Precipitation precipitation = level.getBiome(pos).value().getPrecipitationAt(pos);
					if (precipitation == Biome.Precipitation.NONE) {
						continue;
					}
					boolean rain = precipitation == Biome.Precipitation.RAIN;
					lean(layout, face, x, z, cy, lean);
					int top = cy + radius;
					int bottom;
					if (lean[0] == 0.0 && lean[1] == 0.0) {
						bottom = Math.max(cy - radius, surfaceY);
					} else {
						if (!open(level, layout, face, x + 0.5 + lean[0] * radius, top, z + 0.5 + lean[1] * radius, true)) {
							continue;
						}
						bottom = top;
						while (bottom > cy - radius) {
							int shift = bottom - 1 - cy;
							if (!open(level, layout, face, x + 0.5 + lean[0] * shift, bottom - 1, z + 0.5 + lean[1] * shift, true)) {
								break;
							}
							bottom--;
						}
					}
					if (bottom >= top) {
						continue;
					}
					BufferBuilder builder;
					if (rain) {
						if (rainBuilder == null) {
							rainBuilder = tesselator.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.PARTICLE);
						}
						builder = rainBuilder;
					} else {
						if (snowBuilder == null) {
							snowBuilder = SNOW_TESSELATOR.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.PARTICLE);
						}
						builder = snowBuilder;
					}
					double relativeX = x + 0.5 - camera.x;
					double relativeZ = z + 0.5 - camera.z;
					float distanceSq = (float) (relativeX * relativeX + relativeZ * relativeZ);
					double length = Math.sqrt(distanceSq);
					double halfX = length > 1.0E-4 ? -relativeZ / length * 0.5 : 0.5;
					double halfZ = length > 1.0E-4 ? relativeX / length * 0.5 : 0.0;
					random.setSeed((long) x * x * 3121 + x * 45238971L ^ (long) z * z * 418711 + z * 13761L);
					float alpha = ((1.0F - distanceSq / radiusSq) * 0.5F + 0.5F) * rainLevel;
					int sampleY = Mth.clamp(cy, bottom, top);
					double sampleShift = sampleY - cy;
					pos.set(Mth.floor(x + 0.5 + lean[0] * sampleShift), sampleY, Mth.floor(z + 0.5 + lean[1] * sampleShift));
					int light = LevelRenderer.getLightColor(level, pos);
					float u0;
					float u1;
					float v0;
					float v1;
					if (rain) {
						int k = ticks + x * x * 3121 + x * 45238971 + z * z * 418711 + z * 13761 & 31;
						float vOff = -((float) k + partialTick) / 32.0F * (3.0F + random.nextFloat());
						u0 = 0.0F;
						u1 = 1.0F;
						v0 = bottom * 0.25F + vOff;
						v1 = top * 0.25F + vOff;
					} else {
						float time = (float) ticks + partialTick;
						float f = -((float) (ticks & 511) + partialTick) / 512.0F;
						float uOff = (float) (random.nextDouble() + (double) time * 0.01 * (double) ((float) random.nextGaussian()));
						float vOff = (float) (random.nextDouble() + (double) (time * (float) random.nextGaussian()) * 0.001) + f;
						u0 = uOff;
						u1 = uOff + 1.0F;
						v0 = bottom * 0.25F + vOff;
						v1 = top * 0.25F + vOff;
						int blockLight = light & 0xFFFF;
						int skyLight = (light >> 16) & 0xFFFF;
						light = ((skyLight * 3 + 240) / 4) << 16 | ((blockLight * 3 + 240) / 4);
					}
					double topShift = top - cy;
					double bottomShift = bottom - cy;
					double y0 = bottom - camera.y;
					double y1 = top - camera.y;
					vertex(builder, toCamera, relativeX - halfX + lean[0] * topShift, y1, relativeZ - halfZ + lean[1] * topShift, u0, v0, alpha, light);
					vertex(builder, toCamera, relativeX + halfX + lean[0] * topShift, y1, relativeZ + halfZ + lean[1] * topShift, u1, v0, alpha, light);
					vertex(builder, toCamera, relativeX + halfX + lean[0] * bottomShift, y0, relativeZ + halfZ + lean[1] * bottomShift, u1, v1, alpha, light);
					vertex(builder, toCamera, relativeX - halfX + lean[0] * bottomShift, y0, relativeZ - halfZ + lean[1] * bottomShift, u0, v1, alpha, light);
				}
			}
		}

		drawPass(rainBuilder, RAIN_LOCATION);
		drawPass(snowBuilder, SNOW_LOCATION);

		RenderSystem.depthMask(true);
		RenderSystem.enableCull();
		RenderSystem.disableBlend();
		lightTexture.turnOffLightLayer();
	}

	private static void drawPass(BufferBuilder builder, ResourceLocation texture) {
		if (builder == null) {
			return;
		}
		MeshData mesh = builder.build();
		if (mesh != null) {
			RenderSystem.setShaderTexture(0, texture);
			BufferUploader.drawWithShader(mesh);
		}
	}

	private static boolean reaches(SeamLayout layout, int face, Vec3 cameraInFace, int radius) {
		double x = cameraInFace.x - layout.offsetX(face) - CENTER;
		double y = cameraInFace.y - layout.centerY - CENTER;
		double z = cameraInFace.z - CENTER;
		return Math.max(Math.abs(x), Math.abs(z)) - y < 1.5 * radius + 2.0;
	}

	private static boolean open(ClientLevel level, SeamLayout layout, int face, double x, int y, double z, boolean ground) {
		double localX = x - layout.offsetX(face) - CENTER;
		double localZ = z - CENTER;
		if (Math.max(Math.abs(localX), Math.abs(localZ)) > y - layout.centerY) {
			return false;
		}
		return !ground || level.getHeight(Heightmap.Types.MOTION_BLOCKING, Mth.floor(x), Mth.floor(z)) <= y;
	}

	private static void lean(SeamLayout layout, int face, int x, int z, int y, double[] out) {
		double inner = layout.radius - EDGE;
		double localX = x - layout.offsetX(face);
		double localY = y - layout.centerY;
		double qx = localX - Mth.clamp(localX, -inner, inner);
		double qy = localY - Mth.clamp(localY, -inner, inner);
		double qz = z - Mth.clamp(z, -inner, inner);
		if (qy > 0.0) {
			out[0] = qx / qy;
			out[1] = qz / qy;
		} else {
			out[0] = 0.0;
			out[1] = 0.0;
		}
	}

	private static void vertex(VertexConsumer builder, int[] m, double x, double y, double z, float u, float v, float alpha, int light) {
		builder.addVertex(
			(float) (m[0] * x + m[1] * y + m[2] * z),
			(float) (m[3] * x + m[4] * y + m[5] * z),
			(float) (m[6] * x + m[7] * y + m[8] * z)
		).setUv(u, v).setColor(1.0F, 1.0F, 1.0F, alpha).setLight(light);
	}
}
