package dev.cubism.worldgen;

import dev.cubism.cube.SeamLayout;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import net.minecraft.Util;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.storage.LevelResource;
import org.jspecify.annotations.Nullable;

/**
 * A coarse picture of the surface of the cube for the view from space: for each face a grid of {@link #CELLS} cells,
 * with the height of the ground over the face and its color at each node. The terrain is read from the generator in
 * the storage frame of each face, so it matches the world, and it is not generated into chunks.
 *
 * <p>Data layout: for each face, for each node (u outer, v inner) a short with the height over the top of the face,
 * then three bytes of color, then a byte that is 1 where the biome is cold enough to snow. Node (i, j) is at {@code -radius + 2 * radius * i / CELLS} along each axis of the face.
 */
public final class PlanetMap {
	public static final int CELLS = 64;
	public static final int BYTES_PER_NODE = 6;
	private static final int SNOW_ABOVE = 110;
	private static final int STONE_ABOVE = 80;
	/** The temperature at and under which a biome snows, as the snowy biomes of shader packs. */
	private static final float COLD = 0.15F;
	private static final int CACHE_MAGIC = 0x43554255;
	private static final int CACHE_HEADER_BYTES = 24;
	private static final int EXPECTED_BYTES = SeamLayout.FACES.length * (CELLS + 1) * (CELLS + 1) * BYTES_PER_NODE;
	private static final java.util.Map<net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level>, CompletableFuture<byte[]>> PENDING = new java.util.concurrent.ConcurrentHashMap<>();
	/** Dedicated low-priority pool so PlanetMap never starves Util.backgroundExecutor() / fillFromNoise during world load. */
	private static final java.util.concurrent.ExecutorService MAP_POOL = java.util.concurrent.Executors.newFixedThreadPool(
		Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 2)),
		r -> {
			Thread t = new Thread(r, "Cubism-PlanetMap");
			t.setDaemon(true);
			t.setPriority(Thread.MIN_PRIORITY);
			return t;
		}
	);

	private PlanetMap() {}

	/** The map of a cube planet level, loaded from disk cache or built in parallel on worker threads. */
	public static synchronized CompletableFuture<byte[]> of(ServerLevel level) {
		return PENDING.computeIfAbsent(level.dimension(), ignored -> {
			SeamLayout layout = SeamLayout.of(level);
			if (layout == null) {
				return CompletableFuture.failedFuture(new IllegalStateException("No SeamLayout for " + level.dimension().location()));
			}
			Path cache = cachePath(level);
			return CompletableFuture.supplyAsync(() -> build(level, layout, cache), MAP_POOL);
		});
	}

	public static synchronized void clear() {
		PENDING.clear();
	}

	private static @Nullable Path cachePath(ServerLevel level) {
		if (level.getServer() == null) {
			return null;
		}
		return DimensionType.getStorageFolder(level.dimension(), level.getServer().getWorldPath(LevelResource.ROOT))
			.resolve("data")
			.resolve("cubism_planet_map.bin");
	}

	private static byte @Nullable [] readCache(@Nullable Path path, SeamLayout layout) {
		if (path == null || !Files.isRegularFile(path)) {
			return null;
		}
		try {
			byte[] raw = Files.readAllBytes(path);
			if (raw.length != CACHE_HEADER_BYTES + EXPECTED_BYTES) {
				return null;
			}
			ByteBuffer buf = ByteBuffer.wrap(raw);
			if (buf.getInt() != CACHE_MAGIC
				|| buf.getInt() != CELLS
				|| buf.getInt() != layout.radius
				|| buf.getInt() != layout.surfaceY
				|| buf.getInt() != layout.edgeRounding()
				|| buf.getInt() != (layout.nether ? 1 : 0)) {
				return null;
			}
			byte[] payload = new byte[EXPECTED_BYTES];
			buf.get(payload);
			return payload;
		} catch (Exception e) {
			return null;
		}
	}

	private static void writeCache(@Nullable Path path, SeamLayout layout, byte[] payload) {
		if (path == null) {
			return;
		}
		try {
			Files.createDirectories(path.getParent());
			ByteBuffer buf = ByteBuffer.allocate(CACHE_HEADER_BYTES + payload.length);
			buf.putInt(CACHE_MAGIC);
			buf.putInt(CELLS);
			buf.putInt(layout.radius);
			buf.putInt(layout.surfaceY);
			buf.putInt(layout.edgeRounding());
			buf.putInt(layout.nether ? 1 : 0);
			buf.put(payload);
			Files.write(path, buf.array());
		} catch (Exception e) {
			org.slf4j.LoggerFactory.getLogger("cubism").warn("Failed to cache planet map for {}", layout.nether ? "nether" : "planet", e);
		}
	}

	private static byte[] build(ServerLevel level, SeamLayout layout, @Nullable Path cache) {
		long start = System.nanoTime();
		byte[] cached = readCache(cache, layout);
		if (cached != null) {
			org.slf4j.LoggerFactory.getLogger("cubism").info("Planet map for {} loaded from cache in {} ms", level.dimension().location(), (System.nanoTime() - start) / 1_000_000L);
			return cached;
		}
		ChunkGenerator generator = level.getChunkSource().getGenerator();
		RandomState random = level.getChunkSource().randomState();
		Climate.Sampler sampler = random.sampler();
		BiomeResolver biomes = (x, y, z, climate) -> generator.getBiomeSource().getNoiseBiome(x, y, z, sampler);
		int sea = generator.getSeaLevel();
		dev.cubism.space.PlanetRegistry.PlanetEntry planetEntry = dev.cubism.space.PlanetRegistry.byDimension(level.dimension(), false);
		boolean gasGiant = planetEntry != null && planetEntry.gasGiant();
		boolean sun = planetEntry != null && planetEntry.sun();
		int refY = (gasGiant || sun) ? sea : layout.surfaceY;
		boolean hasCeiling = layout.nether || level.dimensionType().hasCeiling();
		boolean ultraWarm = level.dimensionType().ultraWarm();
		int ceilingY = layout.surfaceY + Math.max(0, layout.openHeight - 8);
		int nodes = CELLS + 1;
		int rowStride = nodes * BYTES_PER_NODE;
		byte[] result = new byte[EXPECTED_BYTES];
		for (int face = 0; face < SeamLayout.FACES.length; face++) {
			final int f = face;
			for (int i = 0; i <= CELLS; i++) {
				final int row = i;
				final int x = layout.offsetX(f) + Math.round(-layout.radius + 2.0F * layout.radius * row / CELLS);
				final int rowOffset = (f * nodes + row) * rowStride;
				for (int j = 0; j <= CELLS; j++) {
					int z = Math.round(-layout.radius + 2.0F * layout.radius * j / CELLS);
					int floor = (gasGiant || sun) ? sea : generator.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, level, random);
					boolean ceilingRoof = !sun && hasCeiling && floor >= ceilingY;
					boolean fluid = !ceilingRoof && floor <= sea;
					int top = fluid ? sea : floor;
					Holder<Biome> biomeHolder = biomes.getNoiseBiome(x >> 2, top >> 2, z >> 2, sampler);
					int rgb = sun
						? solarColor(x, z)
						: ceilingRoof
							? bedrockColor(x, z)
							: color(biomeHolder, x, z, top - sea, fluid, sea - floor, ultraWarm, hasCeiling, gasGiant);
					boolean cold = !sun && !ceilingRoof && !ultraWarm && !gasGiant && biomeHolder.value().getBaseTemperature() <= COLD;
					int off = rowOffset + j * BYTES_PER_NODE;
					short h = ceilingRoof ? 0 : (short) (top - refY);
					result[off] = (byte) (h >> 8);
					result[off + 1] = (byte) h;
					result[off + 2] = (byte) (rgb >> 16);
					result[off + 3] = (byte) (rgb >> 8);
					result[off + 4] = (byte) rgb;
					result[off + 5] = (byte) (cold ? 1 : 0);
				}
			}
		}
		writeCache(cache, layout, result);
		org.slf4j.LoggerFactory.getLogger("cubism").info("Planet map for {} made in {} ms", level.dimension().location(), (System.nanoTime() - start) / 1_000_000L);
		return result;
	}

	/** Deterministic mottled gray/charcoal color for the outer bedrock shell of ceilinged dimensions. */
	private static int bedrockColor(int x, int z) {
		int hash = x * 0x27d4eb2d ^ z * 0x165667b1;
		hash ^= hash >>> 15;
		hash *= 0x85ebca6b;
		hash ^= hash >>> 13;
		int v = 0x34 + ((hash >>> 16) & 0x1F);
		return (v << 16) | (v << 8) | v;
	}

	/** Bright molten solar-lava photosphere color for the visitable Sun cube planet. */
	private static int solarColor(int x, int z) {
		float wave = 0.5F + 0.5F * Mth.sin(x * 0.09F + Mth.cos(z * 0.07F) * 2.1F) * Mth.cos(z * 0.08F - Mth.sin(x * 0.06F) * 1.9F);
		return blendRgb(0xFF8C1A, 0xFFF28A, Mth.clamp(wave, 0.0F, 1.0F));
	}

	/** The color of a node as 0xRRGGBB. */
	private static int color(Holder<Biome> holder, int x, int z, int aboveSea, boolean fluid, int depth, boolean ultraWarm, boolean hasCeiling, boolean gasGiant) {
		Biome biome = holder.value();
		if (gasGiant) {
			if (fluid) {
				float band = 0.86F + 0.14F * Mth.sin((x + z) * 0.08F);
				return scale(biome.getWaterColor() & 0xFFFFFF, band);
			}
			return aboveSea > 12 ? 0xD98A4E : 0xB85E2B;
		}
		if (fluid) {
			if (ultraWarm) {
				return scale(0xD85818, Mth.clamp(1.0F - depth / 48.0F, 0.55F, 1.0F));
			}
			float temperature = biome.getBaseTemperature();
			float shade = Mth.clamp(1.0F - depth / 60.0F, 0.35F, 1.0F);
			return scale(temperature <= 0.0F && depth < 4 ? 0xA8C8E8 : biome.getWaterColor() & 0xFFFFFF, shade);
		}
		if (ultraWarm || hasCeiling) {
			int base;
			if (holder.is(Biomes.CRIMSON_FOREST)) {
				base = 0x7A1818;
			} else if (holder.is(Biomes.WARPED_FOREST)) {
				base = 0x166870;
			} else if (holder.is(Biomes.SOUL_SAND_VALLEY)) {
				base = 0x4A382E;
			} else if (holder.is(Biomes.BASALT_DELTAS)) {
				base = 0x3A3840;
			} else if (holder.is(Biomes.NETHER_WASTES)) {
				base = 0x662220;
			} else {
				int fog = biome.getFogColor() & 0xFFFFFF;
				base = fog == 0 ? 0x662220 : blendRgb(fog, 0x4A1D1B, 0.45F);
			}
			int hash = x * 0x27d4eb2d ^ z * 0x165667b1;
			hash ^= hash >>> 15;
			hash *= 0x85ebca6b;
			hash ^= hash >>> 13;
			float mottle = 0.82F + 0.18F * (((hash >>> 16) & 0xFF) / 255.0F);
			return scale(base, mottle);
		}
		float temperature = biome.getBaseTemperature();
		if (aboveSea > SNOW_ABOVE || temperature <= COLD) {
			return 0xF2F6F8;
		}
		if (aboveSea > STONE_ABOVE) {
			return 0x8A8A8A;
		}
		if (holder.is(BiomeTags.IS_BADLANDS)) {
			return 0xB86845;
		}
		if (!biome.hasPrecipitation() && temperature >= 1.0F && !holder.is(BiomeTags.IS_SAVANNA)) {
			return 0xD8C690;
		}
		return biome.getGrassColor(x, z) & 0xFFFFFF;
	}

	private static int scale(int rgb, float factor) {
		int r = (int) (((rgb >> 16) & 0xFF) * factor);
		int g = (int) (((rgb >> 8) & 0xFF) * factor);
		int b = (int) ((rgb & 0xFF) * factor);
		return r << 16 | g << 8 | b;
	}

	private static int blendRgb(int a, int b, float t) {
		int r = (int) ((((a >> 16) & 0xFF) * (1.0F - t)) + (((b >> 16) & 0xFF) * t));
		int g = (int) ((((a >> 8) & 0xFF) * (1.0F - t)) + (((b >> 8) & 0xFF) * t));
		int bl = (int) (((a & 0xFF) * (1.0F - t)) + ((b & 0xFF) * t));
		return r << 16 | g << 8 | bl;
	}
}
