package dev.cubism.space;

import net.minecraft.util.Mth;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3d;
import org.joml.Matrix3f;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * Deterministic solar-system kinematics shared by server and client.
 * The central visitable Sun sits at {@link #SUN_CENTER}; all planets and the Solar Main Asteroid Belt share
 * a common inclined ecliptic plane tilted by {@link #ECLIPTIC_TILT_DEG} degrees around the X axis while each
 * orbiting planet spins around its cube diagonal {@code (1, 1, 1)/sqrt(3)} aligned to the ecliptic pole so
 * surface day/night matches the live direction to the central Sun.
 */
public final class SolarSystem {
	public static final Vec3 SUN_CENTER = Vec3.ZERO;
	public static final double SUN_RADIUS = 224.0;
	public static final double SUN_ROTATION_PERIOD_TICKS = 120000.0;
	/** Shared inclination of the solar-system ecliptic plane (planets and asteroid belt) in degrees. */
	public static final double ECLIPTIC_TILT_DEG = 8.0;
	public static final double ECLIPTIC_TILT_RAD = Math.toRadians(ECLIPTIC_TILT_DEG);
	public static final double ECLIPTIC_COS = Math.cos(ECLIPTIC_TILT_RAD);
	public static final double ECLIPTIC_SIN = Math.sin(ECLIPTIC_TILT_RAD);

	public static final double DAY_TICKS = 24000.0;
	public static final double NOON_TICKS = 6000.0;

	// Cube diagonal basis matching CubeTime: V x AXIS = U (right-handed, det = +1).
	private static final double INV_SQRT2 = 1.0 / Math.sqrt(2.0);
	private static final double INV_SQRT3 = 1.0 / Math.sqrt(3.0);
	private static final double INV_SQRT6 = 1.0 / Math.sqrt(6.0);

	/** Maps flat ecliptic coordinates -> inclined {@code cubism:space} coordinates (rotationX by {@link #ECLIPTIC_TILT_RAD}). */
	private static final Matrix3d ECLIPTIC_ROT = new Matrix3d().rotationX(ECLIPTIC_TILT_RAD);

	/** Maps Planet Cube Frame -> Solar Base Frame (V -> +X, AXIS -> +Y, U -> +Z). */
	private static final Matrix3d Q_DIAG = new Matrix3d()
		.setRow(0, -INV_SQRT2, 0.0, INV_SQRT2)
		.setRow(1, INV_SQRT3, INV_SQRT3, INV_SQRT3)
		.setRow(2, -INV_SQRT6, 2.0 * INV_SQRT6, -INV_SQRT6);

	private SolarSystem() {}

	/** Transforms a point or vector from the flat ecliptic plane into the inclined {@code cubism:space} frame. */
	public static Vec3 eclipticToSpace(double x, double y, double z) {
		return new Vec3(
			x,
			y * ECLIPTIC_COS - z * ECLIPTIC_SIN,
			y * ECLIPTIC_SIN + z * ECLIPTIC_COS
		);
	}

	/** Transforms a point or vector from inclined {@code cubism:space} back into the flat ecliptic plane. */
	public static Vec3 spaceToEcliptic(double x, double y, double z) {
		return new Vec3(
			x,
			y * ECLIPTIC_COS + z * ECLIPTIC_SIN,
			-y * ECLIPTIC_SIN + z * ECLIPTIC_COS
		);
	}

	/** Unforced world day-time ticks (identical across all dimensions on server and client). */
	public static double worldTicks(Level level, float partialTicks) {
		long base = level.getLevelData().getDayTime();
		if (partialTicks != 0.0F
			&& level.getGameRules().getBoolean(GameRules.RULE_DAYLIGHT)
			&& level.tickRateManager().runsNormally()) {
			return base + (double) partialTicks;
		}
		return (double) base;
	}

	/** Unforced server/discrete world day-time ticks. */
	public static double worldTicks(Level level) {
		return (double) level.getLevelData().getDayTime();
	}

	/**
	 * Orientation matrix {@code R_P(t)} mapping Planet Cube Frame -> inclined Solar System Frame ({@code cubism:space}).
	 * Satisfies {@code R_P(t) * s_cube(t) = normalize(-C_P(t))} identically for every orbital angle and solar phase.
	 */
	public static Matrix3d planetToSpaceMatrix(double orbitAngleRad, double solarDayPhaseRad) {
		double spinPhi = -orbitAngleRad - solarDayPhaseRad - Math.PI * 0.5;
		return new Matrix3d(ECLIPTIC_ROT).rotateY(spinPhi).mul(Q_DIAG);
	}

	/** Slow axial rotation matrix mapping the central Sun's Cube Frame -> inclined Solar System Frame. */
	public static Matrix3d sunToSpaceMatrix(double worldTicks) {
		double sunSpin = (worldTicks / SUN_ROTATION_PERIOD_TICKS) * Math.PI * 2.0;
		return new Matrix3d(ECLIPTIC_ROT).rotateY(sunSpin);
	}

	public static Matrix3f sunToSpaceMatrixF(double worldTicks) {
		return toMatrix3f(sunToSpaceMatrix(worldTicks));
	}

	public static Quaterniond sunToSpaceQuat(double worldTicks) {
		return new Quaterniond().setFromNormalized(sunToSpaceMatrix(worldTicks));
	}

	public static Matrix3f planetToSpaceMatrixF(double orbitAngleRad, double solarDayPhaseRad) {
		return toMatrix3f(planetToSpaceMatrix(orbitAngleRad, solarDayPhaseRad));
	}

	private static Matrix3f toMatrix3f(Matrix3d m) {
		return new Matrix3f(
			(float) m.m00, (float) m.m01, (float) m.m02,
			(float) m.m10, (float) m.m11, (float) m.m12,
			(float) m.m20, (float) m.m21, (float) m.m22
		);
	}

	public static Quaterniond planetToSpaceQuat(double orbitAngleRad, double solarDayPhaseRad) {
		return new Quaterniond().setFromNormalized(planetToSpaceMatrix(orbitAngleRad, solarDayPhaseRad));
	}

	/** Direction from {@code worldPos} in {@code cubism:space} toward the central Sun at {@link #SUN_CENTER}. */
	public static Vector3f sunDirectionFrom(double x, double y, double z) {
		double dx = SUN_CENTER.x - x;
		double dy = SUN_CENTER.y - y;
		double dz = SUN_CENTER.z - z;
		double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
		if (len < 1.0E-4) {
			return new Vector3f(0.0F, 1.0F, 0.0F);
		}
		return new Vector3f((float) (dx / len), (float) (dy / len), (float) (dz / len));
	}

	/** Builds an orthonormal right-handed celestial basis with column 1 = {@code sunDir}. */
	public static Matrix3f celestialBasisFromSun(Vector3f sunDir) {
		Vector3f sun = new Vector3f(sunDir);
		if (sun.lengthSquared() < 1.0E-6F) {
			sun.set(0.0F, 1.0F, 0.0F);
		} else {
			sun.normalize();
		}
		Vector3f ref = Math.abs(sun.y) < 0.92F ? new Vector3f(0.0F, 1.0F, 0.0F) : new Vector3f(0.0F, 0.0F, 1.0F);
		Vector3f side = sun.cross(ref, new Vector3f()).normalize();
		Vector3f axis = side.cross(sun, new Vector3f()).normalize();
		// Columns: (side, sun, axis) -> side x sun = axis, right-handed!
		return new Matrix3f().setColumn(0, side).setColumn(1, sun).setColumn(2, axis);
	}

	public static Vec3 rotate(Matrix3d mat, Vec3 v) {
		Vector3d tmp = mat.transform(new Vector3d(v.x, v.y, v.z));
		return new Vec3(tmp.x, tmp.y, tmp.z);
	}

	public static Vec3 rotate(Quaterniond q, Vec3 v) {
		Vector3d tmp = q.transform(new Vector3d(v.x, v.y, v.z));
		return new Vec3(tmp.x, tmp.y, tmp.z);
	}

	/** Rotates Minecraft look angles {@code (yRot, xRot)} by {@code q}, returning {@code {newYRot, newXRot}}. */
	public static float[] rotateLook(Quaterniond q, float yRot, float xRot) {
		Vec3 fwd = Vec3.directionFromRotation(xRot, yRot);
		Vec3 turned = rotate(q, fwd);
		double len = turned.length();
		if (len < 1.0E-6) {
			return new float[] {yRot, xRot};
		}
		double nx = turned.x / len;
		double ny = Mth.clamp(turned.y / len, -1.0, 1.0);
		double nz = turned.z / len;
		float newYRot = (float) Math.toDegrees(Math.atan2(-nx, nz));
		float newXRot = Mth.clamp((float) Math.toDegrees(-Math.asin(ny)), -89.5F, 89.5F);
		return new float[] {newYRot, newXRot};
	}

	/** Current orbital year (1-indexed) for a planet with {@code orbitPeriodTicks}. */
	public static long yearNumber(double worldTicks, double orbitPeriodTicks) {
		if (orbitPeriodTicks <= 0.0) {
			return 1L;
		}
		return (long) Math.floor(Math.max(0.0, worldTicks) / orbitPeriodTicks) + 1L;
	}
}
