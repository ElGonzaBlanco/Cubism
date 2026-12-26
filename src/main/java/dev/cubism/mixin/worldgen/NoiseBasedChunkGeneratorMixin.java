package dev.cubism.mixin.worldgen;

import com.google.common.base.Suppliers;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.cubism.CubismMod;
import dev.cubism.core.CoreCavern;
import dev.cubism.worldgen.CubeSettings;
import dev.cubism.worldgen.structure.SeamFold;
import dev.cubism.cube.CubePlanetMath;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.RandomState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import net.minecraft.server.level.WorldGenRegion;
import org.apache.commons.lang3.mutable.MutableObject;
import org.jspecify.annotations.Nullable;

import java.util.EnumSet;
import java.util.Set;
import net.minecraft.core.Holder;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.levelgen.blending.Blender;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Outside its wedge, a face region is first filled with the real cube terrain, so that surface rules, aquifers and
 * carvers near the wedge wall see the same neighbors as in the cube. When the terrain step is done, that space is
 * cleared, because it belongs to other faces.
 */
@Mixin(NoiseBasedChunkGenerator.class)
public abstract class NoiseBasedChunkGeneratorMixin implements CubeSettings.Holder {
	@Shadow
	@Final
	@Mutable
	public static MapCodec<NoiseBasedChunkGenerator> CODEC;

	@Unique
	private @Nullable CubeSettings cubism$settings;

	@Unique
	private volatile @Nullable SeamLayout cubism$layout;

	@Unique
	private volatile @Nullable NoiseSettings cubism$column;

	@Unique
	private static final ThreadLocal<Boolean> CUBISM$IN_ITERATE_COLUMN = ThreadLocal.withInitial(() -> false);

	@Unique
	private static final ThreadLocal<int[]> CUBISM$CUBE_SCRATCH = ThreadLocal.withInitial(() -> new int[3]);

	/**
	 * The vanilla codec, with the cube settings as an optional field. The chunk generator registry takes the codec
	 * from this field after the class is initialized, so the registry gets this one.
	 */
	@Inject(method = "<clinit>", at = @At("TAIL"))
	private static void cubism$codecWithSettings(CallbackInfo ci) {
		CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
			BiomeSource.CODEC.fieldOf("biome_source").forGetter(ChunkGenerator::getBiomeSource),
			NoiseGeneratorSettings.CODEC.fieldOf("settings").forGetter(NoiseBasedChunkGenerator::generatorSettings),
			CubeSettings.CODEC.optionalFieldOf("cubism").forGetter(g -> Optional.ofNullable(((CubeSettings.Holder) (Object) g).cubism$settings()))
		).apply(i, i.stable((biomes, settings, cube) -> {
			NoiseBasedChunkGenerator generator = new NoiseBasedChunkGenerator(biomes, settings);
			((CubeSettings.Holder) (Object) generator).cubism$setSettings(cube.orElse(null));
			return generator;
		})));
	}

	@Override
	public @Nullable CubeSettings cubism$settings() {
		return this.cubism$settings;
	}

	@Override
	public void cubism$setSettings(@Nullable CubeSettings settings) {
		this.cubism$settings = settings;
	}

	@ModifyExpressionValue(
		method = {"iterateNoiseColumn", "fillFromNoise", "getGenDepth", "getMinY"},
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/NoiseGeneratorSettings;noiseSettings()Lnet/minecraft/world/level/levelgen/NoiseSettings;")
	)
	private NoiseSettings cubism$deepColumn(NoiseSettings original) {
		NoiseSettings column = this.cubism$column;
		if (column == null) {
			CubeSettings settings = this.cubism$settings;
			int minY = settings == null || SeamLayout.isNether((NoiseBasedChunkGenerator) (Object) this)
				? original.minY()
				: Math.min(original.minY(), settings.columnMinY());
			column = minY == original.minY() ? original
				: NoiseSettings.create(minY, original.height() + original.minY() - minY, original.noiseSizeHorizontal(), original.noiseSizeVertical());
			this.cubism$column = column;
		}
		return column;
	}

	@Override
	public @Nullable SeamLayout cubism$layout() {
		return this.cubism$layout;
	}

	@Override
	public void cubism$setLayout(@Nullable SeamLayout layout) {
		this.cubism$layout = layout;
	}

	@Shadow
	@Final
	@Mutable
	private Supplier<Aquifer.FluidPicker> globalFluidPicker;

	/** The lava sea over the inner bedrock reaches this many blocks above the face of the bedrock cube. */
	@Unique
	private static final int LAVA_SEA_HEIGHT = 8;

	/** The lava sea stays this far, along the face, from every edge of the bedrock cube. */
	@Unique
	private static final int LAVA_SEA_EDGE_MARGIN = 40;

	/**
	 * The vanilla sea is flat in each face frame. Next to an edge the rounded ground sinks under it, and the flat sea
	 * stops at the diagonal as a wall of water. In a seam world, the sea level of a column follows the rounded cube.
	 * The settings and the layout are known only when the first chunk generates, so the choice is made then.
	 * <p>
	 * Vanilla floods everything under storage Y -54 with lava, but the cube has 191 blocks of crust over the bedrock, so
	 * that would be the whole deep. In the overworld, lava lies only as a sea over the bedrock cube, away from its edges.
	 * Elsewhere the deep has the water rule of the sea, like the caves above -54 in vanilla. The rule reads the cube
	 * position, so a position that two faces can see gets the same answer from both.
	 */
	@Inject(method = "<init>", at = @At("TAIL"))
	private void cubism$roundedSea(CallbackInfo ci) {
		Supplier<Aquifer.FluidPicker> vanilla = this.globalFluidPicker;
		this.globalFluidPicker = () -> {
			Aquifer.FluidPicker picker = vanilla.get();
			NoiseBasedChunkGenerator generator = (NoiseBasedChunkGenerator) (Object) this;
			SeamLayout layout = SeamLayout.of(generator);
			if (layout == null) {
				return picker;
			}
			int seaLevel = generator.generatorSettings().value().seaLevel();
			BlockState fluid = generator.generatorSettings().value().defaultFluid();
			boolean isDenseGas = fluid.is(dev.cubism.gas.GasFluids.DENSE_GAS_BLOCK.get());
			boolean allowCoreLava = generator.generatorSettings().is(CubismMod.SEAM_SETTINGS) && !isDenseGas;
			Aquifer.FluidPicker seamPicker = new dev.cubism.worldgen.SeamFluidPicker() {
				@Override
				public SeamLayout layout() {
					return layout;
				}

				@Override
				public int seaLevel() {
					return seaLevel;
				}

				@Override
				public boolean inIterateColumn() {
					return CUBISM$IN_ITERATE_COLUMN.get();
				}

				@Override
				public Aquifer.FluidStatus computeFluid(int x, int y, int z) {
					Aquifer.FluidStatus status = picker.computeFluid(x, y, z);
					if (isDenseGas || !status.fluidType.is(Blocks.LAVA)) {
						return new Aquifer.FluidStatus(layout.seaLevelAt(x, z, seaLevel), fluid);
					}
					if (layout.nether) {
						return status;
					}
					if (allowCoreLava && cubism$inLavaSea(layout, x, y, z)) {
						return new Aquifer.FluidStatus(layout.centerY + layout.innerBedrockRadius + CoreCavern.BEDROCK_TOP + LAVA_SEA_HEIGHT + 1, status.fluidType);
					}
					return new Aquifer.FluidStatus(layout.seaLevelAt(x, z, seaLevel), fluid);
				}
			};
			this.globalFluidPicker = () -> seamPicker;
			return seamPicker;
		};
	}

	/**
	 * True for the cube position of a storage position that lies over the face of the bedrock cube up to
	 * {@link #LAVA_SEA_HEIGHT}, at least {@link #LAVA_SEA_EDGE_MARGIN} from its nearest edge. The nearest edge of a face is
	 * across the larger of the two cube axes that are not the face axis.
	 */
	@Unique
	private static boolean cubism$inLavaSea(SeamLayout layout, int x, int y, int z) {
		int[] cube = CUBISM$CUBE_SCRATCH.get();
		layout.toCube(layout.faceIndexAt(x), x, y, z, cube);
		int a = Math.abs(cube[0]);
		int b = Math.abs(cube[1] - layout.centerY);
		int c = Math.abs(cube[2]);
		int top = Math.max(a, Math.max(b, c));
		int across = a + b + c - top - Math.min(a, Math.min(b, c));
		int half = layout.innerBedrockRadius + CoreCavern.BEDROCK_TOP;
		return top - half <= LAVA_SEA_HEIGHT && across <= half - LAVA_SEA_EDGE_MARGIN;
	}

	/**
	 * Where the sea bends over a rounded edge, its level drops from column to column, but the aquifer takes the level
	 * once per aquifer cell. The sea was then flat over each cell, with cliffs of water and pockets of air between
	 * cells, and the ice of a cold sea showed them as broken shelves. It also built a stone barrier between the water
	 * of one cell and the air of the next, which stood as a ridge in the open sea. In the rounded band, the open space
	 * near the sea surface takes the sea of its own column. A barrier near the sea also turns to sea up to one aquifer
	 * cell in from the band: a cell centered past the edge has no sea, and with a small rounding its barrier stood on
	 * the face, short of the band, as strips of land along the diagonal.
	 */
	// shortcut: 1.21.1 doFill delegates to NoiseChunk.getInterpolatedState() instead of calling Aquifer.computeSubstance(IIID); port to NoiseChunk if sea-edge ridges appear.

	// shortcut: 1.21.1 spawn search uses Climate.Sampler.findSpawnPosition() instead of NoiseBasedChunkGenerator.getOrigin(); port spawn-face selection there if spawn lands off-face.

	/**
	 * Structures take their height from this column of the terrain density, before the space outside the wedge is
	 * cleared. Past an edge that space holds the next face, which stands as a wall up to the top of the cube, and a
	 * village placed on it floats in the sky of that face. The column reads air there, as the generated chunk does.
	 */
	/**
	 * A structure is laid out on the flat plane of its face, and the plane past an edge is folded onto the neighbor
	 * face (see {@link SeamFold}). The ground of that part is the ground of the neighbor face at the folded column.
	 */
	@WrapMethod(method = "iterateNoiseColumn")
	private OptionalInt cubism$foldedColumn(
		LevelHeightAccessor heights, RandomState randomState, int x, int z, @Nullable MutableObject<NoiseColumn> column,
		@Nullable Predicate<BlockState> tester, Operation<OptionalInt> original
	) {
		SeamLayout layout = SeamLayout.of((NoiseBasedChunkGenerator) (Object) this);
		if (layout == null) {
			return original.call(heights, randomState, x, z, column, tester);
		}
		boolean prev = CUBISM$IN_ITERATE_COLUMN.get();
		CUBISM$IN_ITERATE_COLUMN.set(true);
		try {
			SeamFold.Fold fold = layout.foldOfColumn(x, z);
			if (fold != null) {
				return original.call(heights, randomState, fold.x(x, z), fold.z(x, z), column, tester);
			}
			return original.call(heights, randomState, x, z, column, tester);
		} finally {
			CUBISM$IN_ITERATE_COLUMN.set(prev);
		}
	}

	/** Space has no terrain, see {@code SpaceChunksMixin}. */
	@Inject(method = "fillFromNoise", at = @At("HEAD"), cancellable = true)
	private void cubism$noTerrainInSpace(
		Blender blender, RandomState randomState, StructureManager structureManager, ChunkAccess chunk,
		CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir
	) {
		SeamLayout layout = SeamLayout.of((NoiseBasedChunkGenerator) (Object) this);
		if (layout != null && layout.inSpace(chunk.getPos().getMiddleBlockX(), chunk.getPos().getMiddleBlockZ())) {
			cir.setReturnValue(CompletableFuture.completedFuture(chunk));
		}
	}

	@Inject(method = "spawnOriginalMobs", at = @At("HEAD"), cancellable = true)
	private void cubism$noMobsInSpace(WorldGenRegion region, CallbackInfo ci) {
		SeamLayout layout = SeamLayout.of((NoiseBasedChunkGenerator) (Object) this);
		if (layout != null && layout.inSpace(region.getCenter().getMiddleBlockX(), region.getCenter().getMiddleBlockZ())) {
			ci.cancel();
		}
	}

	@ModifyReturnValue(method = "fillFromNoise", at = @At("RETURN"))
	private CompletableFuture<ChunkAccess> cubism$clearOutsideWedge(CompletableFuture<ChunkAccess> future) {
		SeamLayout layout = SeamLayout.of((NoiseBasedChunkGenerator) (Object) this);
		if (layout == null) {
			return future;
		}
		var defaultFluid = ((NoiseBasedChunkGenerator) (Object) this).generatorSettings().value().defaultFluid();
		boolean fluidCore = defaultFluid.is(dev.cubism.gas.GasFluids.DENSE_GAS_BLOCK.get())
			|| (!layout.nether && defaultFluid.is(Blocks.LAVA));
		return future.thenApply(chunk -> {
			if (layout.inSpace(chunk.getPos().getMiddleBlockX(), chunk.getPos().getMiddleBlockZ())) {
				return chunk;
			}
			if (layout.flat() != null) {
				fillFlat(chunk, layout, layout.flat());
			}
			if (fluidCore) {
				cubism$fillSphericBedrockCore(chunk, layout, 10.0);
			}
			clearOutsideWedge(chunk, layout);
			return chunk;
		});
	}

	@Unique
	private static void cubism$fillSphericBedrockCore(ChunkAccess chunk, SeamLayout layout, double coreRadius) {
		int minX = chunk.getPos().getMinBlockX();
		int minZ = chunk.getPos().getMinBlockZ();
		int rCeil = (int) Math.ceil(coreRadius);
		if (minZ > rCeil || minZ + 15 < -rCeil) {
			return;
		}
		int region = layout.regionAt(minX + 8, minZ + 8);
		if (region < 0 || region == SeamLayout.SPACE) {
			return;
		}
		int ox = layout.offsetX(region);
		if (minX > ox + rCeil || minX + 15 < ox - rCeil) {
			return;
		}
		double r2 = coreRadius * coreRadius;
		BlockState bedrock = Blocks.BEDROCK.defaultBlockState();
		int minY = Math.max(chunk.getMinBuildHeight(), layout.centerY - rCeil);
		int maxY = Math.min(chunk.getMaxBuildHeight() - 1, layout.centerY + rCeil);
		for (int x = 0; x < 16; x++) {
			double dx = (minX + x) - ox;
			double dx2 = dx * dx;
			if (dx2 > r2) {
				continue;
			}
			for (int z = 0; z < 16; z++) {
				double dz = minZ + z;
				double dxz2 = dx2 + dz * dz;
				if (dxz2 > r2) {
					continue;
				}
				for (int y = minY; y <= maxY; y++) {
					double dy = y - layout.centerY;
					if (dxz2 + dy * dy <= r2) {
						LevelChunkSection section = chunk.getSection(chunk.getSectionIndex(y));
						if (section.getBlockState(x, y & 15, z) != bedrock) {
							section.setBlockState(x, y & 15, z, bedrock, false);
						}
					}
				}
			}
		}
	}

	/** A flat cube skips the surface rules and the caves: {@link #fillFlat} sets every block. */
	@Inject(method = {"buildSurface", "applyCarvers"}, at = @At("HEAD"), cancellable = true)
	private void cubism$flatSkips(CallbackInfo ci) {
		SeamLayout layout = SeamLayout.of((NoiseBasedChunkGenerator) (Object) this);
		if (layout != null && layout.flat() != null) {
			ci.cancel();
		}
	}

	private static void fillFlat(ChunkAccess chunk, SeamLayout layout, dev.cubism.worldgen.FlatLayers flat) {
		int minX = chunk.getPos().getMinBlockX();
		int minZ = chunk.getPos().getMinBlockZ();
		for (int x = 0; x < 16; x++) {
			for (int z = 0; z < 16; z++) {
				if (!layout.inRegion(minX + x, minZ + z)) {
					continue;
				}
				for (int y = chunk.getMinBuildHeight(); y < chunk.getMaxBuildHeight(); y++) {
					BlockState state = flat.at(layout.depthAt(minX + x, y, minZ + z), layout.deepslateDepth, layout.coreDepth - CoreCavern.BEDROCK_TOP);
					LevelChunkSection section = chunk.getSection(chunk.getSectionIndex(y));
					if (section.getBlockState(x, y & 15, z) != state) {
						section.setBlockState(x, y & 15, z, state, false);
					}
				}
			}
		}
		EnumSet<Heightmap.Types> types = EnumSet.noneOf(Heightmap.Types.class);
		for (var entry : chunk.getHeightmaps()) {
			types.add(entry.getKey());
			chunk.setHeightmap(entry.getKey(), new long[entry.getValue().getRawData().length]);
		}
		Heightmap.primeHeightmaps(chunk, types);
	}

	private static void clearOutsideWedge(ChunkAccess chunk, SeamLayout layout) {
		BlockState air = Blocks.AIR.defaultBlockState();
		int minX = chunk.getPos().getMinBlockX();
		int minZ = chunk.getPos().getMinBlockZ();
		boolean changed = false;
		for (int x = 0; x < 16; x++) {
			for (int z = 0; z < 16; z++) {
				// The wedge widens upward, so each column is outside up to some height and inside above it.
				for (int y = chunk.getMinBuildHeight(); y < chunk.getMaxBuildHeight() && !layout.insideWedge(minX + x, y, minZ + z); y++) {
					LevelChunkSection section = chunk.getSection(chunk.getSectionIndex(y));
					if (!section.getBlockState(x, y & 15, z).isAir()) {
						section.setBlockState(x, y & 15, z, air, false);
						changed = true;
					}
				}
			}
		}
		if (changed) {
			EnumSet<Heightmap.Types> types = EnumSet.noneOf(Heightmap.Types.class);
			for (var entry : chunk.getHeightmaps()) {
				types.add(entry.getKey());
				chunk.setHeightmap(entry.getKey(), new long[entry.getValue().getRawData().length]);
			}
			Heightmap.primeHeightmaps(chunk, types);
		}
		var postLists = chunk.getPostProcessing();
		var chunkPos = chunk.getPos();
		for (int i = 0; i < postLists.length; i++) {
			var list = postLists[i];
			if (list == null || list.isEmpty()) {
				continue;
			}
			int sectionY = chunk.getSectionYFromSectionIndex(i);
			for (int j = list.size() - 1; j >= 0; j--) {
				BlockPos pos = net.minecraft.world.level.chunk.ProtoChunk.unpackOffsetCoordinates(list.getShort(j), sectionY, chunkPos);
				if (!layout.insideWedge(pos.getX(), pos.getY(), pos.getZ())) {
					list.removeShort(j);
				}
			}
		}
	}
}
