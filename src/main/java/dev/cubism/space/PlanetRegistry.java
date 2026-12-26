package dev.cubism.space;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import dev.cubism.CubismMod;
import dev.cubism.cube.SeamLayout;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3d;
import org.joml.Matrix3f;
import org.joml.Quaterniond;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Reader;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Registry of all cube celestial bodies in {@code cubism:space} (the central visitable Sun and all planets
 * orbiting on the shared inclined ecliptic plane), their orbital parameters, axial spin periods, adaptive
 * orbital transition radii (hysteresis), and atmospheric/physics metadata.
 */
public final class PlanetRegistry {
	private static final Logger LOGGER = LoggerFactory.getLogger("cubism");
	public static final String PLANETS_FOLDER = "cubism/planets";
	public static final double HYSTERESIS_BAND = 50.0;
	public static final double MIN_EXIT_RADIUS = 420.0;
	public static final double EXOSPHERE_EXIT_MARGIN = 50.0;
	public static final double EXIT_RADIUS_SCALE = 1.0;
	private static final double MIN_ORBIT_GAP = 80.0;

	public enum PlanetHazard implements StringRepresentable {
		NONE("none"),
		VACUUM("vacuum"),
		COLD("cold"),
		RADIATION("radiation");

		public static final Codec<PlanetHazard> CODEC = StringRepresentable.fromEnum(PlanetHazard::values);

		private final String serializedName;

		PlanetHazard(String serializedName) {
			this.serializedName = serializedName;
		}

		@Override
		public String getSerializedName() {
			return this.serializedName;
		}

		public static PlanetHazard byOrdinal(int ordinal) {
			PlanetHazard[] values = values();
			return ordinal >= 0 && ordinal < values.length ? values[ordinal] : NONE;
		}
	}

	public record PlanetEntry(
		ResourceKey<Level> dimension,
		double orbitRadius,
		double orbitY,
		double orbitPeriodTicks,
		double orbitPhaseDeg,
		double rotationPeriodTicks,
		double rotationPhaseDeg,
		int radius,
		int edgeRounding,
		double exitRadius,
		double entryRadius,
		int atmosphereColor,
		float atmosphereStrength,
		boolean nether,
		boolean hasClouds,
		int cloudLayers,
		int diameterChunks,
		int deepslateDepth,
		int coreDepth,
		float gravityMultiplier,
		float airDensityMultiplier,
		PlanetHazard hazard,
		boolean visibleFromSpace,
		boolean gasGiant,
		boolean sun
	) {
		public static final StreamCodec<ByteBuf, PlanetEntry> CODEC = new StreamCodec<>() {
			@Override
			public PlanetEntry decode(ByteBuf buf) {
				return new PlanetEntry(
					ResourceKey.create(Registries.DIMENSION, ResourceLocation.STREAM_CODEC.decode(buf)),
					buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(),
					buf.readDouble(), buf.readDouble(),
					ByteBufCodecs.VAR_INT.decode(buf), ByteBufCodecs.VAR_INT.decode(buf),
					buf.readDouble(), buf.readDouble(),
					buf.readInt(), buf.readFloat(), buf.readBoolean(), buf.readBoolean(),
					ByteBufCodecs.VAR_INT.decode(buf),
					ByteBufCodecs.VAR_INT.decode(buf), ByteBufCodecs.VAR_INT.decode(buf), ByteBufCodecs.VAR_INT.decode(buf),
					buf.readFloat(), buf.readFloat(),
					PlanetHazard.byOrdinal(ByteBufCodecs.VAR_INT.decode(buf)),
					buf.readBoolean(), buf.readBoolean(), buf.readBoolean()
				);
			}

			@Override
			public void encode(ByteBuf buf, PlanetEntry entry) {
				ResourceLocation.STREAM_CODEC.encode(buf, entry.dimension().location());
				buf.writeDouble(entry.orbitRadius());
				buf.writeDouble(entry.orbitY());
				buf.writeDouble(entry.orbitPeriodTicks());
				buf.writeDouble(entry.orbitPhaseDeg());
				buf.writeDouble(entry.rotationPeriodTicks());
				buf.writeDouble(entry.rotationPhaseDeg());
				ByteBufCodecs.VAR_INT.encode(buf, entry.radius());
				ByteBufCodecs.VAR_INT.encode(buf, entry.edgeRounding());
				buf.writeDouble(entry.exitRadius());
				buf.writeDouble(entry.entryRadius());
				buf.writeInt(entry.atmosphereColor());
				buf.writeFloat(entry.atmosphereStrength());
				buf.writeBoolean(entry.nether());
				buf.writeBoolean(entry.hasClouds());
				ByteBufCodecs.VAR_INT.encode(buf, entry.cloudLayers());
				ByteBufCodecs.VAR_INT.encode(buf, entry.diameterChunks());
				ByteBufCodecs.VAR_INT.encode(buf, entry.deepslateDepth());
				ByteBufCodecs.VAR_INT.encode(buf, entry.coreDepth());
				buf.writeFloat(entry.gravityMultiplier());
				buf.writeFloat(entry.airDensityMultiplier());
				ByteBufCodecs.VAR_INT.encode(buf, entry.hazard().ordinal());
				buf.writeBoolean(entry.visibleFromSpace());
				buf.writeBoolean(entry.gasGiant());
				buf.writeBoolean(entry.sun());
			}
		};

		public double orbitAngleAt(double worldTicks) {
			double base = Math.toRadians(this.orbitPhaseDeg);
			if (this.sun || this.orbitPeriodTicks <= 0.0) {
				return base;
			}
			return base + (2.0 * Math.PI) * (worldTicks / this.orbitPeriodTicks);
		}

		/** Live position in {@code cubism:space} at {@code worldTicks} on the shared inclined ecliptic plane. */
		public Vec3 positionAt(double worldTicks) {
			if (this.sun || this.orbitRadius <= 0.0) {
				return SolarSystem.SUN_CENTER;
			}
			double a = this.orbitAngleAt(worldTicks);
			Vec3 tilted = SolarSystem.eclipticToSpace(
				this.orbitRadius * Math.cos(a),
				this.orbitY,
				this.orbitRadius * Math.sin(a)
			);
			return SolarSystem.SUN_CENTER.add(tilted);
		}

		/** Orbital velocity in blocks/tick along the inclined ecliptic tangent. */
		public Vec3 orbitalVelocityPerTick(double worldTicks) {
			if (this.sun || this.orbitPeriodTicks <= 0.0 || this.orbitRadius <= 0.0) {
				return Vec3.ZERO;
			}
			double omega = (2.0 * Math.PI) / this.orbitPeriodTicks;
			double a = this.orbitAngleAt(worldTicks);
			return SolarSystem.eclipticToSpace(
				-this.orbitRadius * omega * Math.sin(a),
				0.0,
				this.orbitRadius * omega * Math.cos(a)
			);
		}

		/** Planet-local solar clock ticks scaled by {@link #rotationPeriodTicks} (equals raw ticks on Overworld). */
		public double effectiveDayTicks(double worldTicks) {
			double period = this.rotationPeriodTicks > 1.0 ? this.rotationPeriodTicks : SolarSystem.DAY_TICKS;
			double scaled = Math.abs(period - SolarSystem.DAY_TICKS) < 1.0E-6
				? worldTicks
				: worldTicks * (SolarSystem.DAY_TICKS / period);
			return this.rotationPhaseDeg == 0.0
				? scaled
				: scaled + (this.rotationPhaseDeg / 360.0) * SolarSystem.DAY_TICKS;
		}

		public double solarDayPhaseAt(double worldTicks) {
			return ((this.effectiveDayTicks(worldTicks) - SolarSystem.NOON_TICKS) / SolarSystem.DAY_TICKS) * (2.0 * Math.PI);
		}

		/** Rotation matrix mapping Planet Cube Frame -> Solar System Frame at {@code worldTicks}. */
		public Matrix3d orientationAt(double worldTicks) {
			return this.sun
				? SolarSystem.sunToSpaceMatrix(worldTicks)
				: SolarSystem.planetToSpaceMatrix(this.orbitAngleAt(worldTicks), this.solarDayPhaseAt(worldTicks));
		}

		public Matrix3f orientationAtF(double worldTicks) {
			return this.sun
				? SolarSystem.sunToSpaceMatrixF(worldTicks)
				: SolarSystem.planetToSpaceMatrixF(this.orbitAngleAt(worldTicks), this.solarDayPhaseAt(worldTicks));
		}

		public Quaterniond quaternionAt(double worldTicks) {
			return this.sun
				? SolarSystem.sunToSpaceQuat(worldTicks)
				: SolarSystem.planetToSpaceQuat(this.orbitAngleAt(worldTicks), this.solarDayPhaseAt(worldTicks));
		}

		public double distanceToSqr(double x, double y, double z, double worldTicks) {
			Vec3 p = this.positionAt(worldTicks);
			double dx = x - p.x;
			double dy = y - p.y;
			double dz = z - p.z;
			return dx * dx + dy * dy + dz * dz;
		}
	}

	private static final Map<ResourceKey<Level>, PlanetDefinition> DEFINITIONS = new LinkedHashMap<>();
	private static final Map<ResourceKey<Level>, PlanetEntry> SERVER_PLANETS = new LinkedHashMap<>();
	private static final Map<ResourceKey<Level>, PlanetEntry> CLIENT_PLANETS = new LinkedHashMap<>();

	private PlanetRegistry() {}

	public static boolean isSpace(@Nullable Level level) {
		return level != null && level.dimension().equals(CubismMod.SPACE_DIMENSION);
	}

	public static synchronized void loadDefinitions(ResourceManager resourceManager) {
		DEFINITIONS.clear();
		Map<ResourceLocation, Resource> resources = resourceManager.listResources(
			PLANETS_FOLDER,
			id -> id.getPath().toLowerCase(Locale.ROOT).endsWith(".json")
		);
		for (Map.Entry<ResourceLocation, Resource> entry : resources.entrySet()) {
			ResourceLocation id = entry.getKey();
			try (Reader reader = entry.getValue().openAsReader()) {
				JsonElement json = JsonParser.parseReader(reader);
				PlanetDefinition.CODEC.parse(JsonOps.INSTANCE, json)
					.resultOrPartial(err -> LOGGER.error("Failed to parse planet definition {}: {}", id, err))
					.ifPresent(def -> DEFINITIONS.put(def.dimension(), def));
			} catch (Exception e) {
				LOGGER.error("Failed to read planet definition {}", id, e);
			}
		}
	}

	public static synchronized void rebuildFromServer() {
		SERVER_PLANETS.clear();
		int extraIndex = 0;
		List<PlanetEntry> built = new ArrayList<>();
		for (Map.Entry<ResourceKey<Level>, SeamLayout> e : SeamLayout.serverLevels().entrySet()) {
			ResourceKey<Level> dim = e.getKey();
			SeamLayout layout = e.getValue();
			double exitRadius = Math.max(MIN_EXIT_RADIUS, layout.gravity.exosphereRadius() + EXOSPHERE_EXIT_MARGIN) * EXIT_RADIUS_SCALE;
			double entryRadius = exitRadius - HYSTERESIS_BAND;
			int diameterChunks = Math.max(7, (layout.radius * 2) / 16);
			int deepslateDepth = layout.deepslateDepth;
			int coreDepth = layout.coreDepth;

			PlanetDefinition def = DEFINITIONS.get(dim);
			double orbitRadius;
			double orbitY;
			double orbitPeriodTicks;
			double orbitPhaseDeg;
			double rotationPeriodTicks;
			double rotationPhaseDeg;
			int atmoColor;
			float atmoStrength;
			boolean nether;
			boolean hasClouds;
			int cloudLayers;
			float gravityMultiplier;
			float airDensityMultiplier;
			PlanetHazard hazard;
			boolean visibleFromSpace;
			boolean gasGiant;
			boolean sun;

			if (def != null) {
				sun = def.sun();
				if (sun) {
					orbitRadius = 0.0;
				} else {
					orbitRadius = def.orbitRadius() > 0.0 ? def.orbitRadius() : Math.hypot(def.center().x, def.center().z);
					if (orbitRadius <= 0.0) {
						orbitRadius = dim.equals(Level.OVERWORLD) ? 4550.0 : dim.equals(Level.NETHER) ? 1650.0 : 8000.0 + extraIndex++ * 2000.0;
					}
				}
				orbitY = def.orbitY();
				orbitPeriodTicks = def.orbitPeriodTicks();
				orbitPhaseDeg = def.orbitPhaseDeg();
				rotationPeriodTicks = def.rotationPeriodTicks() > 1.0 ? def.rotationPeriodTicks() : SolarSystem.DAY_TICKS;
				rotationPhaseDeg = def.rotationPhaseDeg();
				atmoColor = def.atmosphereColor();
				atmoStrength = def.atmosphereStrength();
				nether = layout.nether || def.netherStyle();
				hasClouds = def.hasClouds();
				cloudLayers = hasClouds ? Math.max(1, def.cloudLayers()) : 0;
				gravityMultiplier = def.gravityMultiplier();
				airDensityMultiplier = def.airDensityMultiplier();
				hazard = def.hazard();
				visibleFromSpace = def.visibleFromSpace();
				gasGiant = def.gasGiant();
			} else {
				orbitY = 0.0;
				rotationPhaseDeg = 0.0;
				sun = dim.equals(CubismMod.SUN_DIMENSION);
				if (sun) {
					orbitRadius = 0.0;
					orbitPeriodTicks = 0.0;
					orbitPhaseDeg = 0.0;
					rotationPeriodTicks = SolarSystem.SUN_ROTATION_PERIOD_TICKS;
					atmoColor = 0xFFAE38;
					atmoStrength = 0.85F;
				} else if (dim.equals(Level.OVERWORLD)) {
					orbitRadius = 4550.0;
					orbitPeriodTicks = 288000.0;
					orbitPhaseDeg = 0.0;
					rotationPeriodTicks = 24000.0;
					atmoColor = 0x73A6FF;
					atmoStrength = 0.65F;
				} else if (dim.equals(Level.NETHER)) {
					orbitRadius = 1650.0;
					orbitPeriodTicks = 120000.0;
					orbitPhaseDeg = 40.0;
					rotationPeriodTicks = 48000.0;
					atmoColor = 0x9E1B1B;
					atmoStrength = 0.55F;
				} else {
					orbitRadius = 8000.0 + extraIndex * 2000.0;
					orbitPeriodTicks = 640000.0 + extraIndex * 288000.0;
					orbitPhaseDeg = 135.0 + extraIndex * 110.0;
					rotationPeriodTicks = 24000.0;
					extraIndex++;
					atmoColor = 0x88CCFF;
					atmoStrength = 0.55F;
				}
				nether = layout.nether;
				hasClouds = !nether && !sun && atmoStrength > 0.0F;
				cloudLayers = hasClouds ? 2 : 0;
				gravityMultiplier = sun ? 1.4F : 1.0F;
				airDensityMultiplier = sun ? 0.5F : 1.0F;
				hazard = PlanetHazard.NONE;
				visibleFromSpace = true;
				gasGiant = false;
			}

			built.add(new PlanetEntry(
				dim, orbitRadius, orbitY, orbitPeriodTicks, orbitPhaseDeg, rotationPeriodTicks, rotationPhaseDeg,
				layout.radius, layout.edgeRounding(),
				exitRadius, entryRadius, atmoColor, atmoStrength, nether, hasClouds, cloudLayers,
				diameterChunks, deepslateDepth, coreDepth,
				gravityMultiplier, airDensityMultiplier, hazard, visibleFromSpace, gasGiant, sun
			));
		}

		// Pin the central Sun at (0, 0, 0) and guarantee every orbiting planet's envelope clears the Sun and inner neighbors.
		built.sort(Comparator.comparingDouble(PlanetEntry::orbitRadius));
		double minClearOuter = SolarSystem.SUN_RADIUS + MIN_ORBIT_GAP;
		for (PlanetEntry p : built) {
			if (p.sun()) {
				SERVER_PLANETS.put(p.dimension(), p);
				minClearOuter = Math.max(minClearOuter, p.exitRadius() + MIN_ORBIT_GAP);
				continue;
			}
			double minAllowed = minClearOuter + p.exitRadius();
			double r = Math.max(p.orbitRadius(), minAllowed);
			minClearOuter = r + p.exitRadius() + MIN_ORBIT_GAP;
			PlanetEntry adjusted = r == p.orbitRadius() ? p : new PlanetEntry(
				p.dimension(), r, p.orbitY(), p.orbitPeriodTicks(), p.orbitPhaseDeg(), p.rotationPeriodTicks(), p.rotationPhaseDeg(),
				p.radius(), p.edgeRounding(), p.exitRadius(), p.entryRadius(), p.atmosphereColor(), p.atmosphereStrength(),
				p.nether(), p.hasClouds(), p.cloudLayers(), p.diameterChunks(), p.deepslateDepth(), p.coreDepth(),
				p.gravityMultiplier(), p.airDensityMultiplier(), p.hazard(), p.visibleFromSpace(), p.gasGiant(), p.sun()
			);
			SERVER_PLANETS.put(adjusted.dimension(), adjusted);
		}
	}

	public static synchronized void setClient(List<PlanetEntry> entries) {
		CLIENT_PLANETS.clear();
		for (PlanetEntry entry : entries) {
			CLIENT_PLANETS.put(entry.dimension(), entry);
		}
	}

	public static synchronized void clear() {
		SERVER_PLANETS.clear();
		CLIENT_PLANETS.clear();
	}

	public static synchronized List<PlanetEntry> all(boolean client) {
		Collection<PlanetEntry> values = client ? CLIENT_PLANETS.values() : SERVER_PLANETS.values();
		return List.copyOf(values);
	}

	public static synchronized @Nullable PlanetEntry byDimension(ResourceKey<Level> dim, boolean client) {
		return (client ? CLIENT_PLANETS : SERVER_PLANETS).get(dim);
	}

	/** Returns the central visitable Sun entry, if registered. */
	public static synchronized @Nullable PlanetEntry sun(boolean client) {
		Map<ResourceKey<Level>, PlanetEntry> map = client ? CLIENT_PLANETS : SERVER_PLANETS;
		for (PlanetEntry entry : map.values()) {
			if (entry.sun()) {
				return entry;
			}
		}
		return null;
	}

	public static synchronized @Nullable PlanetEntry closest(double x, double y, double z, double worldTicks, boolean client) {
		Map<ResourceKey<Level>, PlanetEntry> map = client ? CLIENT_PLANETS : SERVER_PLANETS;
		PlanetEntry best = null;
		double bestDistSqr = Double.POSITIVE_INFINITY;
		for (PlanetEntry entry : map.values()) {
			double d2 = entry.distanceToSqr(x, y, z, worldTicks);
			if (d2 < bestDistSqr) {
				bestDistSqr = d2;
				best = entry;
			}
		}
		return best;
	}
}
