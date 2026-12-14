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
 * Vanilla cloud layers, one per face, that fold over the edges of the cube. Each layer stops at the wedge of its face.
 * The camera face and its four neighbors draw, each turned into the frame of the camera face.
 */
public final class CubeClouds {
	private static final int CELL = 12;
	private static final float THICKNESS = 4.0F;
	private static final int SIZE = 64;
	private static final double SPEED = 0.03;
	private static final double COVERAGE = 0.27;
	private static final long PATTERN_SEED = 0x636C6F7564L;
	private static final double CENTER = 0.5;

	static @Nullable ShaderInstance shader;

	private static final @Nullable VertexBuffer[] BUFFERS = new VertexBuffer[SeamLayout.FACES.length];
	private static final long[] KEYS = new long[SeamLayout.FACES.length];
	private static @Nullable CloudStatus builtStatus;

	private static boolean @Nullable [][] pattern;
	private static int firstRow;

	static {
		Arrays.fill(KEYS, Long.MIN_VALUE);
	}

	private CubeClouds() {}

	public static boolean render(
		ClientLevel level, PoseStack poseStack, Matrix4f projectionMatrix, float partialTicks,
		double camX, double camY, double camZ, Vec3 cloudColor, CloudStatus status, float bottomY, long gameTime
	) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null || shader == null || status == CloudStatus.OFF) {
			return false;
		}
		double height = Math.round((bottomY - layout.centerY - CENTER) / 1.5) * 1.5;
		if (height < 1.5) {
			return false;
		}
		int loopCells = (int) Math.round(8.0 * height / CELL);
		if (loopCells <= 0) {
			return false;
		}
		int rows = 2 * Mth.ceil(3.0 * height / CELL) + 2;
		boolean[][] cells = pattern;
		if (cells == null || cells.length != rows || cells[0].length != loopCells) {
			cells = buildPattern(rows, loopCells);
			pattern = cells;
			firstRow = -rows / 2;
			Arrays.fill(KEYS, Long.MIN_VALUE);
		}
		if (builtStatus != status) {
			builtStatus = status;
			Arrays.fill(KEYS, Long.MIN_VALUE);
		}
		float fadeEnd = (float) (2.0 * height);
		long loopTicks = Math.round(8.0 * height / SPEED);
		double drift = (Math.floorMod(gameTime, loopTicks) + partialTicks) * SPEED;
		float layerY = (float) (layout.centerY + CENTER + height);
		int cameraFace = layout.regionOfX(Mth.floor(camX));
		Vec3 cameraPos = new Vec3(camX, camY, camZ);

		boolean fancy = status == CloudStatus.FANCY;
		float prevFogEnd = RenderSystem.getShaderFogEnd();
		RenderSystem.enableBlend();
		RenderSystem.defaultBlendFunc();
		RenderSystem.enableDepthTest();
		RenderSystem.depthMask(fancy);
		RenderSystem.disableCull();
		RenderSystem.setShaderFogEnd(fadeEnd);

		Matrix4f baseModelView = poseStack.last().pose();
		dev.cubism.space.PlanetRegistry.PlanetEntry planetEntry = dev.cubism.space.PlanetRegistry.byDimension(level.dimension(), true);
		float tintR = 1.0F;
		float tintG = 1.0F;
		float tintB = 1.0F;
		if (planetEntry != null && planetEntry.gasGiant()) {
			int atmo = planetEntry.atmosphereColor();
			tintR = ((atmo >> 16) & 0xFF) / 255.0F;
			tintG = ((atmo >> 8) & 0xFF) / 255.0F;
			tintB = (atmo & 0xFF) / 255.0F;
		}
		for (int face = 0; face < BUFFERS.length; face++) {
			int[] toCamera = layout.motion(face, cameraFace);
			if (toCamera[4] == -1 && cameraFace != SeamLayout.SPACE) {
				continue;
			}
			Vec3 faceColor = FaceLightmaps.cloudColor(level, layout, face, cloudColor, partialTicks);
			RenderSystem.setShaderColor((float) faceColor.x * tintR, (float) faceColor.y * tintG, (float) faceColor.z * tintB, 0.8F);
			Vec3 camera = SeamInteraction.move(layout.motion(cameraFace, face), cameraPos);
			double localX = camera.x - layout.offsetX(face);
			double localZ = camera.z;
			int[] m = layout.rotation(face);
			double[] origin = patternAt(m, height, 0.0, 0.0);
			double[] alongX = patternAt(m, height, 1.0, 0.0);
			double[] alongZ = patternAt(m, height, 0.0, 1.0);
			double shiftX = gridShift(origin, alongX, drift);
			double shiftZ = gridShift(origin, alongZ, drift);
			int firstX = Mth.floor((-height - CELL - shiftX) / CELL);
			int firstZ = Mth.floor((-height - CELL - shiftZ) / CELL);
			long key = ((long) firstX << 32) ^ (firstZ & 0xFFFFFFFFL);
			if (KEYS[face] != key || BUFFERS[face] == null || BUFFERS[face].isInvalid()) {
				KEYS[face] = key;
				rebuildFace(face, m, height, drift, shiftX, shiftZ, firstX, firstZ, cells, fancy);
			}
			VertexBuffer vb = BUFFERS[face];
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
		int face, int[] m, double height, double drift, double shiftX, double shiftZ,
		int firstX, int firstZ, boolean[][] cells, boolean fancy
	) {
		if (BUFFERS[face] != null) {
			BUFFERS[face].close();
			BUFFERS[face] = null;
		}
		boolean[] cloud = new boolean[SIZE * SIZE];
		for (int b = firstZ; b < firstZ + SIZE; b++) {
			for (int a = firstX; a < firstX + SIZE; a++) {
				double[] center = patternAt(m, height, a * CELL + CELL / 2.0 + shiftX, b * CELL + CELL / 2.0 + shiftZ);
				cloud[index(a, b)] = cell(cells, Mth.floor(center[0] / CELL), Mth.floor((center[1] - drift) / CELL));
			}
		}
		try (ByteBufferBuilder bytes = new ByteBufferBuilder(1 << 18)) {
			BufferBuilder builder = new BufferBuilder(bytes, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
			for (int z = firstZ; z < firstZ + SIZE; z++) {
				for (int x = firstX; x < firstX + SIZE; x++) {
					if (!cloud[index(x, z)]) {
						continue;
					}
					float x0 = x * CELL;
					float x1 = x0 + CELL;
					float z0 = z * CELL;
					float z1 = z0 + CELL;
					// Bottom
					quad(builder, x0, 0.0F, z0, x1, 0.0F, z0, x1, 0.0F, z1, x0, 0.0F, z1, 0.7F);
					if (fancy) {
						// Top
						quad(builder, x0, THICKNESS, z1, x1, THICKNESS, z1, x1, THICKNESS, z0, x0, THICKNESS, z0, 1.0F);
						if (z == firstZ || !cloud[index(x, z - 1)]) {
							quad(builder, x0, 0.0F, z0, x0, THICKNESS, z0, x1, THICKNESS, z0, x1, 0.0F, z0, 0.8F);
						}
						if (z == firstZ + SIZE - 1 || !cloud[index(x, z + 1)]) {
							quad(builder, x1, 0.0F, z1, x1, THICKNESS, z1, x0, THICKNESS, z1, x0, 0.0F, z1, 0.8F);
						}
						if (x == firstX || !cloud[index(x - 1, z)]) {
							quad(builder, x0, 0.0F, z1, x0, THICKNESS, z1, x0, THICKNESS, z0, x0, 0.0F, z0, 0.9F);
						}
						if (x == firstX + SIZE - 1 || !cloud[index(x + 1, z)]) {
							quad(builder, x1, 0.0F, z0, x1, THICKNESS, z0, x1, THICKNESS, z1, x1, 0.0F, z1, 0.9F);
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
					BUFFERS[face] = vb;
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

	private static boolean cell(boolean[][] cells, int row, int column) {
		int i = row - firstRow;
		return i >= 0 && i < cells.length && cells[i][Math.floorMod(column, cells[i].length)];
	}

	private static int index(int x, int z) {
		return Math.floorMod(x, SIZE) + Math.floorMod(z, SIZE) * SIZE;
	}

	private static boolean[][] buildPattern(int rows, int columns) {
		RandomSource random = RandomSource.create(PATTERN_SEED);
		boolean[][] cells = new boolean[rows][columns];
		int filled = 0;
		int target = (int) (COVERAGE * rows * columns);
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
		for (int face = 0; face < BUFFERS.length; face++) {
			if (BUFFERS[face] != null) {
				BUFFERS[face].close();
				BUFFERS[face] = null;
			}
		}
		Arrays.fill(KEYS, Long.MIN_VALUE);
	}
}
