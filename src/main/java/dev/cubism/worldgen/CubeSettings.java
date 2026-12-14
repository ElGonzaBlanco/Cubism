package dev.cubism.worldgen;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.cubism.cube.CubePlanetMath;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.ChunkGenerator;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Settings of one cube world, set in the Customize screen. The overworld generator keeps them, so they are saved in
 * {@code level.dat}.
 *
 * @param pregen what to generate before the first player joins
 * @param temperature a shift of the temperature of the climate, in hundredths of its range: 100 is a full range hotter
 * @param humidity a shift of the humidity of the climate, in hundredths of its range
 * @param land how far the land takes over the sea, from -100, all sea, to 100, all land
 * @param extraItemSources whether trades, gifts and drops give the items that a finite cube may lack, see {@code DESIGN.md}
 * @param deepslateDepth blocks from the surface down to the top of the deepslate, see {@link #layerDepths}
 * @param coreDepth blocks from the surface down to the top of the bedrock core, see {@link #layerDepths}
 * @param climate how the temperature changes over the cube, see {@link CubeClimate}
 * @param faceBiomes the biomes that each face may pick from. A face without biomes picks as vanilla does
 * @param flat the blocks of a flat cube, or empty for the terrain of the noise
 */
public record CubeSettings(
	int diameterChunks, int edgeRounding, Direction spawnFace, Pregen pregen, int temperature, int humidity, int land, boolean extraItemSources,
	int deepslateDepth, int coreDepth, ClimateMode climate, Map<Direction, List<ResourceKey<Biome>>> faceBiomes,
	Optional<FlatLayers> flat
) {
	public CubeSettings {
		faceBiomes = Map.copyOf(faceBiomes);
	}

	public static final int MIN_CLIMATE_SHIFT = -100;
	public static final int MAX_CLIMATE_SHIFT = 100;

	/** The cube of worlds made before these settings existed. New worlds take their values from the world preset. */
	public static final CubeSettings DEFAULT = new CubeSettings(
		CubePlanetMath.TINY_DIAMETER_CHUNKS, CubePlanetMath.DEFAULT_EDGE_ROUNDING, Direction.UP, Pregen.OFF, 0, 0, 0, false,
		CubePlanetMath.DEFAULT_DEEPSLATE_DEPTH, CubePlanetMath.DEFAULT_CORE_DEPTH, ClimateMode.EVEN, Map.of(), Optional.empty()
	);

	public static final Codec<Integer> CLIMATE_SHIFT_CODEC = Codec.intRange(MIN_CLIMATE_SHIFT, MAX_CLIMATE_SHIFT);
	public static final Codec<Map<Direction, List<ResourceKey<Biome>>>> FACE_BIOMES_CODEC =
		Codec.unboundedMap(Direction.CODEC, ResourceKey.codec(Registries.BIOME).listOf());

	public static final Codec<CubeSettings> CODEC = RecordCodecBuilder.create(i -> i.group(
		Codec.intRange(CubePlanetMath.MIN_DIAMETER_CHUNKS, CubePlanetMath.MAX_DIAMETER_CHUNKS)
			.fieldOf("diameter_chunks").forGetter(CubeSettings::diameterChunks),
		Codec.intRange(0, CubePlanetMath.MAX_EDGE_ROUNDING).fieldOf("edge_rounding").forGetter(CubeSettings::edgeRounding),
		Direction.CODEC.optionalFieldOf("spawn_face", Direction.UP).forGetter(CubeSettings::spawnFace),
		Pregen.CODEC.optionalFieldOf("pregen", Pregen.OFF).forGetter(CubeSettings::pregen),
		CLIMATE_SHIFT_CODEC.optionalFieldOf("temperature", 0).forGetter(CubeSettings::temperature),
		CLIMATE_SHIFT_CODEC.optionalFieldOf("humidity", 0).forGetter(CubeSettings::humidity),
		CLIMATE_SHIFT_CODEC.optionalFieldOf("land", 0).forGetter(CubeSettings::land),
		Codec.BOOL.optionalFieldOf("extra_item_sources", false).forGetter(CubeSettings::extraItemSources),
		Codec.intRange(1, CubePlanetMath.MAX_CRUST_DEPTH)
			.optionalFieldOf("deepslate_depth", CubePlanetMath.DEFAULT_DEEPSLATE_DEPTH).forGetter(CubeSettings::deepslateDepth),
		Codec.intRange(2, CubePlanetMath.MAX_CRUST_DEPTH)
			.optionalFieldOf("core_depth", CubePlanetMath.DEFAULT_CORE_DEPTH).forGetter(CubeSettings::coreDepth),
		ClimateMode.CODEC.optionalFieldOf("climate", ClimateMode.EVEN).forGetter(CubeSettings::climate),
		FACE_BIOMES_CODEC.optionalFieldOf("face_biomes", Map.of()).forGetter(CubeSettings::faceBiomes),
		FlatLayers.CODEC.optionalFieldOf("flat").forGetter(CubeSettings::flat)
	).apply(i, CubeSettings::new));

	public enum ClimateMode implements StringRepresentable {
		EVEN("even"),
		POLES("poles");

		public static final Codec<ClimateMode> CODEC = StringRepresentable.fromEnum(ClimateMode::values);
		private final String name;

		ClimateMode(String name) {
			this.name = name;
		}

		@Override
		public String getSerializedName() {
			return this.name;
		}
	}

	public enum Pregen implements StringRepresentable {
		OFF("off", -1),
		SPAWN_FACE("spawn_face", 64),
		CUBE("whole_cube", 20);

		public static final Codec<Pregen> CODEC = Codec.STRING.xmap(
			s -> "cube".equals(s) ? CUBE : Arrays.stream(values()).filter(p -> p.name.equals(s)).findFirst().orElse(OFF),
			Pregen::getSerializedName
		);
		private final String name;
		private final int maxRadius;

		Pregen(String name, int maxRadius) {
			this.name = name;
			this.maxRadius = maxRadius;
		}

		@Override
		public String getSerializedName() {
			return this.name;
		}

		public boolean allowedFor(int diameterChunks) {
			return this.maxRadius < 0 || CubePlanetMath.getRadiusBlocks(diameterChunks) / 16 <= this.maxRadius;
		}

		public static List<Pregen> optionsFor(int diameterChunks) {
			return Arrays.stream(values()).filter(p -> p.allowedFor(diameterChunks)).toList();
		}
	}

	/** Implemented on {@link net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator} by a mixin. */
	public interface Holder {
		@Nullable CubeSettings cubism$settings();
		void cubism$setSettings(@Nullable CubeSettings settings);
		@Nullable SeamLayout cubism$layout();
		void cubism$setLayout(@Nullable SeamLayout layout);
	}

	/** Index of the spawn face in {@link SeamLayout#FACES}. */
	public int spawnFaceIndex() {
		return Arrays.asList(SeamLayout.FACES).indexOf(this.spawnFace);
	}

	public static CubeSettings of(ChunkGenerator generator) {
		CubeSettings settings = generator instanceof Holder holder ? holder.cubism$settings() : null;
		return settings != null ? settings : DEFAULT;
	}

	public CubeSettings withDiameter(int diameterChunks) {
		return new CubeSettings(diameterChunks, this.edgeRounding, this.spawnFace, this.pregen, this.temperature, this.humidity, this.land, this.extraItemSources, this.deepslateDepth, this.coreDepth, this.climate, this.faceBiomes, this.flat);
	}

	public CubeSettings withEdgeRounding(int edgeRounding) {
		return new CubeSettings(this.diameterChunks, edgeRounding, this.spawnFace, this.pregen, this.temperature, this.humidity, this.land, this.extraItemSources, this.deepslateDepth, this.coreDepth, this.climate, this.faceBiomes, this.flat);
	}

	public CubeSettings withPregen(Pregen pregen) {
		return new CubeSettings(this.diameterChunks, this.edgeRounding, this.spawnFace, pregen, this.temperature, this.humidity, this.land, this.extraItemSources, this.deepslateDepth, this.coreDepth, this.climate, this.faceBiomes, this.flat);
	}

	public CubeSettings withTemperature(int temperature) {
		return new CubeSettings(this.diameterChunks, this.edgeRounding, this.spawnFace, this.pregen, temperature, this.humidity, this.land, this.extraItemSources, this.deepslateDepth, this.coreDepth, this.climate, this.faceBiomes, this.flat);
	}

	public CubeSettings withHumidity(int humidity) {
		return new CubeSettings(this.diameterChunks, this.edgeRounding, this.spawnFace, this.pregen, this.temperature, humidity, this.land, this.extraItemSources, this.deepslateDepth, this.coreDepth, this.climate, this.faceBiomes, this.flat);
	}

	public CubeSettings withLand(int land) {
		return new CubeSettings(this.diameterChunks, this.edgeRounding, this.spawnFace, this.pregen, this.temperature, this.humidity, land, this.extraItemSources, this.deepslateDepth, this.coreDepth, this.climate, this.faceBiomes, this.flat);
	}

	public CubeSettings withExtraItemSources(boolean extraItemSources) {
		return new CubeSettings(this.diameterChunks, this.edgeRounding, this.spawnFace, this.pregen, this.temperature, this.humidity, this.land, extraItemSources, this.deepslateDepth, this.coreDepth, this.climate, this.faceBiomes, this.flat);
	}

	public CubeSettings withLayerDepths(int deepslateDepth, int coreDepth) {
		return new CubeSettings(
			this.diameterChunks, this.edgeRounding, this.spawnFace, this.pregen, this.temperature, this.humidity, this.land, this.extraItemSources, deepslateDepth, coreDepth, this.climate,
			this.faceBiomes, this.flat
		);
	}

	public CubeSettings withClimate(ClimateMode climate) {
		return new CubeSettings(
			this.diameterChunks, this.edgeRounding, this.spawnFace, this.pregen, this.temperature, this.humidity, this.land, this.extraItemSources, this.deepslateDepth,
			this.coreDepth, climate, this.faceBiomes, this.flat
		);
	}

	public CubeSettings withFlat(Optional<FlatLayers> flat) {
		return new CubeSettings(
			this.diameterChunks, this.edgeRounding, this.spawnFace, this.pregen, this.temperature, this.humidity, this.land, this.extraItemSources, this.deepslateDepth,
			this.coreDepth, this.climate, this.faceBiomes, flat
		);
	}

	public CubeSettings withFaceBiomes(Map<Direction, List<ResourceKey<Biome>>> faceBiomes) {
		return new CubeSettings(
			this.diameterChunks, this.edgeRounding, this.spawnFace, this.pregen, this.temperature, this.humidity, this.land, this.extraItemSources, this.deepslateDepth,
			this.coreDepth, this.climate, faceBiomes, this.flat
		);
	}

	public int[] layerDepths() {
		int r = CubePlanetMath.getRadiusBlocks(this.diameterChunks);
		int tinyR = CubePlanetMath.getRadiusBlocks(CubePlanetMath.TINY_DIAMETER_CHUNKS);
		int deepslateDepth = this.deepslateDepth;
		int coreDepth = this.coreDepth;
		if (r < tinyR && deepslateDepth == CubePlanetMath.DEFAULT_DEEPSLATE_DEPTH && coreDepth == CubePlanetMath.DEFAULT_CORE_DEPTH) {
			deepslateDepth = Math.max(1, deepslateDepth * r / tinyR);
			coreDepth = coreDepth * r / tinyR;
		}
		int core = Math.clamp(coreDepth, 2, r - 1);
		return new int[] {Math.clamp(deepslateDepth, 1, core - 1), core};
	}

	public int columnMinY() {
		return CubePlanetMath.columnMinY(this.layerDepths()[1]);
	}

	/** True when the climate differs from the vanilla noise. */
	public boolean shiftsClimate() {
		return this.temperature != 0 || this.humidity != 0 || this.land != 0;
	}

	/** Returns the settings with a pregen mode allowed for the current size, if needed. */
	public CubeSettings clampPregen() {
		return this.pregen.allowedFor(this.diameterChunks) ? this : this.withPregen(Pregen.OFF);
	}

	/** Returns the settings with edge rounding clamped to what fits the current cube radius. */
	public CubeSettings clampEdgeRounding() {
		int clamped = Math.min(this.edgeRounding, maxEdgeRounding(this.diameterChunks));
		return clamped == this.edgeRounding ? this : this.withEdgeRounding(clamped);
	}

	/** Maximum edge rounding that leaves at least one block of flat top on a face of this cube. */
	public static int maxEdgeRounding(int diameterChunks) {
		return Math.min(CubePlanetMath.MAX_EDGE_ROUNDING, CubePlanetMath.getRadiusBlocks(diameterChunks) - 1);
	}
}
