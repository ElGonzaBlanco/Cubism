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
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Reader;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Registry of all cube planets connected by {@code cubism:space}, their interplanetary coordinates,
 * adaptive orbital transition radii (hysteresis), and atmospheric/physics metadata.
 */
public final class PlanetRegistry {
	private static final Logger LOGGER = LoggerFactory.getLogger("cubism");
	public static final String PLANETS_FOLDER = "cubism/planets";
	public static final double HYSTERESIS_BAND = 50.0;
	public static final double MIN_EXIT_RADIUS = 420.0;
	public static final double EXOSPHERE_EXIT_MARGIN = 50.0;
	public static final double EXIT_RADIUS_SCALE = 1.4;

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
		double centerX,
		double centerY,
		double centerZ,
		int radius,
		int edgeRounding,
		double exitRadius,
		double entryRadius,
		int atmosphereColor,
		float atmosphereStrength,
		boolean nether,
		boolean hasClouds,
		int diameterChunks,
		int deepslateDepth,
		int coreDepth,
		float gravityMultiplier,
		float airDensityMultiplier,
		PlanetHazard hazard,
		boolean visibleFromSpace,
		boolean gasGiant
	) {
		public static final StreamCodec<ByteBuf, PlanetEntry> CODEC = new StreamCodec<>() {
			@Override
			public PlanetEntry decode(ByteBuf buf) {
				return new PlanetEntry(
					ResourceKey.create(Registries.DIMENSION, ResourceLocation.STREAM_CODEC.decode(buf)),
					buf.readDouble(), buf.readDouble(), buf.readDouble(),
					ByteBufCodecs.VAR_INT.decode(buf), ByteBufCodecs.VAR_INT.decode(buf),
					buf.readDouble(), buf.readDouble(),
					buf.readInt(), buf.readFloat(), buf.readBoolean(), buf.readBoolean(),
					ByteBufCodecs.VAR_INT.decode(buf), ByteBufCodecs.VAR_INT.decode(buf), ByteBufCodecs.VAR_INT.decode(buf),
					buf.readFloat(), buf.readFloat(),
					PlanetHazard.byOrdinal(ByteBufCodecs.VAR_INT.decode(buf)),
					buf.readBoolean(), buf.readBoolean()
				);
			}

			@Override
			public void encode(ByteBuf buf, PlanetEntry entry) {
				ResourceLocation.STREAM_CODEC.encode(buf, entry.dimension().location());
				buf.writeDouble(entry.centerX());
				buf.writeDouble(entry.centerY());
				buf.writeDouble(entry.centerZ());
				ByteBufCodecs.VAR_INT.encode(buf, entry.radius());
				ByteBufCodecs.VAR_INT.encode(buf, entry.edgeRounding());
				buf.writeDouble(entry.exitRadius());
				buf.writeDouble(entry.entryRadius());
				buf.writeInt(entry.atmosphereColor());
				buf.writeFloat(entry.atmosphereStrength());
				buf.writeBoolean(entry.nether());
				buf.writeBoolean(entry.hasClouds());
				ByteBufCodecs.VAR_INT.encode(buf, entry.diameterChunks());
				ByteBufCodecs.VAR_INT.encode(buf, entry.deepslateDepth());
				ByteBufCodecs.VAR_INT.encode(buf, entry.coreDepth());
				buf.writeFloat(entry.gravityMultiplier());
				buf.writeFloat(entry.airDensityMultiplier());
				ByteBufCodecs.VAR_INT.encode(buf, entry.hazard().ordinal());
				buf.writeBoolean(entry.visibleFromSpace());
				buf.writeBoolean(entry.gasGiant());
			}
		};

		public Vec3 center() {
			return new Vec3(this.centerX, this.centerY, this.centerZ);
		}

		public double distanceToSqr(double x, double y, double z) {
			double dx = x - this.centerX;
			double dy = y - this.centerY;
			double dz = z - this.centerZ;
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
		int extraIndex = 2;
		for (Map.Entry<ResourceKey<Level>, SeamLayout> e : SeamLayout.serverLevels().entrySet()) {
			ResourceKey<Level> dim = e.getKey();
			SeamLayout layout = e.getValue();
			double exitRadius = Math.max(MIN_EXIT_RADIUS, layout.gravity.exosphereRadius() + EXOSPHERE_EXIT_MARGIN) * EXIT_RADIUS_SCALE;
			double entryRadius = exitRadius - HYSTERESIS_BAND;
			int diameterChunks = Math.max(7, (layout.radius * 2) / 16);
			int deepslateDepth = layout.deepslateDepth;
			int coreDepth = layout.coreDepth;

			PlanetDefinition def = DEFINITIONS.get(dim);
			double cx;
			double cy;
			double cz;
			int atmoColor;
			float atmoStrength;
			boolean nether;
			boolean hasClouds;
			float gravityMultiplier;
			float airDensityMultiplier;
			PlanetHazard hazard;
			boolean visibleFromSpace;
			boolean gasGiant;

			if (def != null) {
				cx = def.center().x;
				cy = def.center().y;
				cz = def.center().z;
				atmoColor = def.atmosphereColor();
				atmoStrength = def.atmosphereStrength();
				nether = layout.nether || def.netherStyle();
				hasClouds = def.hasClouds();
				gravityMultiplier = def.gravityMultiplier();
				airDensityMultiplier = def.airDensityMultiplier();
				hazard = def.hazard();
				visibleFromSpace = def.visibleFromSpace();
				gasGiant = def.gasGiant();
			} else {
				if (dim.equals(Level.OVERWORLD)) {
					cx = 0.0;
					cy = 0.0;
					cz = 0.0;
					atmoColor = 0x73A6FF;
					atmoStrength = 0.60F;
				} else if (dim.equals(Level.NETHER)) {
					cx = 3000.0;
					cy = 150.0;
					cz = 0.0;
					atmoColor = 0x9E1B1B;
					atmoStrength = 0.55F;
				} else {
					cx = extraIndex * 3000.0;
					cy = 0.0;
					cz = 0.0;
					extraIndex++;
					atmoColor = 0x88CCFF;
					atmoStrength = 0.50F;
				}
				nether = layout.nether;
				hasClouds = !nether && atmoStrength > 0.0F;
				gravityMultiplier = 1.0F;
				airDensityMultiplier = 1.0F;
				hazard = PlanetHazard.NONE;
				visibleFromSpace = true;
				gasGiant = false;
			}

			SERVER_PLANETS.put(dim, new PlanetEntry(
				dim, cx, cy, cz, layout.radius, layout.edgeRounding(),
				exitRadius, entryRadius, atmoColor, atmoStrength, nether, hasClouds,
				diameterChunks, deepslateDepth, coreDepth,
				gravityMultiplier, airDensityMultiplier, hazard, visibleFromSpace, gasGiant
			));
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

	public static synchronized @Nullable PlanetEntry closest(double x, double y, double z, boolean client) {
		Map<ResourceKey<Level>, PlanetEntry> map = client ? CLIENT_PLANETS : SERVER_PLANETS;
		PlanetEntry best = null;
		double bestDistSqr = Double.POSITIVE_INFINITY;
		for (PlanetEntry entry : map.values()) {
			double d2 = entry.distanceToSqr(x, y, z);
			if (d2 < bestDistSqr) {
				bestDistSqr = d2;
				best = entry;
			}
		}
		return best;
	}
}
