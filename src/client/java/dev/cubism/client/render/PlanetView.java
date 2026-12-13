package dev.cubism.client.render;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.cubism.client.SeamClient;
import dev.cubism.cube.SeamLayout;
import dev.cubism.network.CubeNetworking;
import dev.cubism.worldgen.PlanetMap;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;
import org.slf4j.LoggerFactory;

/**
 * The cube from space as a coarse mesh, for where the levels of detail draw nothing and for a game without them. The
 * heights and colors come from the server ({@link PlanetMap}). Each node sits on the rounded cube surface, pushed out
 * along its normal by the height of the ground, so the faces meet at the diagonals without a gap.
 */
public final class PlanetView {
	static @Nullable ShaderInstance shader;

	/** Blocks that each column top sits under the lowest of its nodes. */
	private static final int SINK = 6;

	public static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath("cubism", "dynamic/planet");
	private static final int TEXTURE_OFFSET = 1024;

	private static final class Entry {
		final ResourceLocation textureId;
		@Nullable DynamicTexture texture;
		byte @Nullable [] data;
		final @Nullable VertexBuffer[] faceMeshes = new VertexBuffer[SeamLayout.FACES.length];
		boolean ready;
		int vertices;
		@Nullable SeamLayout builtFor;

		Entry(ResourceKey<Level> dim) {
			this.textureId = dim.equals(Level.OVERWORLD)
				? TEXTURE
				: ResourceLocation.fromNamespaceAndPath("cubism", "dynamic/planet_" + dim.location().getNamespace() + "_" + dim.location().getPath().replace('/', '_'));
		}

		void closeMeshes() {
			for (int face = 0; face < this.faceMeshes.length; face++) {
				if (this.faceMeshes[face] != null) {
					this.faceMeshes[face].close();
					this.faceMeshes[face] = null;
				}
			}
			this.ready = false;
			this.builtFor = null;
			this.vertices = 0;
		}
	}

	private static final Map<ResourceKey<Level>, Entry> ENTRIES = new HashMap<>();

	private PlanetView() {}

	/** Registers a 1x1 placeholder at {@link #TEXTURE} so Iris/TextureManager never logs FileNotFoundException before PlanetPayload arrives. */
	public static void ensurePlaceholderTexture() {
		Entry overworld = ENTRIES.computeIfAbsent(Level.OVERWORLD, Entry::new);
		if (overworld.texture == null) {
			DynamicTexture tex = new DynamicTexture(1, 1, false);
			tex.getPixels().setPixelRGBA(0, 0, 0);
			tex.upload();
			Minecraft.getInstance().getTextureManager().register(TEXTURE, tex);
			overworld.texture = tex;
		}
	}

	public static void receive(CubeNetworking.PlanetPayload payload) {
		load(payload.dimension(), payload.data());
	}

	public static void load(ResourceKey<Level> dim, byte[] bytes) {
		Entry entry = ENTRIES.computeIfAbsent(dim, Entry::new);
		entry.closeMeshes();
		entry.data = bytes;
		LoggerFactory.getLogger("cubism").info("Planet map received for {}: {} bytes", dim.location(), bytes.length);
	}

	public static void close() {
		for (Entry entry : ENTRIES.values()) {
			entry.closeMeshes();
		}
	}

	public static void clear() {
		close();
		for (Entry entry : ENTRIES.values()) {
			entry.data = null;
		}
		ENTRIES.clear();
	}

	/** Prepares and returns the per-face mesh buffers for the current client level if ready, or null. */
	static @Nullable VertexBuffer @Nullable [] faceMeshes() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null || SeamClient.layout == null) {
			return null;
		}
		return faceMeshes(mc.level.dimension(), SeamClient.layout);
	}

	public static @Nullable VertexBuffer @Nullable [] faceMeshes(ResourceKey<Level> dim, @Nullable SeamLayout layout) {
		Entry entry = ENTRIES.get(dim);
		if (entry == null || entry.data == null || layout == null) {
			return null;
		}
		if (!entry.ready || entry.builtFor != layout) {
			entry.closeMeshes();
			build(entry, layout, entry.data);
			entry.builtFor = layout;
		}
		return entry.ready ? entry.faceMeshes : null;
	}

	/** Prepares the current level's planet mesh if data is available. */
	static void prepare() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level != null && SeamClient.layout != null) {
			faceMeshes(mc.level.dimension(), SeamClient.layout);
		}
	}

	static int vertices() {
		Minecraft mc = Minecraft.getInstance();
		Entry entry = mc.level == null ? null : ENTRIES.get(mc.level.dimension());
		return entry == null ? 0 : entry.vertices;
	}

	/** Cells are columns: a flat top at one height, and a wall on each side where the next cell is lower. */
	private static void build(Entry entry, SeamLayout layout, byte[] bytes) {
		int cells = PlanetMap.CELLS;
		int nodes = cells + 1;
		int faces = SeamLayout.FACES.length;
		if (bytes.length != faces * nodes * nodes * PlanetMap.BYTES_PER_NODE) {
			LoggerFactory.getLogger("cubism").warn("Planet map has {} bytes, expected {}", bytes.length, faces * nodes * nodes * PlanetMap.BYTES_PER_NODE);
			entry.data = null;
			return;
		}
		ByteBuffer in = ByteBuffer.wrap(bytes);
		short[][] nodeHeight = new short[faces][nodes * nodes];
		int[][] nodeColor = new int[faces][nodes * nodes];
		boolean[][] nodeCold = new boolean[faces][nodes * nodes];
		for (int face = 0; face < faces; face++) {
			for (int n = 0; n < nodes * nodes; n++) {
				nodeHeight[face][n] = in.getShort();
				nodeColor[face][n] = (in.get() & 0xFF) << 16 | (in.get() & 0xFF) << 8 | (in.get() & 0xFF);
				nodeCold[face][n] = in.get() != 0;
			}
		}
		int[][] top = new int[faces][cells * cells];
		int[][] cellColor = new int[faces][cells * cells];
		for (int face = 0; face < faces; face++) {
			for (int i = 0; i < cells; i++) {
				for (int j = 0; j < cells; j++) {
					int a = i * nodes + j;
					top[face][i * cells + j] = Math.min(Math.min(nodeHeight[face][a], nodeHeight[face][a + 1]),
						Math.min(nodeHeight[face][a + nodes], nodeHeight[face][a + nodes + 1])) - SINK;
					cellColor[face][i * cells + j] = 0xFF000000 | nodeColor[face][a];
				}
			}
		}
		fillTexture(entry, layout, top, nodeCold);
		Corners corners = new Corners(layout);
		Map<EdgeKey, List<int[]>> edges = new HashMap<>();
		for (int face = 0; face < faces; face++) {
			for (int i = 0; i < cells; i++) {
				for (int j = 0; j < cells; j++) {
					if (i + 1 == cells) {
						edges.computeIfAbsent(edge(corners, face, i + 1, j, i + 1, j + 1), k -> new ArrayList<>()).add(new int[] {face, top[face][i * cells + j]});
					}
					if (i == 0) {
						edges.computeIfAbsent(edge(corners, face, i, j, i, j + 1), k -> new ArrayList<>()).add(new int[] {face, top[face][i * cells + j]});
					}
					if (j + 1 == cells) {
						edges.computeIfAbsent(edge(corners, face, i, j + 1, i + 1, j + 1), k -> new ArrayList<>()).add(new int[] {face, top[face][i * cells + j]});
					}
					if (j == 0) {
						edges.computeIfAbsent(edge(corners, face, i, j, i + 1, j), k -> new ArrayList<>()).add(new int[] {face, top[face][i * cells + j]});
					}
				}
			}
		}
		int total = 0;
		for (int face = 0; face < faces; face++) {
			try (ByteBufferBuilder buffer = new ByteBufferBuilder(1 << 18)) {
				BufferBuilder builder = new BufferBuilder(buffer, VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
				for (int i = 0; i < cells; i++) {
					for (int j = 0; j < cells; j++) {
						int height = top[face][i * cells + j];
						int color = cellColor[face][i * cells + j];
						float[] t00 = corners.at(face, i, j, height);
						float[] t01 = corners.at(face, i, j + 1, height);
						float[] t10 = corners.at(face, i + 1, j, height);
						float[] t11 = corners.at(face, i + 1, j + 1, height);
						total += emit(builder, color, t00, t01, t10);
						total += emit(builder, color, t10, t01, t11);
						int low0 = i + 1 < cells ? top[face][(i + 1) * cells + j] : across(edges, edge(corners, face, i + 1, j, i + 1, j + 1), face, height);
						if (low0 < height) {
							total += wall(builder, color, t10, t11, corners.at(face, i + 1, j, low0), corners.at(face, i + 1, j + 1, low0), true);
						}
						int low1 = i > 0 ? top[face][(i - 1) * cells + j] : across(edges, edge(corners, face, i, j, i, j + 1), face, height);
						if (low1 < height) {
							total += wall(builder, color, t00, t01, corners.at(face, i, j, low1), corners.at(face, i, j + 1, low1), false);
						}
						int low2 = j + 1 < cells ? top[face][i * cells + j + 1] : across(edges, edge(corners, face, i, j + 1, i + 1, j + 1), face, height);
						if (low2 < height) {
							total += wall(builder, color, t01, t11, corners.at(face, i, j + 1, low2), corners.at(face, i + 1, j + 1, low2), false);
						}
						int low3 = j > 0 ? top[face][i * cells + j - 1] : across(edges, edge(corners, face, i, j, i + 1, j), face, height);
						if (low3 < height) {
							total += wall(builder, color, t00, t10, corners.at(face, i, j, low3), corners.at(face, i + 1, j, low3), true);
						}
					}
				}
				try (MeshData meshData = builder.buildOrThrow()) {
					VertexBuffer vb = new VertexBuffer(VertexBuffer.Usage.STATIC);
					vb.bind();
					vb.upload(meshData);
					VertexBuffer.unbind();
					entry.faceMeshes[face] = vb;
				}
			}
		}
		entry.vertices = total;
		entry.ready = true;
	}

	private static void fillTexture(Entry entry, SeamLayout layout, int[][] top, boolean[][] nodeCold) {
		int cells = PlanetMap.CELLS;
		DynamicTexture target = entry.texture;
		if (target == null || target.getPixels().getWidth() != cells * SeamLayout.FACES.length) {
			target = new DynamicTexture(cells * SeamLayout.FACES.length, cells + 1, false);
			Minecraft.getInstance().getTextureManager().register(entry.textureId, target);
			entry.texture = target;
		}
		int radius = layout.radius;
		int highest = Integer.MIN_VALUE;
		for (int face = 0; face < SeamLayout.FACES.length; face++) {
			int[] m = layout.rotation(face);
			for (int i = 0; i < cells; i++) {
				double u = -radius + 2.0 * radius * (i + 0.5) / cells;
				for (int j = 0; j < cells; j++) {
					double v = -radius + 2.0 * radius * (j + 0.5) / cells;
					double[] c = {m[0] * u + m[1] * radius + m[2] * v, m[3] * u + m[4] * radius + m[5] * v, m[6] * u + m[7] * radius + m[8] * v};
					int axis = Math.abs(c[0]) >= Math.abs(c[1]) && Math.abs(c[0]) >= Math.abs(c[2]) ? 0 : Math.abs(c[1]) >= Math.abs(c[2]) ? 1 : 2;
					int x = (axis * 2 + (c[axis] < 0.0 ? 1 : 0)) * cells + texel(c[axis == 0 ? 1 : 0], radius);
					int y = texel(c[axis == 2 ? 1 : 2], radius);
					int height = top[face][i * cells + j];
					highest = Math.max(highest, height);
					target.getPixels().setPixelRGBA(x, y, packed(height, nodeCold[face][i * (cells + 1) + j]));
				}
			}
		}
		target.getPixels().setPixelRGBA(0, cells, packed(layout.edgeRounding(), false));
		target.getPixels().setPixelRGBA(1, cells, packed(highest, false));
		target.upload();
	}

	private static int texel(double along, int radius) {
		return Mth.clamp((int) Math.floor((along + radius) / (2.0 * radius) * PlanetMap.CELLS), 0, PlanetMap.CELLS - 1);
	}

	/** 1.21.1 NativeImage.setPixelRGBA expects ABGR: A (31..24), B (23..16), G (15..8), R (7..0). */
	private static int packed(int value, boolean cold) {
		int stored = Mth.clamp(value + TEXTURE_OFFSET, 0, 0xFFFF);
		return 0xFF000000 | (cold ? 0xFF0000 : 0) | ((stored >> 8) & 0xFF) << 8 | (stored & 0xFF);
	}

	private record EdgeKey(int ax, int ay, int az, int bx, int by, int bz) {}

	private static EdgeKey edge(Corners corners, int face, int i0, int j0, int i1, int j1) {
		float[] a = corners.at(face, i0, j0, 0);
		float[] b = corners.at(face, i1, j1, 0);
		int[] ka = {Math.round(a[0] * 2), Math.round(a[1] * 2), Math.round(a[2] * 2)};
		int[] kb = {Math.round(b[0] * 2), Math.round(b[1] * 2), Math.round(b[2] * 2)};
		boolean swap = ka[0] != kb[0] ? ka[0] > kb[0] : ka[1] != kb[1] ? ka[1] > kb[1] : ka[2] > kb[2];
		int[] first = swap ? kb : ka;
		int[] second = swap ? ka : kb;
		return new EdgeKey(first[0], first[1], first[2], second[0], second[1], second[2]);
	}

	private static int across(Map<EdgeKey, List<int[]>> edges, EdgeKey key, int face, int height) {
		for (int[] other : edges.getOrDefault(key, List.of())) {
			if (other[0] != face) {
				return other[1];
			}
		}
		return height;
	}

	private static int emit(BufferBuilder builder, int color, float[] a, float[] b, float[] c) {
		builder.addVertex(a[0], a[1], a[2]).setColor(color);
		builder.addVertex(b[0], b[1], b[2]).setColor(color);
		builder.addVertex(c[0], c[1], c[2]).setColor(color);
		return 3;
	}

	private static int wall(BufferBuilder builder, int color, float[] a, float[] b, float[] lowA, float[] lowB, boolean positive) {
		if (positive) {
			emit(builder, color, a, b, lowA);
			emit(builder, color, b, lowB, lowA);
		} else {
			emit(builder, color, a, lowA, b);
			emit(builder, color, b, lowA, lowB);
		}
		return 6;
	}

	private static final class Corners {
		private final SeamLayout layout;
		private final double rounding;
		private final double core;

		Corners(SeamLayout layout) {
			this.layout = layout;
			this.rounding = layout.edgeRounding();
			this.core = layout.radius - this.rounding;
		}

		float[] at(int face, int i, int j, int height) {
			int cells = PlanetMap.CELLS;
			double u = -this.layout.radius + 2.0 * this.layout.radius * i / cells;
			double v = -this.layout.radius + 2.0 * this.layout.radius * j / cells;
			double qx = Mth.clamp(u, -this.core, this.core);
			double qz = Mth.clamp(v, -this.core, this.core);
			double nx = u - qx;
			double ny = this.layout.radius - this.core;
			double nz = v - qz;
			double length = Math.sqrt(nx * nx + ny * ny + nz * nz);
			double out = Math.max(0.0, this.rounding + height);
			double scale = length > 0.0 ? out / length : 0.0;
			double x = qx + nx * scale;
			double y = this.core + ny * scale;
			double z = qz + nz * scale;
			int[] m = this.layout.rotation(face);
			return new float[] {
				(float) (m[0] * x + m[1] * y + m[2] * z),
				(float) (m[3] * x + m[4] * y + m[5] * z),
				(float) (m[6] * x + m[7] * y + m[8] * z)
			};
		}
	}
}
