package dev.cubism.space;

import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Shared deterministic Solar Main Asteroid Belt placement and shape math used by both {@code SpaceChunkGenerator}
 * (server) and {@code AsteroidRingView} (client skybox), ensuring skybox asteroids match real voxel asteroids 1:1
 * in a ring lying on the shared inclined solar-system ecliptic plane between the Overworld and the Freezing Planet.
 */
public final class AsteroidBeltLayout {
	public static final double R_INNER = 5600.0;
	public static final double R_OUTER = 6800.0;
	public static final int CELL_SIZE = 56;
	public static final int BELT_MAX_Y = 40;
	public static final int MAX_ASTEROID_RADIUS = 13;
	public static final int GRID_MAX_XZ = 122; // ceil((6800 + 20) / 56)

	public record AsteroidCell(double ax, double ay, double az, double radius) {}

	private AsteroidBeltLayout() {}

	/** Samples a belt grid cell in flat ecliptic coordinates and transforms its center into inclined {@code cubism:space}. */
	public static @Nullable AsteroidCell sampleCell(long beltSeed, int gx, int gy, int gz) {
		long s = mix64(beltSeed ^ (gx * 0x9E3779B97F4A7C15L) ^ (gy * 0xBF58476D1CE4E5B9L) ^ (gz * 0x94D049BB133111EBL));
		float chance = nextFloat(s);
		if (chance >= 0.14F) {
			return null;
		}
		s = mix64(s);
		double jx = nextDouble(s) - 0.5;
		s = mix64(s);
		double jy = nextDouble(s) - 0.5;
		s = mix64(s);
		double jz = nextDouble(s) - 0.5;
		s = mix64(s);
		double jr = nextDouble(s);

		double bx = gx * (double) CELL_SIZE + (CELL_SIZE * 0.5) + jx * 22.0;
		double by = gy * 28.0 + jy * 20.0;
		double bz = gz * (double) CELL_SIZE + (CELL_SIZE * 0.5) + jz * 22.0;

		double ad = Math.hypot(bx, bz);
		if (ad < R_INNER || ad > R_OUTER || by < -BELT_MAX_Y + 8.0 || by > BELT_MAX_Y - 8.0) {
			return null;
		}
		Vec3 tilted = SolarSystem.eclipticToSpace(bx, by, bz);
		double radius = 5.0 + jr * 8.0;
		return new AsteroidCell(tilted.x, tilted.y, tilted.z, radius);
	}

	public static boolean isInside(AsteroidCell cell, double x, double y, double z) {
		double dx = x - cell.ax();
		double dy = y - cell.ay();
		double dz = z - cell.az();
		double rSq = dx * dx + dy * dy + dz * dz;
		double bound = cell.radius() + 4.0;
		if (rSq > bound * bound) {
			return false;
		}
		double n = Math.sin(dx * 0.27 + cell.ax() * 0.13) * Math.cos(dy * 0.31 + cell.ay() * 0.17) * Math.sin(dz * 0.29 + cell.az() * 0.11)
			+ 0.5 * Math.sin(dx * 0.61 - dz * 0.53) * Math.cos(dy * 0.57 + dx * 0.41)
			+ 0.25 * Math.cos((dx + dy + dz) * 1.13);
		double effectiveR = cell.radius() * (1.0 + 0.22 * n);
		return rSq <= effectiveR * effectiveR;
	}

	private static long mix64(long z) {
		z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
		z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
		return z ^ (z >>> 31);
	}

	private static float nextFloat(long z) {
		return ((int) (z >>> 40)) / (float) (1 << 24);
	}

	private static double nextDouble(long z) {
		return (z >>> 11) * (1.0 / (1L << 53));
	}
}
