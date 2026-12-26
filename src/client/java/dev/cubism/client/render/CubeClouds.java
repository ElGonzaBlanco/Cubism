package dev.cubism.client.render;

import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.cubism.client.SeamClient;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.space.PlanetRegistry;
import java.util.Arrays;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

/**
 * Dual-layer wrapping cube cloud decks (lower cumulus + high-altitude cirrus) that fold seamlessly over all 6
 * cube faces, stopping cleanly at each face's wedge diagonal.
 */
public final class CubeClouds {
	private static final int SIZE = 64;
	private static final double CENTER = 0.5;
	private static final float UPPER_ALT_OFFSET = 42.0F;

	static @Nullable ShaderInstance shader;

	private static final class CloudLayer {
		final int cellSize;
		final float thickness;
		final double speed;
		final double coverage;
		final long seed;
		final float opacity;
		final float brightnessBoost;
		final @Nullable VertexBuffer[] buffers = new VertexBuffer[SeamLayout.FACES.length];
		final long[] keys = new long[SeamLayout.FACES.length];
		boolean @Nullable [][] pattern;
		int firstRow;

		CloudLayer(int cellSize, float thickness, double speed, double coverage, long seed, float opacity, float brightnessBoost) {
			this.cellSize = cellSize;
			this.thickness = thickness;
			this.speed = speed;
			this.coverage = coverage;
			this.seed = seed;
			this.opacity = opacity;
			this.brightnessBoost = brightnessBoost;
			Arrays.fill(this.keys, Long.MIN_VALUE);
		}

		void close() {
			for (int face = 0; face < this.buffers.length; face++) {
				if (this.buffers[face] != null) {
					this.buffers[face].close();
					this.buffers[face] = null;
				}
			}
			Arrays.fill(this.keys, Long.MIN_VALUE);
		}
	}

	private static final CloudLayer LOWER = new CloudLayer(12, 4.0F, 0.030, 0.27, 0x636C6F7564L, 0.80F, 1.00F);
	private static final CloudLayer UPPER = new CloudLayer(16, 1.8F, 0.048, 0.20, 0x736B79636972L, 0.44F, 1.08F);
	private static @Nullable CloudStatus builtStatus;

	private CubeClouds() {}

	public static boolean render(
		ClientLevel level, PoseStack poseStack, Matrix4f projectionMatrix, float partialTicks,
		double camX, double camY, double camZ, Vec3 cloudColor, CloudStatus status, float bottomY, long gameTime
	) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null || shader == null || status == CloudStatus.OFF) {
			return false;
		}
		if (builtStatus != status) {
			builtStatus = status;
			Arrays.fill(LOWER.keys, Long.MIN_VALUE);
			Arrays.fill(UPPER.keys, Long.MIN_VALUE);
		}
		PlanetRegistry.PlanetEntry planetEntry = PlanetRegistry.byDimension(level.dimension(), true);
		int layers = planetEntry != null ? (planetEntry.hasClouds() ? planetEntry.cloudLayers() : 0) : 2;
		if (layers <= 0) {
			return false;
		}
		float tintR = 1.0F;
		float tintG = 1.0F;
		float tintB = 1.0F;
		if (planetEntry != null && planetEntry.gasGiant()) {
			int atmo = planetEntry.atmosphereColor();
			tintR = ((atmo >> 16) & 0xFF) / 255.0F;
			tintG = ((atmo >> 8) & 0xFF) / 255.0F;
			tintB = (atmo & 0xFF) / 255.0F;
		} else if (planetEntry != null && planetEntry.hazard() == PlanetRegistry.PlanetHazard.COLD) {
			tintR = 0.88F;
			tintG = 0.97F;
			tintB = 1.00F;
		}

		boolean rendered = renderLayer(
			LOWER, level, layout, poseStack, projectionMatrix, partialTicks,
			camX, camY, camZ, cloudColor, status, bottomY, gameTime, tintR, tintG, tintB
		);
		if (layers >= 2) {
			rendered |= renderLayer(
				UPPER, level, layout, poseStack, projectionMatrix, partialTicks,
				camX, camY, camZ, cloudColor, status, bottomY + UPPER_ALT_OFFSET, gameTime,
				Math.min(1.0F, tintR * 1.04F), Math.min(1.0F, tintG * 1.04F), Math.min(1.0F, tintB * 1.06F)
			);
		}
		return rendered;
	}

	private static boolean renderLayer(
		CloudLayer layer, ClientLevel level, SeamLayout layout, PoseStack poseStack, Matrix4f projectionMatrix,
		float partialTicks, double camX, double camY, double camZ, Vec3 cloudColor, CloudStatus status,
		float bottomY, long gameTime, float tintR, float tintG, float tintB
	) {
		double height = Math.round((bottomY - layout.centerY - CENTER) / 1.5) * 1.5;
		if (height < 1.5) {
			return false;
		}
		int cellSize = layer.cellSize;
		int loopCells = (int) Math.round(8.0 * height / cellSize);
		if (loopCells <= 0) {
			return false;
		}
		int rows = 2 * Mth.ceil(3.0 * height / cellSize) + 2;
		boolean[][] cells = layer.pattern;
		if (cells == null || cells.length != rows || cells[0].length != loopCells) {
			cells = buildPattern(rows, loopCells, layer.coverage, layer.seed);
			layer.pattern = cells;
			layer.firstRow = -rows / 2;
			Arrays.fill(layer.keys, Long.MIN_VALUE);
		}

		float fadeEnd = (float) (2.0 * height);
		long loopTicks = Math.max(1L, Math.round(8.0 * height / layer.speed));
		double drift = (Math.floorMod(gameTime, loopTicks) + partialTicks) * layer.speed;
		float layerY = (float) (layout.centerY + CENTER + height);
		int cameraFace = layout.regionOfX(Mth.floor(camX));
		Vec3 cameraPos = new Vec3(camX, camY, camZ);

		boolean fancy = status == CloudStatus.FANCY;
		float prevFogEnd = RenderSystem.getShaderFogEnd();
		RenderSystem.enableBlend();
		RenderSystem.defaultBlendFunc();
		RenderSystem.enableDepthTest();
		RenderSystem.depthMask(fancy && layer == LOWER);
		RenderSystem.disableCull();
		RenderSystem.setShaderFogEnd(fadeEnd);

		Matrix4f baseModelView = poseStack.last().pose();
		for (int face = 0; face < layer.buffers.length; face++) {
			int[] toCamera = layout.motion(face, cameraFace);
			if (toCamera[4] == -1 && cameraFace != SeamLayout.SPACE) {
				continue;
			}
			Vec3 faceColor = FaceLightmaps.cloudColor(level, layout, face, cloudColor, partialTicks);
			float r = Math.min(1.0F, (float) faceColor.x * tintR * layer.brightnessBoost);
			float g = Math.min(1.0F, (float) faceColor.y * tintG * layer.brightnessBoost);
			float b = Math.min(1.0F, (float) faceColor.z * tintB * layer.brightnessBoost);
			RenderSystem.setShaderColor(r, g, b, layer.opacity);
			Vec3 camera = SeamInteraction.move(layout.motion(cameraFace, face), cameraPos);
			double localX = camera.x - layout.offsetX(face);
			double localZ = camera.z;
			int[] m = layout.rotation(face);
			double[] origin = patternAt(m, height, 0.0, 0.0);
			double[] alongX = patternAt(m, height, 1.0, 0.0);
			double[] alongZ = patternAt(m, height, 0.0, 1.0);
			double shiftX = gridShift(origin, alongX, drift);
			double shiftZ = gridShift(origin, alongZ, drift);
			int firstX = Mth.floor((-height - cellSize - shiftX) / cellSize);
			int firstZ = Mth.floor((-height - cellSize - shiftZ) / cellSize);
			long key = ((long) firstX << 32) ^ (firstZ & 0xFFFFFFFFL);
			if (layer.keys[face] != key || layer.buffers[face] == null || layer.buffers[face].isInvalid()) {
				layer.keys[face] = key;
				rebuildFace(layer, face, m, height, drift, shiftX, shiftZ, firstX, firstZ, cells, fancy);
			}
			VertexBuffer vb = layer.buffers[face];
			if (vb == null || vb.isInvalid()) {
				continue;
			}
			Matrix4f rotation = new Matrix4f(
				toCamera[0], toCamera[3], toCamera[6], 0,
				toCamera[1], toCamera[4], toCamera[7], 0,
				toCamera[2], toCamera[5], toCamera[8], 0,
				0, 0, 0, 1
			);
			Matrix4f mv = new Matrix4f(baseModelView)
				.mul(rotation)
				.translate((float) (shiftX - localX), (float) (layerY - camera.y), (float) (shiftZ - localZ));
			Uniform modelOffset = shader.getUniform("ModelOffset");
			if (modelOffset != null) {
				modelOffset.set(new Vector3f((float) (shiftX - CENTER), (float) (layerY - layout.centerY - CENTER), (float) (shiftZ - CENTER)));
			}
			vb.bind();
			vb.drawWithShader(mv, projectionMatrix, shader);
		}
		VertexBuffer.unbind();
		RenderSystem.setShaderFogEnd(prevFogEnd);
		RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
		RenderSystem.enableCull();
		RenderSystem.depthMask(true);
		RenderSystem.disableBlend();
		return true;
	}

	private static void rebuildFace(
		CloudLayer layer, int face, int[] m, double height, double drift, double shiftX, double shiftZ,
		int firstX, int firstZ, boolean[][] cells, boolean fancy
	) {
		if (layer.buffers[face] != null) {
			layer.buffers[face].close();
			layer.buffers[face] = null;
		}
		int cellSize = layer.cellSize;
		float thickness = layer.thickness;
		boolean[] cloud = new boolean[SIZE * SIZE];
		for (int b = firstZ; b < firstZ + SIZE; b++) {
			for (int a = firstX; a < firstX + SIZE; a++) {
				double[] center = patternAt(m, height, a * cellSize + cellSize / 2.0 + shiftX, b * cellSize + cellSize / 2.0 + shiftZ);
				cloud[index(a, b)] = cell(layer, cells, Mth.floor(center[0] / cellSize), Mth.floor((center[1] - drift) / cellSize));
			}
		}
		try (ByteBufferBuilder bytes = new ByteBufferBuilder(1 << 18)) {
			BufferBuilder builder = new BufferBuilder(bytes, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
			for (int z = firstZ; z < firstZ + SIZE; z++) {
				for (int x = firstX; x < firstX + SIZE; x++) {
					if (!cloud[index(x, z)]) {
						continue;
					}
					float x0 = x * cellSize;
					float x1 = x0 + cellSize;
					float z0 = z * cellSize;
					float z1 = z0 + cellSize;
					quad(builder, x0, 0.0F, z0, x1, 0.0F, z0, x1, 0.0F, z1, x0, 0.0F, z1, 0.72F);
					if (fancy) {
						quad(builder, x0, thickness, z1, x1, thickness, z1, x1, thickness, z0, x0, thickness, z0, 1.0F);
						if (z == firstZ || !cloud[index(x, z - 1)]) {
							quad(builder, x0, 0.0F, z0, x0, thickness, z0, x1, thickness, z0, x1, 0.0F, z0, 0.82F);
						}
						if (z == firstZ + SIZE - 1 || !cloud[index(x, z + 1)]) {
							quad(builder, x1, 0.0F, z1, x1, thickness, z1, x0, thickness, z1, x0, 0.0F, z1, 0.82F);
						}
						if (x == firstX || !cloud[index(x - 1, z)]) {
							quad(builder, x0, 0.0F, z1, x0, thickness, z1, x0, thickness, z0, x0, 0.0F, z0, 0.90F);
						}
						if (x == firstX + SIZE - 1 || !cloud[index(x + 1, z)]) {
							quad(builder, x1, 0.0F, z0, x1, thickness, z0, x1, thickness, z1, x1, 0.0F, z1, 0.90F);
						}
					}
				}
			}
			MeshData mesh = builder.build();
			if (mesh != null) {
				try (mesh) {
					VertexBuffer vb = new VertexBuffer(VertexBuffer.Usage.STATIC);
					vb.bind();
					vb.upload(mesh);
					VertexBuffer.unbind();
					layer.buffers[face] = vb;
				}
			}
		}
	}

	private static void quad(
		BufferBuilder builder,
		float x0, float y0, float z0, float x1, float y1, float z1,
		float x2, float y2, float z2, float x3, float y3, float z3, float shade
	) {
		builder.addVertex(x0, y0, z0).setColor(shade, shade, shade, 1.0F);
		builder.addVertex(x1, y1, z1).setColor(shade, shade, shade, 1.0F);
		builder.addVertex(x2, y2, z2).setColor(shade, shade, shade, 1.0F);
		builder.addVertex(x3, y3, z3).setColor(shade, shade, shade, 1.0F);
	}

	private static double[] patternAt(int[] m, double height, double localX, double localZ) {
		double x = localX - CENTER;
		double z = localZ - CENTER;
		double cubeX = m[0] * x + m[1] * height + m[2] * z;
		double cubeY = m[3] * x + m[4] * height + m[5] * z;
		double cubeZ = m[6] * x + m[7] * height + m[8] * z;
		if (m[1] == 1) {
			return new double[] {2.0 * height - cubeY, cubeZ};
		}
		if (m[1] == -1) {
			return new double[] {-2.0 * height - cubeY, 4.0 * height - cubeZ};
		}
		double loopCenter = m[4] == 1 ? 0.0 : m[7] == 1 ? 2.0 * height : m[4] == -1 ? 4.0 * height : 6.0 * height;
		return new double[] {cubeX, loopCenter - m[7] * cubeY + m[4] * cubeZ};
	}

	private static double gridShift(double[] origin, double[] step, double drift) {
		double loop = step[1] - origin[1];
		return loop != 0.0 ? loop * (drift - origin[1]) : -(step[0] - origin[0]) * origin[0];
	}

	private static boolean cell(CloudLayer layer, boolean[][] cells, int row, int column) {
		int i = row - layer.firstRow;
		return i >= 0 && i < cells.length && cells[i][Math.floorMod(column, cells[i].length)];
	}

	private static int index(int x, int z) {
		return Math.floorMod(x, SIZE) + Math.floorMod(z, SIZE) * SIZE;
	}

	private static boolean[][] buildPattern(int rows, int columns, double coverage, long seed) {
		RandomSource random = RandomSource.create(seed);
		boolean[][] cells = new boolean[rows][columns];
		int filled = 0;
		int target = (int) (coverage * rows * columns);
		while (filled < target) {
			int centerRow = random.nextInt(rows);
			int centerColumn = random.nextInt(columns);
			double spreadRow = 0.7 + random.nextDouble() * 1.5;
			double spreadColumn = spreadRow * (1.8 + random.nextDouble() * 0.8);
			int bars = 4 + random.nextInt(13);
			for (int bar = 0; bar < bars; bar++) {
				int row0 = (int) Math.round(centerRow + random.nextGaussian() * spreadRow);
				int column0 = (int) Math.round(centerColumn + random.nextGaussian() * spreadColumn);
				int thickness = 2 + random.nextInt(2);
				int length = 3 + random.nextInt(5);
				for (int row = row0; row < row0 + thickness; row++) {
					if (row < 0 || row >= rows) {
						continue;
					}
					for (int column = column0 - length / 2; column < column0 - length / 2 + length; column++) {
						int wrapped = Math.floorMod(column, columns);
						if (!cells[row][wrapped]) {
							cells[row][wrapped] = true;
							filled++;
						}
					}
				}
			}
		}
		return cells;
	}

	public static void close() {
		LOWER.close();
		UPPER.close();
	}
}
