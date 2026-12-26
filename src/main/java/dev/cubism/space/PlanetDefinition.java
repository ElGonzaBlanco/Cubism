package dev.cubism.space;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * Data-driven planet definition loaded from {@code data/<ns>/cubism/planets/<id>.json}.
 */
public record PlanetDefinition(
	ResourceKey<Level> dimension,
	Vec3 center,
	double orbitRadius,
	double orbitY,
	double orbitPeriodTicks,
	double orbitPhaseDeg,
	double rotationPeriodTicks,
	double rotationPhaseDeg,
	int atmosphereColor,
	float atmosphereStrength,
	boolean hasClouds,
	int cloudLayers,
	float gravityMultiplier,
	float airDensityMultiplier,
	PlanetRegistry.PlanetHazard hazard,
	boolean visibleFromSpace,
	boolean netherStyle,
	boolean gasGiant,
	boolean sun
) {
	private record OrbitParams(
		double orbitRadius,
		double orbitY,
		double orbitPeriodTicks,
		double orbitPhaseDeg,
		double rotationPeriodTicks,
		double rotationPhaseDeg
	) {
		static final MapCodec<OrbitParams> MAP_CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
			Codec.DOUBLE.optionalFieldOf("orbit_radius", -1.0).forGetter(OrbitParams::orbitRadius),
			Codec.DOUBLE.optionalFieldOf("orbit_y", 0.0).forGetter(OrbitParams::orbitY),
			Codec.DOUBLE.optionalFieldOf("orbit_period_ticks", 288000.0).forGetter(OrbitParams::orbitPeriodTicks),
			Codec.DOUBLE.optionalFieldOf("orbit_phase_deg", 0.0).forGetter(OrbitParams::orbitPhaseDeg),
			Codec.DOUBLE.optionalFieldOf("rotation_period_ticks", 24000.0).forGetter(OrbitParams::rotationPeriodTicks),
			Codec.DOUBLE.optionalFieldOf("rotation_phase_deg", 0.0).forGetter(OrbitParams::rotationPhaseDeg)
		).apply(i, OrbitParams::new));
	}

	private OrbitParams orbitParams() {
		return new OrbitParams(
			this.orbitRadius, this.orbitY, this.orbitPeriodTicks, this.orbitPhaseDeg,
			this.rotationPeriodTicks, this.rotationPhaseDeg
		);
	}

	private static final Codec<Integer> COLOR_CODEC = Codec.either(Codec.STRING, Codec.INT).flatXmap(
		either -> either.map(PlanetDefinition::parseHexColor, DataResult::success),
		color -> DataResult.success(com.mojang.datafixers.util.Either.left(String.format("#%06X", color & 0xFFFFFF)))
	);

	public static final Codec<PlanetDefinition> CODEC = RecordCodecBuilder.create(instance -> instance.group(
		ResourceKey.codec(Registries.DIMENSION).fieldOf("dimension").forGetter(PlanetDefinition::dimension),
		Vec3.CODEC.optionalFieldOf("center", Vec3.ZERO).forGetter(PlanetDefinition::center),
		OrbitParams.MAP_CODEC.forGetter(PlanetDefinition::orbitParams),
		COLOR_CODEC.optionalFieldOf("atmosphere_color", 0x73A6FF).forGetter(PlanetDefinition::atmosphereColor),
		Codec.FLOAT.optionalFieldOf("atmosphere_strength", 0.60F).forGetter(PlanetDefinition::atmosphereStrength),
		Codec.BOOL.optionalFieldOf("has_clouds", true).forGetter(PlanetDefinition::hasClouds),
		Codec.INT.optionalFieldOf("cloud_layers", 2).forGetter(PlanetDefinition::cloudLayers),
		Codec.FLOAT.optionalFieldOf("gravity_multiplier", 1.0F).forGetter(PlanetDefinition::gravityMultiplier),
		Codec.FLOAT.optionalFieldOf("air_density_multiplier", 1.0F).forGetter(PlanetDefinition::airDensityMultiplier),
		PlanetRegistry.PlanetHazard.CODEC.optionalFieldOf("hazard", PlanetRegistry.PlanetHazard.NONE).forGetter(PlanetDefinition::hazard),
		Codec.BOOL.optionalFieldOf("visible_from_space", true).forGetter(PlanetDefinition::visibleFromSpace),
		Codec.BOOL.optionalFieldOf("nether_style", false).forGetter(PlanetDefinition::netherStyle),
		Codec.BOOL.optionalFieldOf("gas_giant", false).forGetter(PlanetDefinition::gasGiant),
		Codec.BOOL.optionalFieldOf("sun", false).forGetter(PlanetDefinition::sun)
	).apply(instance, (dim, center, orb, atmoColor, atmoStrength, hasClouds, cloudLayers, gMult, airMult, hazard, vis, nether, gas, sun) ->
		new PlanetDefinition(
			dim, center,
			orb.orbitRadius(), orb.orbitY(), orb.orbitPeriodTicks(), orb.orbitPhaseDeg(),
			orb.rotationPeriodTicks(), orb.rotationPhaseDeg(),
			atmoColor, atmoStrength, hasClouds, cloudLayers, gMult, airMult, hazard, vis, nether, gas, sun
		)
	));

	private static DataResult<Integer> parseHexColor(String raw) {
		String s = raw.trim();
		if (s.startsWith("#")) {
			s = s.substring(1);
		} else if (s.startsWith("0x") || s.startsWith("0X")) {
			s = s.substring(2);
		}
		try {
			return DataResult.success(Integer.parseUnsignedInt(s, 16) & 0xFFFFFF);
		} catch (NumberFormatException e) {
			return DataResult.error(() -> "Invalid hex color: " + raw);
		}
	}
}
