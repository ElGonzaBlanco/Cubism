package dev.cubism.client.compat.sable;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import net.minecraft.client.multiplayer.ClientLevel;

/** Calls into Sable. Only reached when Sable is installed. */
public final class SableLink {
	private SableLink() {}

	/** True when {@code (chunkX, chunkZ)} is inside Sable's sublevel plot grid rather than the cube world. */
	public static boolean isPlotChunk(ClientLevel level, int chunkX, int chunkZ) {
		return SubLevelContainer.getContainer(level).inBounds(chunkX, chunkZ);
	}
}
