package dev.cubism.worldgen;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.cubism.CubismMod;
import dev.cubism.space.AsteroidBeltLayout;
import dev.cubism.space.SolarSystem;
import dev.cubism.space.SpaceResources;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.FixedBiomeSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.PositionalRandomFactory;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Deterministic void + inclined Solar Main Asteroid Belt generator for {@code cubism:space}.
 * Generates real voxel asteroids in a coplanar inclined ring around {@code (0, 0, 0)} matching
 * {@link AsteroidBeltLayout} 1:1 so Distant Horizons bakes LODs for the entire belt automatically.
 */
public final class SpaceChunkGenerator extends ChunkGenerator {
	private static final DeferredRegister<MapCodec<? extends ChunkGenerator>> CHUNK_GENERATORS =
		DeferredRegister.create(Registries.CHUNK_GENERATOR, CubismMod.MOD_ID);

	public static final MapCodec<SpaceChunkGenerator> CODEC = RecordCodecBuilder.mapCodec(instance ->
		instance.group(
			Biome.CODEC.fieldOf("biome").forGetter(g -> g.biome)
		).apply(instance, SpaceChunkGenerator::new)
	);

	public static final DeferredHolder<MapCodec<? extends ChunkGenerator>, MapCodec<SpaceChunkGenerator>> SPACE_BELT =
		CHUNK_GENERATORS.register("space_belt", () -> CODEC);

	public static final double R_INNER = AsteroidBeltLayout.R_INNER;
	public static final double R_OUTER = AsteroidBeltLayout.R_OUTER;
	private static final int MIN_Y = -1024;
	private static final int GEN_DEPTH = 2048;
	private static final int CHUNK_REJECT_MARGIN = 48;
	public static final ResourceLocation ASTEROID_RANDOM_ID = ResourceLocation.fromNamespaceAndPath(CubismMod.MOD_ID, "asteroid_belt");

	private final Holder<Biome> biome;

	public SpaceChunkGenerator(Holder<Biome> biome) {
		super(new FixedBiomeSource(biome));
		this.biome = biome;
	}

	public static void register(IEventBus modEventBus) {
		CHUNK_GENERATORS.register(modEventBus);
	}

	@Override
	protected MapCodec<? extends ChunkGenerator> codec() {
		return CODEC;
	}

	@Override
	public void applyCarvers(
		WorldGenRegion level, long seed, RandomState random, BiomeManager biomeManager,
		StructureManager structureManager, ChunkAccess chunk, GenerationStep.Carving step
	) {}

	@Override
	public void buildSurface(WorldGenRegion level, StructureManager structureManager, RandomState random, ChunkAccess chunk) {}

	@Override
	public void spawnOriginalMobs(WorldGenRegion level) {}

	@Override
	public int getGenDepth() {
		return GEN_DEPTH;
	}

	@Override
	public int getSeaLevel() {
		return MIN_Y;
	}

	@Override
	public int getMinY() {
		return MIN_Y;
	}

	@Override
	public CompletableFuture<ChunkAccess> fillFromNoise(
		Blender blender, RandomState random, StructureManager structureManager, ChunkAccess chunk
	) {
		ChunkPos cp = chunk.getPos();
		int minX = cp.getMinBlockX();
		int maxX = cp.getMaxBlockX();
		int minZ = cp.getMinBlockZ();
		int maxZ = cp.getMaxBlockZ();

		// Project chunk center onto the inclined ecliptic plane (wz = by*sin + bz*cos => bz ~= wz/cos).
		double midBx = minX + 8.0;
		double midBz = (minZ + 8.0) / SolarSystem.ECLIPTIC_COS;
		double dist = Math.hypot(midBx, midBz);
		if (dist < R_INNER - CHUNK_REJECT_MARGIN || dist > R_OUTER + CHUNK_REJECT_MARGIN) {
			return CompletableFuture.completedFuture(chunk);
		}

		PositionalRandomFactory rf = random.getOrCreateRandomFactory(ASTEROID_RANDOM_ID);
		long beltSeed = rf.at(0, 0, 0).nextLong();
		double pad = AsteroidBeltLayout.MAX_ASTEROID_RADIUS + 4.0;
		double maxBySpan = AsteroidBeltLayout.BELT_MAX_Y + pad;
		double zHalf = (maxBySpan * Math.abs(SolarSystem.ECLIPTIC_SIN)) / SolarSystem.ECLIPTIC_COS + pad;
		int minGx = Math.floorDiv(minX - (int) Math.ceil(pad), AsteroidBeltLayout.CELL_SIZE);
		int maxGx = Math.floorDiv(maxX + (int) Math.ceil(pad), AsteroidBeltLayout.CELL_SIZE);
		int minGz = Math.floorDiv((int) Math.floor(minZ / SolarSystem.ECLIPTIC_COS - zHalf), AsteroidBeltLayout.CELL_SIZE);
		int maxGz = Math.floorDiv((int) Math.ceil(maxZ / SolarSystem.ECLIPTIC_COS + zHalf), AsteroidBeltLayout.CELL_SIZE);

		BlockState deepslate = Blocks.DEEPSLATE.defaultBlockState();
		BlockState basalt = Blocks.BASALT.defaultBlockState();
		BlockState andesite = Blocks.ANDESITE.defaultBlockState();
		BlockState cobbledDeepslate = Blocks.COBBLED_DEEPSLATE.defaultBlockState();
		BlockState spaceOre = SpaceResources.SPACE_ORE.get().defaultBlockState();
		BlockState coalOre = Blocks.COAL_ORE.defaultBlockState();

		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		int chunkMinY = chunk.getMinBuildHeight();
		int chunkMaxY = chunk.getMaxBuildHeight() - 1;

		for (int gx = minGx; gx <= maxGx; gx++) {
			for (int gz = minGz; gz <= maxGz; gz++) {
				for (int gy = -1; gy <= 1; gy++) {
					AsteroidBeltLayout.AsteroidCell cell = AsteroidBeltLayout.sampleCell(beltSeed, gx, gy, gz);
					if (cell == null) {
						continue;
					}
					double bound = cell.radius() + 4.0;
					int x0 = Math.max(minX, (int) Math.floor(cell.ax() - bound));
					int x1 = Math.min(maxX, (int) Math.ceil(cell.ax() + bound));
					int y0 = Math.max(chunkMinY, (int) Math.floor(cell.ay() - bound));
					int y1 = Math.min(chunkMaxY, (int) Math.ceil(cell.ay() + bound));
					int z0 = Math.max(minZ, (int) Math.floor(cell.az() - bound));
					int z1 = Math.min(maxZ, (int) Math.ceil(cell.az() + bound));

					for (int x = x0; x <= x1; x++) {
						for (int z = z0; z <= z1; z++) {
							for (int y = y0; y <= y1; y++) {
								if (AsteroidBeltLayout.isInside(cell, x, y, z)) {
									long h = (x * 73856093L) ^ (y * 19349663L) ^ (z * 83492791L);
									int bucket = (int) Math.floorMod(h, 100);
									BlockState state;
									if (bucket < 6) {
										state = spaceOre;
									} else if (bucket < 11) {
										state = coalOre;
									} else if (bucket < 45) {
										state = deepslate;
									} else if (bucket < 68) {
										state = basalt;
									} else if (bucket < 86) {
										state = cobbledDeepslate;
									} else {
										state = andesite;
									}
									chunk.setBlockState(pos.set(x, y, z), state, false);
								}
							}
						}
					}
				}
			}
		}

		return CompletableFuture.completedFuture(chunk);
	}

	@Override
	public int getBaseHeight(int x, int z, Heightmap.Types type, LevelHeightAccessor level, RandomState random) {
		return MIN_Y;
	}

	@Override
	public NoiseColumn getBaseColumn(int x, int z, LevelHeightAccessor height, RandomState random) {
		return new NoiseColumn(MIN_Y, new BlockState[0]);
	}

	@Override
	public void addDebugScreenInfo(List<String> info, RandomState random, BlockPos pos) {
		double d = Math.hypot(pos.getX(), pos.getZ() / SolarSystem.ECLIPTIC_COS);
		info.add(String.format("SpaceBelt: r=%.0f (belt %.0f..%.0f, tilt=%.1f deg)", d, R_INNER, R_OUTER, SolarSystem.ECLIPTIC_TILT_DEG));
	}
}
