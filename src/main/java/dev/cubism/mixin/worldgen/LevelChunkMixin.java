package dev.cubism.mixin.worldgen;

import dev.cubism.cube.SeamLayout;
import it.unimi.dsi.fastutil.shorts.ShortList;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Skips post-processing entries outside a face's wedge. Those blocks were cleared to air by
 * {@code clearOutsideWedge}, so running {@code level.setBlock(pos, air, 20)} on them would redirect across
 * the seam via {@code LevelMixin.cubism$setAcrossSeam} and carve air pockets into neighboring faces.
 */
@Mixin(LevelChunk.class)
public abstract class LevelChunkMixin {
	@Shadow @Final Level level;

	@Inject(method = "postProcessGeneration", at = @At("HEAD"))
	private void cubism$skipPostProcessingOutsideWedge(CallbackInfo ci) {
		SeamLayout layout = SeamLayout.of(this.level);
		if (layout == null) {
			return;
		}
		ChunkAccess self = (ChunkAccess) (Object) this;
		ChunkPos chunkPos = self.getPos();
		ShortList[] lists = self.getPostProcessing();
		for (int i = 0; i < lists.length; i++) {
			ShortList list = lists[i];
			if (list == null || list.isEmpty()) {
				continue;
			}
			int sectionY = self.getSectionYFromSectionIndex(i);
			for (int j = list.size() - 1; j >= 0; j--) {
				BlockPos pos = ProtoChunk.unpackOffsetCoordinates(list.getShort(j), sectionY, chunkPos);
				if (!layout.insideWedge(pos.getX(), pos.getY(), pos.getZ())) {
					list.removeShort(j);
				}
			}
		}
	}
}
