package dev.cubism.client.compat.distanthorizons.mixin;

import com.seibel.distanthorizons.common.wrappers.block.BlockStateWrapper_neoforge;
import com.seibel.distanthorizons.common.wrappers.chunk.ChunkWrapper_neoforge;
import com.seibel.distanthorizons.core.pos.DhChunkPos;
import com.seibel.distanthorizons.core.wrapperInterfaces.block.IBlockStateWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.misc.IMutableBlockPosWrapper;
import com.seibel.distanthorizons.core.wrapperInterfaces.world.ILevelWrapper;
import dev.cubism.client.SeamClient;
import dev.cubism.cube.SeamLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Mirrors blocks across the 45-degree diagonal wedge when Distant Horizons ingests chunks so coarse LODs
 * do not shrink or leave cut-off walls at seams (clipped cleanly at render time).
 */
@Mixin(value = ChunkWrapper_neoforge.class, remap = false)
public abstract class DhChunkWrapperMixin {
	@Shadow @Final private ChunkAccess chunk;
	@Shadow @Final private DhChunkPos chunkPos;
	@Shadow @Final private ILevelWrapper wrappedLevel;
	@Unique private SeamLayout cubism$layout;
	@Unique private boolean cubism$layoutResolved;
	@Unique private boolean cubism$allAir;
	@Unique private int cubism$wedgeSafeY = Integer.MAX_VALUE;
	@Unique private static final ThreadLocal<BlockPos.MutableBlockPos> CUBISM$MPOS =
		ThreadLocal.withInitial(BlockPos.MutableBlockPos::new);

	@Inject(method = "getBlockState(III)Lcom/seibel/distanthorizons/core/wrapperInterfaces/block/IBlockStateWrapper;", at = @At("HEAD"), cancellable = true)
	private void cubism$mirrorOutsideWedge(int relX, int relY, int relZ, CallbackInfoReturnable<IBlockStateWrapper> cir) {
		IBlockStateWrapper mirrored = this.cubism$outsideWedge(relX, relY, relZ);
		if (mirrored != null) {
			cir.setReturnValue(mirrored);
		}
	}

	@Inject(
		method = "getBlockState(IIILcom/seibel/distanthorizons/core/wrapperInterfaces/misc/IMutableBlockPosWrapper;Lcom/seibel/distanthorizons/core/wrapperInterfaces/block/IBlockStateWrapper;)Lcom/seibel/distanthorizons/core/wrapperInterfaces/block/IBlockStateWrapper;",
		at = @At("HEAD"),
		cancellable = true
	)
	private void cubism$mirrorOutsideWedgeFast(
		int relX, int relY, int relZ, IMutableBlockPosWrapper posWrapper, IBlockStateWrapper guess,
		CallbackInfoReturnable<IBlockStateWrapper> cir
	) {
		IBlockStateWrapper mirrored = this.cubism$outsideWedge(relX, relY, relZ);
		if (mirrored != null) {
			cir.setReturnValue(mirrored);
		}
	}

	@Unique
	private IBlockStateWrapper cubism$outsideWedge(int relX, int relY, int relZ) {
		if (!this.cubism$layoutResolved) {
			Object mcLevel = this.wrappedLevel != null ? this.wrappedLevel.getWrappedMcObject() : null;
			SeamLayout resolved = mcLevel instanceof Level level ? SeamLayout.of(level) : null;
			this.cubism$layout = resolved;
			if (resolved != null) {
				int x0 = this.chunkPos.getMinBlockX();
				int x1 = x0 + 15;
				int z0 = this.chunkPos.getMinBlockZ();
				int z1 = z0 + 15;
				if (!resolved.inRegion(x0, z0) && !resolved.inRegion(x1, z1)) {
					this.cubism$allAir = true;
				} else if (resolved.inRegion(x0, z0) && resolved.inRegion(x1, z1)) {
					int f0 = resolved.faceIndexAt(x0);
					if (f0 == resolved.faceIndexAt(x1)) {
						int ox = resolved.offsetX(f0);
						int maxLat = Math.max(
							Math.max(Math.abs(x0 - ox), Math.abs(x1 - ox)),
							Math.max(Math.abs(z0), Math.abs(z1))
						);
						if (maxLat <= resolved.radius + resolved.openHeight) {
							this.cubism$wedgeSafeY = resolved.centerY + maxLat + 1;
						}
					}
				}
			}
			this.cubism$layoutResolved = true;
		}
		SeamLayout layout = this.cubism$layout;
		if (layout == null) {
			return null;
		}
		if (this.cubism$allAir || relY > layout.surfaceY + layout.openHeight) {
			return BlockStateWrapper_neoforge.AIR;
		}
		if (relY >= this.cubism$wedgeSafeY) {
			return null;
		}
		int x = this.chunkPos.getMinBlockX() + relX;
		int z = this.chunkPos.getMinBlockZ() + relZ;
		if (!layout.inRegion(x, z)) {
			return BlockStateWrapper_neoforge.AIR;
		}
		int ox = layout.offsetX(layout.faceIndexAt(x));
		int limit = layout.radius + layout.openHeight;
		int lx = x - ox;
		if (Math.abs(lx) > limit || Math.abs(z) > limit) {
			return BlockStateWrapper_neoforge.AIR;
		}
		if (layout.insideWedge(x, relY, z)) {
			return null;
		}
		int ly = relY - layout.centerY;
		boolean alongX = Math.abs(lx) >= Math.abs(z);
		int mx = alongX ? ox + (lx >= 0 ? ly : -ly) : x;
		int mz = alongX ? z : (z >= 0 ? ly : -ly);
		int my = layout.centerY + (alongX ? Math.abs(lx) : Math.abs(z));
		if (my < this.chunk.getMinBuildHeight() || my >= this.chunk.getMaxBuildHeight() || !layout.insideWedge(mx, my, mz)) {
			return BlockStateWrapper_neoforge.AIR;
		}
		BlockPos.MutableBlockPos mpos = CUBISM$MPOS.get().set(mx, my, mz);
		BlockState state = null;
		if ((mx >> 4) == this.chunkPos.getX() && (mz >> 4) == this.chunkPos.getZ()) {
			state = this.chunk.getBlockState(mpos);
		} else if (this.chunk instanceof LevelChunk lc) {
			LevelChunk neighbor = lc.getLevel().getChunkSource().getChunkNow(mx >> 4, mz >> 4);
			if (neighbor != null) {
				state = neighbor.getBlockState(mpos);
			}
		}
		if (state == null || (!state.canOcclude() && state.getFluidState().isEmpty())) {
			return BlockStateWrapper_neoforge.AIR;
		}
		return BlockStateWrapper_neoforge.fromBlockState(state, this.wrappedLevel);
	}
}
