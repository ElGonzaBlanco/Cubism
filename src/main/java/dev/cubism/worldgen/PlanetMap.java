package dev.cubism.worldgen;

import dev.cubism.cube.SeamLayout;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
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
	private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(task -> {
		Thread thread = new Thread(task, "Cubism planet map");
		thread.setDaemon(true);
		return thread;
	});
	private static final java.util.Map<net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level>, CompletableFuture<byte[]>> PENDING = new java.util.concurrent.ConcurrentHashMap<>();

	private PlanetMap() {}

	/** The map of a cube planet level, made once on a worker thread. */
	public static synchronized CompletableFuture<byte[]> of(ServerLevel level) {
		return PENDING.computeIfAbsent(level.dimension(), ignored -> {
			SeamLayout layout = SeamLayout.of(level);
			return CompletableFuture.supplyAsync(() -> build(level, layout), WORKER);
		});
	}

	public static synchronized void clear() {
		PENDING.clear();
	}

	private static byte[] build(ServerLevel level, SeamLayout layout) {
		long start = System.nanoTime();
		ChunkGenerator generator = level.getChunkSource().getGenerator();
		RandomState random = level.getChunkSource().randomState();
		Climate.Sampler sampler = random.sampler();
		BiomeResolver biomes = (x, y, z, climate) -> generator.getBiomeSource().getNoiseBiome(x, y, z, sampler);
		int sea = generator.getSeaLevel();
		ByteArrayOutputStream bytes = new ByteArrayOutputStream(SeamLayout.FACES.length * (CELLS + 1) * (CELLS + 1) * BYTES_PER_NODE);
		try (DataOutputStream out = new DataOutputStream(bytes)) {
			for (int face = 0; face < SeamLayout.FACES.length; face++) {
				for (int i = 0; i <= CELLS; i++) {
					int x = layout.offsetX(face) + Math.round(-layout.radius + 2.0F * layout.radius * i / CELLS);
					for (int j = 0; j <= CELLS; j++) {
						int z = Math.round(-layout.radius + 2.0F * layout.radius * j / CELLS);
						int top;
						int rgb;
						boolean cold;
						if (layout.nether) {
							int floor = generator.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, level, random);
							top = layout.surfaceY + 127;
							Biome biome = biomes.getNoiseBiome(x >> 2, (layout.surfaceY + 48) >> 2, z >> 2, sampler).value();
							int fog = biome.getFogColor() & 0xFFFFFF;
							rgb = floor <= layout.surfaceY + 32 ? 0xD85818 : blendRgb(fog == 0 ? 0x5A1E1E : fog, 0x3A1A1A, 0.45F);
							cold = false;
						} else {
							int floor = generator.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, level, random);
							boolean water = floor <= sea;
							top = water ? sea : floor;
							Biome biome = biomes.getNoiseBiome(x >> 2, top >> 2, z >> 2, sampler).value();
							rgb = color(biome, x, z, top - sea, water, sea - floor);
							cold = biome.getBaseTemperature() <= COLD;
						}
						out.writeShort(top - layout.surfaceY);
						out.writeByte(rgb >> 16);
						out.writeByte(rgb >> 8);
						out.writeByte(rgb);
						out.writeByte(cold ? 1 : 0);
					}
				}
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		org.slf4j.LoggerFactory.getLogger("cubism").info("Planet map made in {} ms", (System.nanoTime() - start) / 1_000_000L);
		return bytes.toByteArray();
	}

	/** The color of a node as 0xRRGGBB. */
	private static int color(Biome biome, int x, int z, int aboveSea, boolean water, int depth) {
		float temperature = biome.getBaseTemperature();
		if (water) {
			float shade = Mth.clamp(1.0F - depth / 60.0F, 0.35F, 1.0F);
			return scale(temperature <= 0.0F && depth < 4 ? 0xA8C8E8 : biome.getWaterColor() & 0xFFFFFF, shade);
		}
		if (aboveSea > SNOW_ABOVE || temperature <= COLD) {
			return 0xF2F6F8;
		}
		if (aboveSea > STONE_ABOVE) {
			return 0x8A8A8A;
		}
		if (!biome.hasPrecipitation() && temperature >= 1.0F) {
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
