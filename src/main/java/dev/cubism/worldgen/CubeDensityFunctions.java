package dev.cubism.worldgen;

import dev.cubism.core.CoreCavern;
import dev.cubism.cube.CubePlanetMath;
import net.minecraft.core.Holder;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.Noises;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;

public final class CubeDensityFunctions {
	private CubeDensityFunctions() {}

	/**
	 * The router with a shift added to the temperature and to the humidity, which the router calls vegetation. The shifts
	 * are in hundredths of the climate range. The biome search takes the nearest biome, so a climate beyond the range
	 * gives the most extreme biomes.
	 */
	public static NoiseRouter withClimateShift(NoiseRouter router, int temperature, int humidity) {
		if (temperature == 0 && humidity == 0) {
			return router;
		}
		return new NoiseRouter(
			router.barrierNoise(),
			router.fluidLevelFloodednessNoise(),
			router.fluidLevelSpreadNoise(),
			router.lavaNoise(),
			shifted(router.temperature(), temperature),
			shifted(router.vegetation(), humidity),
			router.continents(),
			router.erosion(),
			router.depth(),
			router.ridges(),
			router.initialDensityWithoutJaggedness(),
			router.finalDensity(),
			router.veinToggle(),
			router.veinRidged(),
			router.veinGap()
		);
	}

	private static DensityFunction shifted(DensityFunction function, int hundredths) {
		return hundredths == 0 ? function : DensityFunctions.add(function, DensityFunctions.constant(hundredths / 100.0));
	}

	public static NoiseRouter rewriteRouter(
		NoiseRouter router, int centerY, int radiusBlocks, int surfaceY, int innerBedrockRadius, int deepslateDepth, int rounding, int land
	) {
		DensityFunction.Visitor rule = cubeVisitor(centerY, radiusBlocks, radiusBlocks, surfaceY, innerBedrockRadius, deepslateDepth, rounding, land, false);
		return router.mapAll(rule);
	}

	/**
	 * Rewrites a density function to work on the cube in world coordinates. The visitor memoizes and is not thread-safe.
	 */
	public static DensityFunction.Visitor cubeVisitor(
		int centerY, int radiusBlocks, int surfaceNoiseRadius, int surfaceY, int innerBedrockRadius, int deepslateDepth, int rounding, int land, boolean squareFloor
	) {
		Map<DensityFunction, DensityFunction> memo = new IdentityHashMap<>();
		return new DensityFunction.Visitor() {
			@Override
			public DensityFunction apply(DensityFunction fn) {
				DensityFunction cached = memo.get(fn);
				if (cached != null) {
					return cached;
				}

				if (fn instanceof DensityFunctions.HolderHolder) {
					DensityFunction unwrapped = unwrapReferences(fn);
					DensityFunction res = memo.get(unwrapped);
					if (res == null) {
						res = unwrapped.mapAll(this);
					}
					memo.put(fn, res);
					return res;
				}

				// Strip 2D/1D FlatCache and Cache2D wrappers (children were already mapped by mapAll) so Y is never ignored.
				if (fn instanceof DensityFunctions.MarkerOrMarked marker
					&& (marker.type() == DensityFunctions.Marker.Type.FlatCache || marker.type() == DensityFunctions.Marker.Type.Cache2D)) {
					DensityFunction res = marker.wrapped();
					memo.put(fn, res);
					return res;
				}

				DensityFunction.NoiseHolder autoShiftYNoise = null;
				if (fn instanceof DensityFunctions.ShiftedNoise sn && sn.yScale() == 0.0) {
					DensityFunction rawShiftX = unwrapReferences(sn.shiftX());
					DensityFunction rawShiftY = unwrapReferences(sn.shiftY());
					if (rawShiftY.minValue() == rawShiftY.maxValue()) {
						if (rawShiftX instanceof CubeShiftNoiseFunction csn && csn.axis() == ShiftAxis.X) {
							autoShiftYNoise = csn.offsetNoise();
						} else if (rawShiftX instanceof DensityFunctions.ShiftA sa) {
							autoShiftYNoise = sa.offsetNoise();
						}
					}
				}

				DensityFunction transformed = transformNode(
					fn, autoShiftYNoise, centerY, radiusBlocks, surfaceNoiseRadius, surfaceY, innerBedrockRadius, deepslateDepth, rounding, land, squareFloor
				);
				memo.put(fn, transformed);
				return transformed;
			}
		};
	}

	private static DensityFunction unwrapReferences(DensityFunction fn) {
		DensityFunction cur = fn;
		while (cur instanceof DensityFunctions.HolderHolder hh) {
			cur = hh.function().value();
		}
		return cur;
	}

	private static DensityFunction transformNode(
		DensityFunction fn,
		DensityFunction.NoiseHolder autoShiftYNoise,
		int centerY,
		int radiusBlocks,
		int surfaceNoiseRadius,
		int surfaceY,
		int innerBedrockRadius,
		int deepslateDepth,
		int rounding,
		int land,
		boolean squareFloor
	) {
		if (fn instanceof DensityFunctions.ShiftedNoise sn && sn.yScale() == 0.0) {
			DensityFunction shiftY = autoShiftYNoise != null
				? new CubeShiftNoiseFunction(autoShiftYNoise, ShiftAxis.Y, centerY, surfaceNoiseRadius, rounding)
				: sn.shiftY();

			return new CubeSurfaceNoiseFunction(
				sn.noise(),
				sn.xzScale(),
				sn.shiftX(),
				shiftY,
				sn.shiftZ(),
				centerY,
				surfaceNoiseRadius,
				rounding,
				land,
				sn.minValue(),
				sn.maxValue()
			);
		}

		if (fn instanceof DensityFunctions.Noise nf && nf.yScale() == 0.0) {
			DensityFunction zero = DensityFunctions.constant(0.0);
			return new CubeSurfaceNoiseFunction(
				nf.noise(),
				nf.xzScale(),
				zero,
				zero,
				zero,
				centerY,
				surfaceNoiseRadius,
				rounding,
				land,
				nf.minValue(),
				nf.maxValue()
			);
		}

		if (fn instanceof DensityFunctions.ShiftA sa) {
			return new CubeShiftNoiseFunction(sa.offsetNoise(), ShiftAxis.X, centerY, surfaceNoiseRadius, rounding);
		}
		if (fn instanceof DensityFunctions.ShiftB sb) {
			return new CubeShiftNoiseFunction(sb.offsetNoise(), ShiftAxis.Z, centerY, surfaceNoiseRadius, rounding);
		}
		if (fn instanceof DensityFunctions.Shift s) {
			return new CubeShiftNoiseFunction(s.offsetNoise(), ShiftAxis.X, centerY, surfaceNoiseRadius, rounding);
		}

		// The bottom slide fades density to a solid constant; over a core cavern patch it fades to air instead.
		if (fn instanceof DensityFunctions.TwoArgumentSimpleFunction outerAdd
			&& outerAdd.type() == DensityFunctions.TwoArgumentSimpleFunction.Type.ADD
			&& outerAdd.argument1() instanceof DensityFunctions.Constant solid
			&& outerAdd.argument2() instanceof DensityFunctions.TwoArgumentSimpleFunction mul
			&& mul.type() == DensityFunctions.TwoArgumentSimpleFunction.Type.MUL
			&& mul.argument1() instanceof CubeRadialGradientFunction slide
			&& slide.fromCoordinate() == -64 && slide.toCoordinate() == -40
			&& mul.argument2() instanceof DensityFunctions.TwoArgumentSimpleFunction innerAdd
			&& innerAdd.type() == DensityFunctions.TwoArgumentSimpleFunction.Type.ADD
			&& innerAdd.argument1() instanceof DensityFunctions.Constant negSolid
			&& Math.abs(solid.value() + negSolid.value()) < 1.0E-6) {
			CubeCoreFloorFunction floor = new CubeCoreFloorFunction(solid.value(), centerY, innerBedrockRadius + CoreCavern.BEDROCK_TOP);
			return DensityFunctions.add(
				floor,
				DensityFunctions.mul(slide, DensityFunctions.add(DensityFunctions.mul(DensityFunctions.constant(-1.0), floor), innerAdd.argument2()))
			);
		}

		if (fn instanceof DensityFunctions.YClampedGradient gf) {
			return new CubeRadialGradientFunction(
				gf.fromY(),
				gf.toY(),
				gf.fromValue(),
				gf.toValue(),
				centerY,
				radiusBlocks,
				surfaceY,
				innerBedrockRadius,
				deepslateDepth,
				rounding,
				squareFloor && Math.max(gf.fromY(), gf.toY()) <= SQUARE_FLOOR_TOP,
				gf.minValue(),
				gf.maxValue()
			);
		}

		return fn;
	}

	/** The height above the square cube along the axis of the face, which is the height in storage. */
	private static double squareCubeDistance(int x, int y, int z, int r) {
		return Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z))) - r;
	}

	private static final int SQUARE_FLOOR_TOP = 64;

	public enum ShiftAxis {
		X, Y, Z
	}

	/** Shared per-thread 2-way LRU cache keyed by (function identity, roundedCubeSurfacePoint bits); zero per-instance allocation. */
	private static final ThreadLocal<SurfaceCache> SURFACE_CACHE = ThreadLocal.withInitial(SurfaceCache::new);

	private static final class SurfaceCache {
		private static final int SIZE = 1024;
		final double[] surface = new double[3];
		final Object[] owner = new Object[SIZE];
		final long[] kx = new long[SIZE];
		final long[] ky = new long[SIZE];
		final long[] kz = new long[SIZE];
		final double[] val = new double[SIZE];

		static int slot(int ownerHash, long bx, long by, long bz) {
			long h = (ownerHash * 0x517CC1B727220A95L)
				^ ((bx ^ (bx >>> 32)) * 0x9E3779B97F4A7C15L)
				^ ((by ^ (by >>> 32)) * 0xBF58476D1CE4E5B9L)
				^ ((bz ^ (bz >>> 32)) * 0x94D049BB133111EBL);
			h ^= (h >>> 33);
			h *= 0xFF51AFD7ED558CCDL;
			return ((int) (h >>> 54)) & ~1;
		}

		int find(int s0, Object fn, long bx, long by, long bz) {
			if (this.owner[s0] == fn && this.kx[s0] == bx && this.ky[s0] == by && this.kz[s0] == bz) {
				return s0;
			}
			int s1 = s0 | 1;
			if (this.owner[s1] == fn && this.kx[s1] == bx && this.ky[s1] == by && this.kz[s1] == bz) {
				return s1;
			}
			return -1;
		}

		void put(int s0, Object fn, long bx, long by, long bz, double value) {
			int s1 = s0 | 1;
			this.owner[s1] = this.owner[s0];
			this.kx[s1] = this.kx[s0];
			this.ky[s1] = this.ky[s0];
			this.kz[s1] = this.kz[s0];
			this.val[s1] = this.val[s0];
			this.owner[s0] = fn;
			this.kx[s0] = bx;
			this.ky[s0] = by;
			this.kz[s0] = bz;
			this.val[s0] = value;
		}
	}

	private static boolean isSurfaceOnly(DensityFunction fn, int centerY, int radiusBlocks, int rounding) {
		return fn instanceof DensityFunctions.Constant
			|| (fn instanceof CubeShiftNoiseFunction csn
				&& csn.centerY == centerY
				&& csn.radiusBlocks == radiusBlocks
				&& csn.rounding == rounding);
	}

	public static final class CubeSurfaceNoiseFunction implements DensityFunction {
		private final DensityFunction.NoiseHolder noise;
		private final double scale;
		private final DensityFunction shiftX;
		private final DensityFunction shiftY;
		private final DensityFunction shiftZ;
		private final int centerY;
		private final int radiusBlocks;
		private final int rounding;
		private final int land;
		private final double minVal;
		private final double maxVal;
		private final boolean continentalness;
		private final boolean cacheable;
		private final int hash;

		public CubeSurfaceNoiseFunction(
			DensityFunction.NoiseHolder noise,
			double scale,
			DensityFunction shiftX,
			DensityFunction shiftY,
			DensityFunction shiftZ,
			int centerY,
			int radiusBlocks,
			int rounding,
			int land,
			double minVal,
			double maxVal
		) {
			this.noise = noise;
			this.scale = scale;
			this.shiftX = shiftX;
			this.shiftY = shiftY;
			this.shiftZ = shiftZ;
			this.centerY = centerY;
			this.radiusBlocks = radiusBlocks;
			this.rounding = rounding;
			this.land = land;
			this.minVal = minVal;
			this.maxVal = maxVal;
			var noiseData = noise.noiseData();
			this.continentalness = noiseData != null
				&& (noiseData.is(Noises.CONTINENTALNESS) || noiseData.is(Noises.CONTINENTALNESS_LARGE));
			this.cacheable = isSurfaceOnly(shiftX, centerY, radiusBlocks, rounding)
				&& isSurfaceOnly(shiftY, centerY, radiusBlocks, rounding)
				&& isSurfaceOnly(shiftZ, centerY, radiusBlocks, rounding);
			this.hash = Objects.hash(noise, scale, shiftX, shiftY, shiftZ, centerY, radiusBlocks, rounding, land, minVal, maxVal);
		}

		public DensityFunction.NoiseHolder noise() { return this.noise; }
		public double scale() { return this.scale; }
		public DensityFunction shiftX() { return this.shiftX; }
		public DensityFunction shiftY() { return this.shiftY; }
		public DensityFunction shiftZ() { return this.shiftZ; }
		public int centerY() { return this.centerY; }
		public int radiusBlocks() { return this.radiusBlocks; }
		public int rounding() { return this.rounding; }
		public int land() { return this.land; }
		public double minVal() { return this.minVal; }
		public double maxVal() { return this.maxVal; }

		@Override
		public boolean equals(Object o) {
			if (this == o) return true;
			if (!(o instanceof CubeSurfaceNoiseFunction that)) return false;
			return Double.compare(this.scale, that.scale) == 0
				&& this.centerY == that.centerY
				&& this.radiusBlocks == that.radiusBlocks
				&& this.rounding == that.rounding
				&& this.land == that.land
				&& Double.compare(this.minVal, that.minVal) == 0
				&& Double.compare(this.maxVal, that.maxVal) == 0
				&& Objects.equals(this.noise, that.noise)
				&& Objects.equals(this.shiftX, that.shiftX)
				&& Objects.equals(this.shiftY, that.shiftY)
				&& Objects.equals(this.shiftZ, that.shiftZ);
		}

		@Override
		public int hashCode() {
			return this.hash;
		}

		@Override
		public double compute(FunctionContext ctx) {
			SurfaceCache sc = SURFACE_CACHE.get();
			double[] surface = sc.surface;
			CubePlanetMath.roundedCubeSurfacePoint(ctx.blockX(), ctx.blockY() - this.centerY, ctx.blockZ(), this.radiusBlocks, this.rounding, surface);
			double sx = surface[0];
			double sy = surface[1];
			double sz = surface[2];
			if (this.cacheable) {
				long bx = Double.doubleToRawLongBits(sx);
				long by = Double.doubleToRawLongBits(sy);
				long bz = Double.doubleToRawLongBits(sz);
				int s0 = SurfaceCache.slot(System.identityHashCode(this), bx, by, bz);
				int hit = sc.find(s0, this, bx, by, bz);
				if (hit >= 0) {
					return sc.val[hit];
				}
				double result = evaluate(ctx, sx, sy, sz);
				sc.put(s0, this, bx, by, bz, result);
				return result;
			}
			return evaluate(ctx, sx, sy, sz);
		}

		private double evaluate(FunctionContext ctx, double sx, double sy, double sz) {
			double nx = sx * this.scale + this.shiftX.compute(ctx);
			double ny = sy * this.scale + this.shiftY.compute(ctx);
			double nz = sz * this.scale + this.shiftZ.compute(ctx);
			double value = this.noise.getValue(nx, ny, nz);
			return this.continentalness ? CubeDensityFunctions.land(value, this.land) + edgeLandBias(sx, sy, sz, this.radiusBlocks, this.rounding) : value;
		}

		@Override
		public void fillArray(double[] array, ContextProvider provider) {
			provider.fillAllDirectly(array, this);
		}

		@Override
		public DensityFunction mapAll(Visitor visitor) {
			DensityFunction nx = this.shiftX.mapAll(visitor);
			DensityFunction ny = this.shiftY.mapAll(visitor);
			DensityFunction nz = this.shiftZ.mapAll(visitor);
			DensityFunction.NoiseHolder vn = visitor.visitNoise(this.noise);
			if (vn == this.noise && nx == this.shiftX && ny == this.shiftY && nz == this.shiftZ) {
				return visitor.apply(this);
			}
			return visitor.apply(new CubeSurfaceNoiseFunction(
				vn, this.scale, nx, ny, nz, this.centerY, this.radiusBlocks, this.rounding, this.land, this.minVal, this.maxVal
			));
		}

		@Override
		public double minValue() {
			return this.minVal;
		}

		@Override
		public double maxValue() {
			return this.maxVal;
		}

		@Override
		public KeyDispatchDataCodec<? extends DensityFunction> codec() {
			return DensityFunctions.ShiftedNoise.CODEC;
		}
	}

	private static final double ALL_SEA_CENTER = -0.62;
	private static final double ALL_SEA_TOP = -0.22;
	private static final double ALL_LAND_CENTER = 0.5;
	private static final double ALL_LAND_BOTTOM = 0.05;
	private static final double END_VARIATION = 0.4;

	public static double land(double value, int land) {
		if (land == 0) {
			return value;
		}
		double end = land < 0
			? Math.min(ALL_SEA_TOP, value * END_VARIATION + ALL_SEA_CENTER)
			: Math.max(ALL_LAND_BOTTOM, value * END_VARIATION + ALL_LAND_CENTER);
		return Mth.lerp(Math.abs(land) / 100.0, value, end);
	}

	private static final float EDGE_LAND_BIAS = 0.0f;
	private static final int EDGE_LAND_WIDTH = 48;

	private static float edgeLandBias(double sx, double sy, double sz, double r, int rounding) {
		double ax = Math.abs(sx);
		double ay = Math.abs(sy);
		double az = Math.abs(sz);
		double second = Math.max(Math.min(ax, ay), Math.min(Math.max(ax, ay), az));
		double width = rounding + EDGE_LAND_WIDTH;
		double t = Mth.clamp(1.0 - (r - second) / width, 0.0, 1.0);
		return (float) (EDGE_LAND_BIAS * t * t * (3.0 - 2.0 * t));
	}

	public static final class CubeShiftNoiseFunction implements DensityFunction {
		private final DensityFunction.NoiseHolder offsetNoise;
		private final ShiftAxis axis;
		private final int centerY;
		private final int radiusBlocks;
		private final int rounding;
		private final int hash;

		public CubeShiftNoiseFunction(
			DensityFunction.NoiseHolder offsetNoise,
			ShiftAxis axis,
			int centerY,
			int radiusBlocks,
			int rounding
		) {
			this.offsetNoise = offsetNoise;
			this.axis = axis;
			this.centerY = centerY;
			this.radiusBlocks = radiusBlocks;
			this.rounding = rounding;
			this.hash = Objects.hash(offsetNoise, axis, centerY, radiusBlocks, rounding);
		}

		public DensityFunction.NoiseHolder offsetNoise() { return this.offsetNoise; }
		public ShiftAxis axis() { return this.axis; }
		public int centerY() { return this.centerY; }
		public int radiusBlocks() { return this.radiusBlocks; }
		public int rounding() { return this.rounding; }

		@Override
		public boolean equals(Object o) {
			if (this == o) return true;
			if (!(o instanceof CubeShiftNoiseFunction that)) return false;
			return this.axis == that.axis
				&& this.centerY == that.centerY
				&& this.radiusBlocks == that.radiusBlocks
				&& this.rounding == that.rounding
				&& Objects.equals(this.offsetNoise, that.offsetNoise);
		}

		@Override
		public int hashCode() {
			return this.hash;
		}

		@Override
		public double compute(FunctionContext ctx) {
			SurfaceCache sc = SURFACE_CACHE.get();
			double[] surface = sc.surface;
			CubePlanetMath.roundedCubeSurfacePoint(ctx.blockX(), ctx.blockY() - this.centerY, ctx.blockZ(), this.radiusBlocks, this.rounding, surface);
			double x = surface[0];
			double y = surface[1];
			double z = surface[2];
			long bx = Double.doubleToRawLongBits(x);
			long by = Double.doubleToRawLongBits(y);
			long bz = Double.doubleToRawLongBits(z);
			int s0 = SurfaceCache.slot(System.identityHashCode(this), bx, by, bz);
			int hit = sc.find(s0, this, bx, by, bz);
			if (hit >= 0) {
				return sc.val[hit];
			}
			double sx = x * 0.25;
			double sy = y * 0.25;
			double sz = z * 0.25;
			double raw = switch (this.axis) {
				case X -> this.offsetNoise.getValue(sx, sy, sz);
				case Y -> this.offsetNoise.getValue(sy, sz, sx);
				case Z -> this.offsetNoise.getValue(sz, sx, sy);
			};
			double result = raw * 4.0;
			sc.put(s0, this, bx, by, bz, result);
			return result;
		}

		@Override
		public void fillArray(double[] array, ContextProvider provider) {
			provider.fillAllDirectly(array, this);
		}

		@Override
		public DensityFunction mapAll(Visitor visitor) {
			DensityFunction.NoiseHolder vn = visitor.visitNoise(this.offsetNoise);
			if (vn == this.offsetNoise) {
				return visitor.apply(this);
			}
			return visitor.apply(new CubeShiftNoiseFunction(vn, this.axis, this.centerY, this.radiusBlocks, this.rounding));
		}

		@Override
		public double minValue() {
			return -this.offsetNoise.maxValue() * 4.0;
		}

		@Override
		public double maxValue() {
			return this.offsetNoise.maxValue() * 4.0;
		}

		@Override
		public KeyDispatchDataCodec<? extends DensityFunction> codec() {
			return DensityFunctions.ShiftA.CODEC;
		}
	}

	private static final double PATCH_THRESHOLD = 0.22;
	private static final double PATCH_FADE = 0.1;
	private static final int PATCH_OCTAVE = -7;
	private static final double PATCH_MIN_FACE_WIDTH = 256.0;
	private static final double PATCH_DENSITY = -0.4;
	private static final NormalNoise PATCH_NOISE = NormalNoise.create(new XoroshiroRandomSource(0x63756269736D4C31L), PATCH_OCTAVE, 1.0, 1.0, 1.0);

	public record CubeCoreFloorFunction(double solid, int centerY, int bedrockHalf) implements DensityFunction {
		@Override
		public double compute(FunctionContext ctx) {
			int x = ctx.blockX();
			int dy = ctx.blockY() - this.centerY;
			int z = ctx.blockZ();
			double scale = Math.max(1.0, PATCH_MIN_FACE_WIDTH / (2.0 * this.bedrockHalf));
			double k = scale * this.bedrockHalf / Math.max(1, Math.max(Math.abs(x), Math.max(Math.abs(dy), Math.abs(z))));
			double patch = Mth.clamp((PATCH_NOISE.getValue(x * k, dy * k, z * k) - PATCH_THRESHOLD) / PATCH_FADE, 0.0, 1.0);
			return this.solid + patch * (PATCH_DENSITY - this.solid);
		}

		@Override
		public void fillArray(double[] array, ContextProvider provider) {
			provider.fillAllDirectly(array, this);
		}

		@Override
		public DensityFunction mapAll(Visitor visitor) {
			return visitor.apply(this);
		}

		@Override
		public double minValue() {
			return Math.min(PATCH_DENSITY, this.solid);
		}

		@Override
		public double maxValue() {
			return Math.max(PATCH_DENSITY, this.solid);
		}

		@Override
		public KeyDispatchDataCodec<? extends DensityFunction> codec() {
			return DensityFunctions.Constant.CODEC;
		}
	}

	public record CubeRadialGradientFunction(
		int fromCoordinate,
		int toCoordinate,
		double fromValue,
		double toValue,
		int centerY,
		int radiusBlocks,
		int surfaceY,
		int innerBedrockRadius,
		int deepslateDepth,
		int rounding,
		boolean squareFloor,
		double minVal,
		double maxVal
	) implements DensityFunction {
		@Override
		public double compute(FunctionContext ctx) {
			double height = this.squareFloor
				? squareCubeDistance(ctx.blockX(), ctx.blockY() - this.centerY, ctx.blockZ(), this.radiusBlocks)
				: CubePlanetMath.roundedCubeDistance(ctx.blockX(), ctx.blockY() - this.centerY, ctx.blockZ(), this.radiusBlocks, this.rounding);
			int core = this.radiusBlocks - this.innerBedrockRadius;
			double vanillaY = height >= 0.0 ? this.surfaceY + height
				: height <= -core ? this.surfaceY - 128.0
				: this.surfaceY - CubePlanetMath.vanillaDepth((float) -height, this.deepslateDepth, core);
			double t = Mth.clamp((vanillaY - this.fromCoordinate) / (double) (this.toCoordinate - this.fromCoordinate), 0.0, 1.0);
			return this.fromValue + t * (this.toValue - this.fromValue);
		}

		@Override
		public void fillArray(double[] array, ContextProvider provider) {
			provider.fillAllDirectly(array, this);
		}

		@Override
		public DensityFunction mapAll(Visitor visitor) {
			return visitor.apply(this);
		}

		@Override
		public double minValue() {
			return this.minVal;
		}

		@Override
		public double maxValue() {
			return this.maxVal;
		}

		@Override
		public KeyDispatchDataCodec<? extends DensityFunction> codec() {
			return DensityFunctions.YClampedGradient.CODEC;
		}
	}
}
