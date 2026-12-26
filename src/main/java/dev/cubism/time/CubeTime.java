package dev.cubism.time;

import dev.cubism.CubismMod;
import dev.cubism.cube.SeamLayout;
import dev.cubism.space.PlanetRegistry;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;

import java.util.function.Supplier;

/**
 * One sun for the whole cube. The cube turns once a day about its diagonal (1, 1, 1) under a fixed sun, so every face
 * gets the same day, shifted in time: noon on UP is 4000 ticks after noon on WEST, and DOWN has midnight then. Each
 * face samples the vanilla timelines at its own local time, so the sky, light, mobs and beds follow the local sun.
 * The sun of a face rises and sets at the vanilla times, but stands 54.7 degrees high at noon, not overhead.
 */
public final class CubeTime {
	public static final int DAY_TICKS = 24000;
	private static final int NOON = 6000;
	/**
	 * Over this many blocks before an edge, the local time blends toward the time of the neighbor face. It is half way
	 * at the diagonal, where the camera crosses, so the sky has no step there.
	 */
	public static final int EDGE_BLEND = 32;
	/** Local times closer than this share one sky darkening value per tick. */
	private static final int DARKEN_STEP = 20;

	// The sun moves from U toward V in the plane normal to the axis. U is where the sun stands at noon on UP.
	private static final double[] AXIS = {1.0 / Math.sqrt(3.0), 1.0 / Math.sqrt(3.0), 1.0 / Math.sqrt(3.0)};
	private static final double[] U = {-1.0 / Math.sqrt(6.0), 2.0 / Math.sqrt(6.0), -1.0 / Math.sqrt(6.0)};
	private static final double[] V = {-1.0 / Math.sqrt(2.0), 0.0, 1.0 / Math.sqrt(2.0)};

	private CubeTime() {}

	/**
	 * Ticks to add to the clock for the local time at a storage position. The time follows the direction of the rounded
	 * cube surface under the position, which is the face normal except near the edges.
	 */
	public static int offsetTicks(SeamLayout layout, double x, double y, double z) {
		int face = layout.regionOfX(Mth.floor(x));
		double inner = layout.radius - EDGE_BLEND;
		double ex = beyond(x - layout.offsetX(face) - 0.5, inner);
		double ey = beyond(y - layout.centerY - 0.5, inner);
		double ez = beyond(z - 0.5, inner);
		if (ex == 0.0 && ey == 0.0 && ez == 0.0) {
			ey = 1.0;
		}
		int[] m = layout.rotation(face);
		double nx = m[0] * ex + m[1] * ey + m[2] * ez;
		double ny = m[3] * ex + m[4] * ey + m[5] * ez;
		double nz = m[6] * ex + m[7] * ey + m[8] * ez;
		double phase = Math.atan2(nx * V[0] + ny * V[1] + nz * V[2], nx * U[0] + ny * U[1] + nz * U[2]);
		return (int) Math.round(-phase / (2.0 * Math.PI) * DAY_TICKS);
	}

	/**
	 * The direction of the rounded cube surface under a position, in the storage frame of the position's face. It is not
	 * normalized. The sun is above the horizon of a position exactly when it is on this side of the plane normal to it.
	 */
	public static double[] surfaceNormal(SeamLayout layout, double x, double y, double z) {
		int face = layout.regionOfX(Mth.floor(x));
		double inner = layout.radius - EDGE_BLEND;
		// The center of the cube is the center of a block, as in SeamLayout.crossingFace. From the block corner, the two
		// faces of an edge would put it half a block apart, a step of about 25 ticks at each crossing.
		double ex = beyond(x - layout.offsetX(face) - 0.5, inner);
		double ey = beyond(y - layout.centerY - 0.5, inner);
		double ez = beyond(z - 0.5, inner);
		if (ex == 0.0 && ey == 0.0 && ez == 0.0) {
			ey = 1.0;
		}
		return new double[] {ex, ey, ez};
	}

	private static double beyond(double value, double limit) {
		return value - Mth.clamp(value, -limit, limit);
	}

	/**
	 * The rotation from the sky frame of vanilla, where the sun is at +Y, into the storage frame of a face. The stars
	 * keep their place relative to the sun, and the moon is opposite to it.
	 */
	public static Matrix3f celestial(SeamLayout layout, int face, double ticks) {
		double[] sun = sunDirection(ticks);
		double[] side = new double[3];
		side[0] = sun[1] * AXIS[2] - sun[2] * AXIS[1];
		side[1] = sun[2] * AXIS[0] - sun[0] * AXIS[2];
		side[2] = sun[0] * AXIS[1] - sun[1] * AXIS[0];
		// A cube direction goes into the face frame with the transpose of the face rotation.
		int[] m = layout.rotation(face);
		Matrix3f result = new Matrix3f();
		for (int row = 0; row < 3; row++) {
			result.setRowColumn(row, 0, (float) (m[row] * side[0] + m[3 + row] * side[1] + m[6 + row] * side[2]));
			result.setRowColumn(row, 1, (float) (m[row] * sun[0] + m[3 + row] * sun[1] + m[6 + row] * sun[2]));
			result.setRowColumn(row, 2, (float) (m[row] * AXIS[0] + m[3 + row] * AXIS[1] + m[6 + row] * AXIS[2]));
		}
		return result;
	}

	/** Planet-local solar ticks scaled by the planet's axial rotation period (unchanged on Overworld). */
	public static double planetTicks(Level level, double rawWorldTicks) {
		PlanetRegistry.PlanetEntry entry = PlanetRegistry.byDimension(level.dimension(), level.isClientSide());
		return entry != null ? entry.effectiveDayTicks(rawWorldTicks) : rawWorldTicks;
	}

	/** The direction from the cube toward the sun at a clock time, in cube coordinates. */
	public static double[] sunDirection(double ticks) {
		double angle = (ticks - NOON) / DAY_TICKS * 2.0 * Math.PI;
		double[] sun = new double[3];
		for (int i = 0; i < 3; i++) {
			sun[i] = Math.cos(angle) * U[i] + Math.sin(angle) * V[i];
		}
		return sun;
	}

	/** Ticks until the next local morning at a position, when sleepers wake. */
	public static int ticksToMorning(SeamLayout layout, long clockTicks, Vec3 pos) {
		return Math.floorMod(-(clockTicks + offsetTicks(layout, pos.x, pos.y, pos.z)), DAY_TICKS);
	}

	/** Initializes {@link State} on the level if it uses a cube overworld or sky-lit non-fixed-time dimension type. */
	public static void init(Level level) {
		if (CubismMod.isCubeOverworld(level.dimensionTypeRegistration())
			|| (level.dimensionType().hasSkyLight() && !level.dimensionType().hasFixedTime())) {
			((CubeTimeLevel) level).cubism$setCubeTime(new State(level));
		}
	}

	/** Runs an action with the sky darkening of the level at the local time of a position. */
	public static void at(Level level, double x, double y, double z, Runnable action) {
		at(level, x, y, z, () -> {
			action.run();
			return null;
		});
	}

	/**
	 * Runs an action with the sky darkening of the level at the local time of a position. Vanilla reads one darkening
	 * value for the whole level in many places without a position, such as {@code isBrightOutside} in mob goals, so
	 * the level holds the local value while the entity, chunk or block entity ticks.
	 */
	public static <T> T at(Level level, double x, double y, double z, Supplier<T> action) {
		CubeTimeLevel access = (CubeTimeLevel) level;
		State state = access.cubism$cubeTime();
		SeamLayout layout = state == null ? null : SeamLayout.of(level);
		if (layout == null) {
			return action.get();
		}
		int previous = access.cubism$skyDarken();
		access.cubism$setSkyDarken(state.darken(offsetTicks(layout, x, y, z)));
		try {
			return action.get();
		} finally {
			access.cubism$setSkyDarken(previous);
		}
	}

	/** The sky darkening at the local time of a position, as {@link Level#getSkyDarken} gives it in vanilla. */
	public static int darkenAt(Level level, double x, double y, double z) {
		State state = ((CubeTimeLevel) level).cubism$cubeTime();
		SeamLayout layout = state == null ? null : SeamLayout.of(level);
		return layout == null ? level.getSkyDarken() : state.darken(offsetTicks(layout, x, y, z));
	}

	public static final class State {
		private final Level level;
		private final Int2IntOpenHashMap darkenByOffset = new Int2IntOpenHashMap();
		private long darkenTick = Long.MIN_VALUE;
		/** When set, {@link #forcedDayTime()} overrides the level's dayTime. Set only inside {@link #sampleAt}. */
		private long forcedTicks;
		private boolean forced;

		State(Level level) {
			this.level = level;
		}

		public boolean isForced() {
			return this.forced;
		}

		public long forcedDayTime() {
			return this.forcedTicks;
		}

		/** Runs an action with the level's day time temporarily overridden to {@code ticks}. */
		public <T> T sampleAt(long ticks, Supplier<T> action) {
			long prevTicks = this.forcedTicks;
			boolean prevForced = this.forced;
			this.forcedTicks = ticks;
			this.forced = true;
			try {
				return action.get();
			} finally {
				this.forcedTicks = prevTicks;
				this.forced = prevForced;
			}
		}

		private int darken(int offset) {
			if (this.level.getGameTime() != this.darkenTick) {
				this.darkenTick = this.level.getGameTime();
				this.darkenByOffset.clear();
			}
			int key = Math.floorMod(Math.round(offset / (float) DARKEN_STEP) * DARKEN_STEP, DAY_TICKS);
			return this.darkenByOffset.computeIfAbsent(key, k -> {
				// Vanilla Level.updateSkyBrightness() formula evaluated at dayTime + offset.
				double rain = 1.0 - (double) (this.level.getRainLevel(1.0F) * 5.0F) / 16.0;
				double thunder = 1.0 - (double) (this.level.getThunderLevel(1.0F) * 5.0F) / 16.0;
				float timeOfDay = this.level.dimensionType().timeOfDay(Math.round(planetTicks(this.level, this.level.getDayTime())) + k);
				double brightness = 0.5 + 2.0 * Mth.clamp(Mth.cos(timeOfDay * ((float) Math.PI * 2F)), -0.25, 0.25);
				return (int) ((1.0 - brightness * rain * thunder) * 11.0);
			});
		}
	}
}
