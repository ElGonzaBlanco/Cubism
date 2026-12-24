package dev.cubism.compat.sable;

import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamStates;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

/**
 * Folds main-world chunk sections across cube seams before Sable bakes them into Rapier terrain colliders.
 */
public final class SeamColliders {
	private SeamColliders() {}

	public static LevelChunkSection foldSection(Level level, LevelChunkSection section, int sectionX, int sectionY, int sectionZ) {
		SeamLayout layout = SeamLayout.of(level);
		if (layout == null) {
			return section;
		}
		int x0 = sectionX << 4;
		int y0 = sectionY << 4;
		int z0 = sectionZ << 4;
		int x1 = x0 + 15;
		int y1 = y0 + 15;
		int z1 = z0 + 15;
		if (!layout.inRegion(x0, z0) && !layout.inRegion(x1, z0) && !layout.inRegion(x0, z1) && !layout.inRegion(x1, z1)) {
			return section;
		}
		if (layout.insideWedge(x0, y0, z0) && layout.insideWedge(x1, y0, z0)
			&& layout.insideWedge(x0, y0, z1) && layout.insideWedge(x1, y0, z1)
			&& layout.insideWedge(x0, y1, z0) && layout.insideWedge(x1, y1, z0)
			&& layout.insideWedge(x0, y1, z1) && layout.insideWedge(x1, y1, z1)) {
			return section;
		}
		LevelChunkSection folded = new LevelChunkSection(level.registryAccess().registryOrThrow(Registries.BIOME));
		int[] owner = new int[3];
		BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
		ChunkSource chunkSource = level.getChunkSource();
		int cachedCx = Integer.MIN_VALUE;
		int cachedCz = Integer.MIN_VALUE;
		LevelChunk cachedChunk = null;
		for (int ly = 0; ly < 16; ly++) {
			int wy = y0 + ly;
			for (int lz = 0; lz < 16; lz++) {
				int wz = z0 + lz;
				for (int lx = 0; lx < 16; lx++) {
					int wx = x0 + lx;
					BlockState state;
					if (layout.insideWedge(wx, wy, wz)) {
						state = section.getBlockState(lx, ly, lz);
					} else if (layout.ownerStorage(wx, wy, wz, owner)) {
						int cx = owner[0] >> 4;
						int cz = owner[2] >> 4;
						if (cx != cachedCx || cz != cachedCz) {
							cachedCx = cx;
							cachedCz = cz;
							// Non-blocking lookup: getChunk(..., FULL, false) still stalls in managedBlock under C2ME.
							cachedChunk = chunkSource.getChunkNow(cx, cz);
						}
						BlockState ownerState = cachedChunk != null ? cachedChunk.getBlockState(mpos.set(owner[0], owner[1], owner[2])) : Blocks.AIR.defaultBlockState();
						if (ownerState.isAir()) {
							continue;
						}
						state = SeamStates.turnForMesh(layout, ownerState, layout.faceIndexAt(owner[0]), layout.faceIndexAt(wx));
					} else {
						continue;
					}
					if (!state.isAir()) {
						folded.setBlockState(lx, ly, lz, state, false);
					}
				}
			}
		}
		return folded;
	}
}
