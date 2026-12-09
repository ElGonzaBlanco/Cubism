package dev.cubism.space;

import dev.cubism.CubismMod;
import dev.cubism.cube.SeamLayout;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Registry of all cube planets connected by {@code cubism:space}, their interplanetary coordinates,
 * adaptive orbital transition radii (hysteresis), and atmospheric rendering metadata.
 */
public final class PlanetRegistry {
	public static final double HYSTERESIS_BAND = 50.0;
	public static final double MIN_EXIT_RADIUS = 600.0;
	public static final double EXOSPHERE_EXIT_MARGIN = 120.0;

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
		boolean hasClouds
	) {
		public static final StreamCodec<ByteBuf, PlanetEntry> CODEC = new StreamCodec<>() {
			@Override
			public PlanetEntry decode(ByteBuf buf) {
				return new PlanetEntry(
					ResourceKey.create(Registries.DIMENSION, net.minecraft.resources.ResourceLocation.STREAM_CODEC.decode(buf)),
					buf.readDouble(), buf.readDouble(), buf.readDouble(),
					ByteBufCodecs.VAR_INT.decode(buf), ByteBufCodecs.VAR_INT.decode(buf),
					buf.readDouble(), buf.readDouble(),
					buf.readInt(), buf.readFloat(), buf.readBoolean(), buf.readBoolean()
				);
			}

			@Override
			public void encode(ByteBuf buf, PlanetEntry entry) {
				net.minecraft.resources.ResourceLocation.STREAM_CODEC.encode(buf, entry.dimension().location());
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

	private static final Map<ResourceKey<Level>, PlanetEntry> SERVER_PLANETS = new LinkedHashMap<>();
	private static final Map<ResourceKey<Level>, PlanetEntry> CLIENT_PLANETS = new LinkedHashMap<>();

	private PlanetRegistry() {}

	public static boolean isSpace(@Nullable Level level) {
		return level != null && level.dimension().equals(CubismMod.SPACE_DIMENSION);
	}

	public static synchronized void rebuildFromServer() {
		SERVER_PLANETS.clear();
		int extraIndex = 2;
		for (Map.Entry<ResourceKey<Level>, SeamLayout> e : SeamLayout.serverLevels().entrySet()) {
			ResourceKey<Level> dim = e.getKey();
			SeamLayout layout = e.getValue();
			double exitRadius = Math.max(MIN_EXIT_RADIUS, layout.gravity.exosphereRadius() + EXOSPHERE_EXIT_MARGIN);
			double entryRadius = exitRadius - HYSTERESIS_BAND;
			double cx;
			double cy;
			double cz;
			int atmoColor;
			float atmoStrength;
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
				atmoColor = 0xFF5522;
				atmoStrength = 0.55F;
			} else {
				cx = extraIndex * 3000.0;
				cy = 0.0;
				cz = 0.0;
				extraIndex++;
				atmoColor = 0x88CCFF;
				atmoStrength = 0.50F;
			}
			SERVER_PLANETS.put(dim, new PlanetEntry(
				dim, cx, cy, cz, layout.radius, layout.edgeRounding(),
				exitRadius, entryRadius, atmoColor, atmoStrength, layout.nether, atmoStrength > 0.0F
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
