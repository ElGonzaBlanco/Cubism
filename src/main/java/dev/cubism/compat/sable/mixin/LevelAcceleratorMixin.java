package dev.cubism.compat.sable.mixin;

import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamStates;
import dev.ryanhcode.sable.util.LevelAccelerator;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Folds out-of-wedge block reads in Sable's {@link LevelAccelerator} so Rapier's terrain collider bakery and
 * neighbor-state checks see blocks from the owning cube face across seams.
 */
@Mixin(value = LevelAccelerator.class, remap = false)
public abstract class LevelAcceleratorMixin {
	@Shadow @Final private Level level;
	@Unique private @org.jspecify.annotations.Nullable SeamLayout cubism$layout;
	@Unique private boolean cubism$layoutChecked;
	@Unique private final int[] cubism$owner = new int[3];
	@Unique private final BlockPos.MutableBlockPos cubism$mpos = new BlockPos.MutableBlockPos();
	@Unique private int cubism$cachedCx = Integer.MIN_VALUE;
	@Unique private int cubism$cachedCz = Integer.MIN_VALUE;
	@Unique private ChunkAccess cubism$cachedChunk;

	@Inject(method = "clearCache", at = @At("HEAD"))
	private void cubism$clearOwnerCache(org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
		this.cubism$cachedCx = Integer.MIN_VALUE;
		this.cubism$cachedCz = Integer.MIN_VALUE;
		this.cubism$cachedChunk = null;
	}

	@Inject(
		method = "getBlockState(Lnet/minecraft/world/level/chunk/LevelChunk;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;",
		at = @At("HEAD"),
		cancellable = true
	)
	private void cubism$foldBlockState(LevelChunk chunk, BlockPos pos, CallbackInfoReturnable<BlockState> cir) {
		if (!this.cubism$layoutChecked) {
			this.cubism$layout = SeamLayout.of(this.level);
			this.cubism$layoutChecked = true;
		}
		SeamLayout layout = this.cubism$layout;
		int x = pos.getX();
		int y = pos.getY();
		int z = pos.getZ();
		if (layout == null || !layout.inRegion(x, z) || layout.insideWedge(x, y, z)) {
			return;
		}
		int[] owner = this.cubism$owner;
		if (!layout.ownerStorage(x, y, z, owner)) {
			return;
		}
		if (owner[1] < this.level.getMinBuildHeight() || owner[1] >= this.level.getMaxBuildHeight()) {
			cir.setReturnValue(Blocks.AIR.defaultBlockState());
			return;
		}
		int cx = owner[0] >> 4;
		int cz = owner[2] >> 4;
		if (cx != this.cubism$cachedCx || cz != this.cubism$cachedCz) {
			this.cubism$cachedCx = cx;
			this.cubism$cachedCz = cz;
			this.cubism$cachedChunk = this.level.getChunk(cx, cz, ChunkStatus.FULL, false);
		}
		BlockState ownerState = this.cubism$cachedChunk != null
			? this.cubism$cachedChunk.getBlockState(this.cubism$mpos.set(owner[0], owner[1], owner[2]))
			: Blocks.AIR.defaultBlockState();
		if (ownerState.isAir()) {
			cir.setReturnValue(ownerState);
			return;
		}
		cir.setReturnValue(SeamStates.turnForMesh(layout, ownerState, layout.faceIndexAt(owner[0]), layout.faceIndexAt(x)));
	}
}
