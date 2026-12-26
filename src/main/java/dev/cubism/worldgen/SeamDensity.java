package dev.cubism.worldgen;

import dev.cubism.cube.SeamLayout;
import net.minecraft.core.Direction;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.synth.BlendedNoise;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Makes a density function work in storage coordinates. The cube rewrite of {@link CubeDensityFunctions} runs
 * first. Then every node that reads coordinates (noises and gradients) gets the storage-to-cube remap of
 * {@link SeamLayout}. All other nodes stay in storage coordinates, so interpolation cells, the top-surface search
 * and structure terrain adaptation work in the upright face frame, the same as in a vanilla world.
 */
public final class SeamDensity {
	private final SeamLayout layout;
	private final DensityFunction.Visitor cubeRule;
	private final Map<DensityFunction, DensityFunction> memo = new IdentityHashMap<>();
	private final DensityFunction.Visitor remapRule = new DensityFunction.Visitor() {
		@Override
		public DensityFunction apply(DensityFunction fn) {
			DensityFunction cached = SeamDensity.this.memo.get(fn);
			if (cached != null) {
				return cached;
			}
			DensityFunction result;
			if (fn instanceof ToCube || fn instanceof FaceBlend) {
				result = fn;
			} else if (SeamDensity.this.layout.nether && fn instanceof BlendedNoise) {
				result = new FaceBlend(fn, SeamDensity.this.layout);
			} else if (readsCoordinates(fn)) {
				// mapAll is bottom-up, so children of a coordinate-reading node may have been wrapped in ToCube; strip them so toCube runs once.
				DensityFunction stripped = fn.mapAll(child -> child instanceof ToCube tc ? tc.input() : child);
				result = new ToCube(stripped, SeamDensity.this.layout);
			} else {
				result = fn;
			}
			SeamDensity.this.memo.put(fn, result);
			return result;
		}
	};

	public SeamDensity(SeamLayout layout) {
		this.layout = layout;
		int surfaceNoiseRadius = layout.nether ? layout.radius + layout.openHeight / 2 : layout.radius;
		this.cubeRule = CubeDensityFunctions.cubeVisitor(
			layout.centerY, layout.radius, surfaceNoiseRadius, layout.surfaceY, layout.innerBedrockRadius,
			layout.deepslateDepth, layout.edgeRounding(), layout.land(), layout.nether
		);
	}

	public synchronized DensityFunction rewrite(DensityFunction fn) {
		return fn.mapAll(this.cubeRule).mapAll(this.remapRule);
	}

	public synchronized net.minecraft.world.level.levelgen.NoiseRouter rewriteRouter(net.minecraft.world.level.levelgen.NoiseRouter router) {
		boolean flat = this.layout.flat() != null;
		DensityFunction flatDensity = flat ? new FlatDensitySampler(this.layout) : null;
		return new net.minecraft.world.level.levelgen.NoiseRouter(
			rewrite(router.barrierNoise()),
			rewrite(router.fluidLevelFloodednessNoise()),
			rewrite(router.fluidLevelSpreadNoise()),
			rewrite(router.lavaNoise()),
			rewrite(router.temperature()),
			rewrite(router.vegetation()),
			rewrite(router.continents()),
			rewrite(router.erosion()),
			rewrite(router.depth()),
			rewrite(router.ridges()),
			flat ? flatDensity : rewrite(router.initialDensityWithoutJaggedness()),
			flat ? flatDensity : rewrite(router.finalDensity()),
			rewrite(router.veinToggle()),
			rewrite(router.veinRidged()),
			rewrite(router.veinGap())
		);
	}

	/** Nodes that sample their position directly. Their children get the same, already remapped, position. */
	private static boolean readsCoordinates(DensityFunction fn) {
		return fn instanceof DensityFunctions.Noise
			|| fn instanceof DensityFunctions.ShiftedNoise
			|| fn instanceof DensityFunctions.ShiftNoise
			|| fn instanceof DensityFunctions.YClampedGradient
			|| fn instanceof DensityFunctions.EndIslandDensityFunction
			|| fn instanceof DensityFunctions.WeirdScaledSampler
			|| fn instanceof BlendedNoise
			|| fn instanceof CubeDensityFunctions.CubeSurfaceNoiseFunction
			|| fn instanceof CubeDensityFunctions.CubeShiftNoiseFunction
			|| fn instanceof CubeDensityFunctions.CubeRadialGradientFunction
			|| fn instanceof CubeDensityFunctions.CubeCoreFloorFunction;
	}

	private static final ThreadLocal<MutablePointContext> POINT = ThreadLocal.withInitial(MutablePointContext::new);

	private static final class MutablePointContext implements DensityFunction.FunctionContext {
		int x;
		int y;
		int z;
		final int[] scratch = new int[3];

		@Override
		public int blockX() {
			return this.x;
		}

		@Override
		public int blockY() {
			return this.y;
		}

		@Override
		public int blockZ() {
			return this.z;
		}
	}

	record ToCube(DensityFunction input, SeamLayout layout) implements DensityFunction {
		@Override
		public double compute(FunctionContext context) {
			MutablePointContext pt = POINT.get();
			int[] cube = pt.scratch;
			int bx = context.blockX();
			this.layout.toCube(this.layout.faceIndexAt(bx), bx, context.blockY(), context.blockZ(), cube);
			int prevX = pt.x, prevY = pt.y, prevZ = pt.z;
			pt.x = cube[0];
			pt.y = cube[1];
			pt.z = cube[2];
			try {
				return this.input.compute(pt);
			} finally {
				pt.x = prevX;
				pt.y = prevY;
				pt.z = prevZ;
			}
		}

		@Override
		public void fillArray(double[] array, ContextProvider provider) {
			provider.fillAllDirectly(array, this);
		}

		@Override
		public DensityFunction mapAll(Visitor visitor) {
			DensityFunction next = this.input.mapAll(visitor);
			return visitor.apply(next == this.input ? this : new ToCube(next, this.layout));
		}

		@Override
		public double minValue() {
			return this.input.minValue();
		}

		@Override
		public double maxValue() {
			return this.input.maxValue();
		}

		@Override
		public KeyDispatchDataCodec<? extends DensityFunction> codec() {
			return this.input.codec();
		}
	}

	record FaceBlend(DensityFunction input, SeamLayout layout) implements DensityFunction {
		static final int BLEND = 16;

		@Override
		public double compute(FunctionContext context) {
			int x = context.blockX();
			int y = context.blockY();
			int z = context.blockZ();
			MutablePointContext pt = POINT.get();
			int[] scratch = pt.scratch;
			this.layout.toCube(this.layout.faceIndexAt(x), x, y, z, scratch);
			int cx = scratch[0], cy = scratch[1], cz = scratch[2];
			int rx = cx, ry = cy - this.layout.centerY, rz = cz;
			int largest = Math.max(Math.abs(rx), Math.max(Math.abs(ry), Math.abs(rz)));
			double sum = 0.0;
			int weights = 0;
			int prevX = pt.x, prevY = pt.y, prevZ = pt.z;
			try {
				for (int axis = 0; axis < 3; axis++) {
					int rel = axis == 0 ? rx : axis == 1 ? ry : rz;
					int weight = BLEND - (largest - Math.abs(rel));
					if (weight <= 0) {
						continue;
					}
					Direction face = Direction.fromAxisAndDirection(
						Direction.Axis.VALUES[axis], rel >= 0 ? Direction.AxisDirection.POSITIVE : Direction.AxisDirection.NEGATIVE
					);
					this.layout.toStorage(SeamLayout.indexOf(face), cx, cy, cz, scratch);
					pt.x = scratch[0];
					pt.y = scratch[1];
					pt.z = scratch[2];
					sum += weight * this.input.compute(pt);
					weights += weight;
				}
			} finally {
				pt.x = prevX;
				pt.y = prevY;
				pt.z = prevZ;
			}
			return sum / weights;
		}

		@Override
		public void fillArray(double[] array, ContextProvider provider) {
			provider.fillAllDirectly(array, this);
		}

		@Override
		public DensityFunction mapAll(Visitor visitor) {
			DensityFunction next = this.input.mapAll(visitor);
			return visitor.apply(next == this.input ? this : new FaceBlend(next, this.layout));
		}

		@Override
		public double minValue() {
			return this.input.minValue();
		}

		@Override
		public double maxValue() {
			return this.input.maxValue();
		}

		@Override
		public KeyDispatchDataCodec<? extends DensityFunction> codec() {
			return this.input.codec();
		}
	}
}
