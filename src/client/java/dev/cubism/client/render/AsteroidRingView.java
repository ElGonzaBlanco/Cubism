package dev.cubism.client.render;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.cubism.client.SeamClient;
import dev.cubism.space.AsteroidBeltLayout;
import dev.cubism.space.SolarSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import java.util.Random;

/**
 * Renders the Solar Main Asteroid Belt in the skybox using a 1D radial ring LUT (fine ringlets and Cassini-style
 * divisions) plus crisp Minecraft-style voxel proxy asteroids matching {@link AsteroidBeltLayout} 1:1 on the
 * shared inclined solar-system ecliptic plane.
 */
public final class AsteroidRingView {
	private static final float R_INNER = (float) AsteroidBeltLayout.R_INNER;
	private static final float R_OUTER = (float) AsteroidBeltLayout.R_OUTER;
	private static final int RING_SEGMENTS = 128;
	private static final int VOXEL_GRID = 7;
	private static final float VOXEL_SIZE = 3.8F;
	private static final int LUT_WIDTH = 512;
	private static final ResourceLocation RING_LUT_ID = ResourceLocation.fromNamespaceAndPath("cubism", "dynamic/asteroid_ring_lut");
	private static final ResourceLocation ROCK_TEX_ID = ResourceLocation.withDefaultNamespace("textures/block/deepslate.png");

	static @Nullable ShaderInstance ringShader;
	static @Nullable ShaderInstance rockShader;

	private static @Nullable VertexBuffer ringMesh;
	private static @Nullable VertexBuffer rockMesh;
	private static @Nullable DynamicTexture ringLut;
	private static long beltSeed;
	private static long builtBeltSeed = Long.MIN_VALUE;

	private AsteroidRingView() {}

	public static void setBeltSeed(long seed) {
		if (beltSeed != seed) {
			beltSeed = seed;
			if (rockMesh != null) {
				rockMesh.close();
				rockMesh = null;
			}
		}
	}

	public static void render(
		Matrix4f modelView, Matrix4f projection, Matrix4f frame, Vector3f sunDir, float dustAlpha, float rockAlpha
	) {
		if (dustAlpha <= 0.005F && rockAlpha <= 0.005F) {
			return;
		}
		if (ringShader != null && dustAlpha > 0.005F) {
			ensureRingLut();
			RenderSystem.setShaderTexture(0, RING_LUT_ID);
			drawPass(ringShader, ensureRingMesh(), modelView, projection, frame, sunDir, dustAlpha, false, false);
		}
		if (rockShader != null && rockAlpha > 0.005F) {
			RenderSystem.setShaderTexture(0, ROCK_TEX_ID);
			drawPass(rockShader, ensureRockMesh(), modelView, projection, frame, sunDir, rockAlpha, true, true);
		}
	}

	private static void drawPass(
		ShaderInstance shader, VertexBuffer vb, Matrix4f modelView, Matrix4f projection,
		Matrix4f frame, Vector3f sunDir, float alpha, boolean cull, boolean writeDepth
	) {
		if (vb.isInvalid()) {
			return;
		}
		if (cull) {
			RenderSystem.enableCull();
		} else {
			RenderSystem.disableCull();
		}
		RenderSystem.enableDepthTest();
		RenderSystem.enableBlend();
		RenderSystem.defaultBlendFunc();
		RenderSystem.depthMask(writeDepth);
		RenderSystem.setShaderColor(dev.cubism.client.ClientConfig.spaceRimLightStrength, 1.0F, 1.0F, alpha);
		RenderSystem.setTextureMatrix(frame);
		Uniform modelOffset = shader.getUniform("ModelOffset");
		if (modelOffset != null) {
			modelOffset.set(sunDir);
		}
		shader.setDefaultUniforms(VertexFormat.Mode.TRIANGLES, modelView, projection, Minecraft.getInstance().getWindow());
		shader.apply();
		if (SeamClient.IRIS) {
			dev.cubism.client.compat.iris.IrisLink.allowCustomSkyShader();
		}
		RenderSystem.depthMask(writeDepth);
		try {
			vb.bind();
			vb.draw();
		} finally {
			shader.clear();
			VertexBuffer.unbind();
			RenderSystem.resetTextureMatrix();
			RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
			RenderSystem.enableCull();
			RenderSystem.disableBlend();
		}
	}

	public static void close() {
		if (ringMesh != null) {
			ringMesh.close();
			ringMesh = null;
		}
		if (rockMesh != null) {
			rockMesh.close();
			rockMesh = null;
		}
		if (ringLut != null) {
			ringLut.close();
			ringLut = null;
		}
	}

	/** Radial optical density in [0..1] at normalized ring coordinate t in [0..1]. */
	private static float ringDensity(double t) {
		if (t <= 0.0 || t >= 1.0) {
			return 0.0F;
		}
		double edge = Math.pow(Math.sin(t * Math.PI), 0.75);
		// Fine concentric ringlets
		double ringlets = 0.55
			+ 0.22 * Math.sin(t * 95.0)
			+ 0.14 * Math.cos(t * 230.0 + 1.1)
			+ 0.09 * Math.sin(t * 410.0);
		// Two sharp Cassini-style orbital gaps
		double gap1 = 1.0 - smoothBand(t, 0.36, 0.42, 0.015);
		double gap2 = 1.0 - 0.85 * smoothBand(t, 0.72, 0.76, 0.012);
		double innerThin = 0.45 + 0.55 * smoothstep(0.05, 0.25, t);
		return (float) Math.max(0.0, Math.min(1.0, edge * ringlets * gap1 * gap2 * innerThin));
	}

	private static double smoothBand(double t, double a, double b, double feather) {
		return smoothstep(a - feather, a + feather, t) * (1.0 - smoothstep(b - feather, b + feather, t));
	}

	private static double smoothstep(double e0, double e1, double x) {
		double t = Math.max(0.0, Math.min(1.0, (x - e0) / (e1 - e0)));
		return t * t * (3.0 - 2.0 * t);
	}

	private static void ensureRingLut() {
		if (ringLut != null) {
			return;
		}
		DynamicTexture tex = new DynamicTexture(LUT_WIDTH, 1, false);
		NativeImage img = tex.getPixels();
		Random rng = new Random(0xA57E201DL);
		for (int x = 0; x < LUT_WIDTH; x++) {
			double t = (x + 0.5) / LUT_WIDTH;
			float alpha = ringDensity(t) * (0.85F + 0.15F * rng.nextFloat());
			// Warm silicate/stone + icy-cyan outer tint
			float icy = (float) smoothstep(0.42, 0.88, t);
			float r = (0.76F - 0.16F * icy) * (0.90F + 0.10F * rng.nextFloat());
			float g = (0.72F + 0.06F * icy) * (0.90F + 0.10F * rng.nextFloat());
			float b = (0.68F + 0.24F * icy) * (0.90F + 0.10F * rng.nextFloat());
			int ir = Math.max(0, Math.min(255, (int) (r * 255.0F)));
			int ig = Math.max(0, Math.min(255, (int) (g * 255.0F)));
			int ib = Math.max(0, Math.min(255, (int) (b * 255.0F)));
			int ia = Math.max(0, Math.min(255, (int) (alpha * 255.0F)));
			// NativeImage.setPixelRGBA takes ABGR on little-endian
			img.setPixelRGBA(x, 0, (ia << 24) | (ib << 16) | (ig << 8) | ir);
		}
		tex.setFilter(true, true);
		tex.upload();
		Minecraft.getInstance().getTextureManager().register(RING_LUT_ID, tex);
		ringLut = tex;
	}

	private static VertexBuffer ensureRingMesh() {
		if (ringMesh != null && !ringMesh.isInvalid()) {
			return ringMesh;
		}
		int vertexCount = RING_SEGMENTS * 6;
		try (ByteBufferBuilder bytes = new ByteBufferBuilder(vertexCount * DefaultVertexFormat.POSITION.getVertexSize())) {
			BufferBuilder builder = new BufferBuilder(bytes, VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION);
			for (int i = 0; i < RING_SEGMENTS; i++) {
				double a0 = (Math.PI * 2.0 * i) / RING_SEGMENTS;
				double a1 = (Math.PI * 2.0 * (i + 1)) / RING_SEGMENTS;
				float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
				float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);

				Vec3 i0 = SolarSystem.eclipticToSpace(R_INNER * c0, 0.0, R_INNER * s0);
				Vec3 o0 = SolarSystem.eclipticToSpace(R_OUTER * c0, 0.0, R_OUTER * s0);
				Vec3 i1 = SolarSystem.eclipticToSpace(R_INNER * c1, 0.0, R_INNER * s1);
				Vec3 o1 = SolarSystem.eclipticToSpace(R_OUTER * c1, 0.0, R_OUTER * s1);

				builder.addVertex((float) i0.x, (float) i0.y, (float) i0.z);
				builder.addVertex((float) o0.x, (float) o0.y, (float) o0.z);
				builder.addVertex((float) o1.x, (float) o1.y, (float) o1.z);

				builder.addVertex((float) i0.x, (float) i0.y, (float) i0.z);
				builder.addVertex((float) o1.x, (float) o1.y, (float) o1.z);
				builder.addVertex((float) i1.x, (float) i1.y, (float) i1.z);
			}
			try (MeshData mesh = builder.buildOrThrow()) {
				VertexBuffer vb = new VertexBuffer(VertexBuffer.Usage.STATIC);
				vb.bind();
				vb.upload(mesh);
				VertexBuffer.unbind();
				ringMesh = vb;
				return vb;
			}
		}
	}

	private static VertexBuffer ensureRockMesh() {
		if (rockMesh != null && !rockMesh.isInvalid() && builtBeltSeed == beltSeed) {
			return rockMesh;
		}
		if (rockMesh != null) {
			rockMesh.close();
			rockMesh = null;
		}
		builtBeltSeed = beltSeed;

		java.util.List<AsteroidBeltLayout.AsteroidCell> cells = new java.util.ArrayList<>(4600);
		int maxG = AsteroidBeltLayout.GRID_MAX_XZ;
		double minR = AsteroidBeltLayout.R_INNER - AsteroidBeltLayout.CELL_SIZE;
		double maxR = AsteroidBeltLayout.R_OUTER + AsteroidBeltLayout.CELL_SIZE;
		double minRSq = minR * minR;
		double maxRSq = maxR * maxR;
		for (int gx = -maxG; gx <= maxG; gx++) {
			double cx = (gx + 0.5) * AsteroidBeltLayout.CELL_SIZE;
			double cxSq = cx * cx;
			for (int gz = -maxG; gz <= maxG; gz++) {
				double cz = (gz + 0.5) * AsteroidBeltLayout.CELL_SIZE;
				double rSq = cxSq + cz * cz;
				if (rSq < minRSq || rSq > maxRSq) {
					continue;
				}
				for (int gy = -1; gy <= 1; gy++) {
					AsteroidBeltLayout.AsteroidCell cell = AsteroidBeltLayout.sampleCell(beltSeed, gx, gy, gz);
					if (cell != null) {
						cells.add(cell);
					}
				}
			}
		}

		// Upper-bound estimate: ~120 exposed faces per 7x7x7 voxel asteroid * 6 verts
		int maxVerts = Math.max(1, cells.size()) * 120 * 6;
		try (ByteBufferBuilder bytes = new ByteBufferBuilder(maxVerts * DefaultVertexFormat.POSITION_TEX_COLOR.getVertexSize())) {
			BufferBuilder builder = new BufferBuilder(bytes, VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_TEX_COLOR);
			boolean[][][] grid = new boolean[VOXEL_GRID][VOXEL_GRID][VOXEL_GRID];
			int halfGrid = VOXEL_GRID / 2;

			for (AsteroidBeltLayout.AsteroidCell cell : cells) {
				float cx = (float) cell.ax();
				float cy = (float) cell.ay();
				float cz = (float) cell.az();

				for (int x = 0; x < VOXEL_GRID; x++) {
					double ox = (x - halfGrid) * VOXEL_SIZE;
					for (int y = 0; y < VOXEL_GRID; y++) {
						double oy = (y - halfGrid) * VOXEL_SIZE;
						for (int z = 0; z < VOXEL_GRID; z++) {
							double oz = (z - halfGrid) * VOXEL_SIZE;
							grid[x][y][z] = AsteroidBeltLayout.isInside(cell, cell.ax() + ox, cell.ay() + oy, cell.az() + oz);
						}
					}
				}

				for (int x = 0; x < VOXEL_GRID; x++) {
					for (int y = 0; y < VOXEL_GRID; y++) {
						for (int z = 0; z < VOXEL_GRID; z++) {
							if (!grid[x][y][z]) {
								continue;
							}
							float vx = cx + (x - halfGrid) * VOXEL_SIZE;
							float vy = cy + (y - halfGrid) * VOXEL_SIZE;
							float vz = cz + (z - halfGrid) * VOXEL_SIZE;
							float blockTint = 0.85F + ((x * 7 + y * 13 + z * 5) & 3) * 0.05F;
							if (x + 1 >= VOXEL_GRID || !grid[x + 1][y][z]) addVoxelFace(builder, vx, vy, vz, 0, 1, blockTint);
							if (x - 1 < 0 || !grid[x - 1][y][z]) addVoxelFace(builder, vx, vy, vz, 0, -1, blockTint);
							if (y + 1 >= VOXEL_GRID || !grid[x][y + 1][z]) addVoxelFace(builder, vx, vy, vz, 1, 1, blockTint);
							if (y - 1 < 0 || !grid[x][y - 1][z]) addVoxelFace(builder, vx, vy, vz, 1, -1, blockTint);
							if (z + 1 >= VOXEL_GRID || !grid[x][y][z + 1]) addVoxelFace(builder, vx, vy, vz, 2, 1, blockTint);
							if (z - 1 < 0 || !grid[x][y][z - 1]) addVoxelFace(builder, vx, vy, vz, 2, -1, blockTint);
						}
					}
				}
			}
			try (MeshData mesh = builder.buildOrThrow()) {
				VertexBuffer vb = new VertexBuffer(VertexBuffer.Usage.STATIC);
				vb.bind();
				vb.upload(mesh);
				VertexBuffer.unbind();
				rockMesh = vb;
				return vb;
			}
		}
	}

	private static void addVoxelFace(BufferBuilder builder, float cx, float cy, float cz, int axis, int sign, float tint) {
		float half = VOXEL_SIZE * 0.5F;
		int a1 = (axis + 1) % 3;
		int a2 = (axis + 2) % 3;
		float[][] quad = new float[4][3];
		float[] uvs = {0.0F, 0.0F, 1.0F, 0.0F, 1.0F, 1.0F, 0.0F, 1.0F};
		for (int c = 0; c < 4; c++) {
			float u = (c == 1 || c == 2) ? half : -half;
			float v = c >= 2 ? half : -half;
			quad[c][axis] = sign * half;
			quad[c][a1] = u;
			quad[c][a2] = v;
		}
		float nr = axis == 0 ? (sign > 0 ? 1.0F : 0.0F) : 0.5F;
		float ng = axis == 1 ? (sign > 0 ? 1.0F : 0.0F) : 0.5F;
		float nb = axis == 2 ? (sign > 0 ? 1.0F : 0.0F) : 0.5F;
		int[] indices = sign > 0 ? new int[] {0, 1, 2, 0, 2, 3} : new int[] {0, 2, 1, 0, 3, 2};
		for (int idx : indices) {
			builder.addVertex(cx + quad[idx][0], cy + quad[idx][1], cz + quad[idx][2])
				.setUv(uvs[idx * 2], uvs[idx * 2 + 1])
				.setColor(nr, ng, nb, tint);
		}
	}
}
