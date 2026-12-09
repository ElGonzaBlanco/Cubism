package dev.cubism.compat.sable.mixin;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.plot.PlotChunkHolder;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.BooleanSupplier;

/**
 * Prevents vanilla {@link ChunkMap} ticket expiration (e.g. {@code POST_TELEPORT} tickets from entities teleported onto
 * a transferred sublevel) from unloading active Sable {@link PlotChunkHolder}s, which would otherwise drop them from
 * {@code visibleChunkMap} and stop {@code broadcastChanges} from sending block-break updates to clients.
 */
@Mixin(ChunkMap.class)
public abstract class SableChunkMapMixin {
	@Shadow @Final ServerLevel level;
	@Shadow @Final private Long2ObjectLinkedOpenHashMap<ChunkHolder> updatingChunkMap;
	@Shadow @Final private Long2ObjectLinkedOpenHashMap<ChunkHolder> pendingUnloads;
	@Shadow @Final private LongSet toDrop;
	@Shadow private boolean modified;

	@Inject(method = "processUnloads", at = @At("HEAD"))
	private void cubism$restorePlotChunksBeforeUnload(BooleanSupplier hasMoreTime, CallbackInfo ci) {
		if (this.toDrop.isEmpty()) {
			return;
		}
		SubLevelContainer container = SubLevelContainer.getContainer(this.level);
		LongIterator it = this.toDrop.iterator();
		while (it.hasNext()) {
			long chunkPos = it.nextLong();
			ChunkHolder holder = this.pendingUnloads.get(chunkPos);
			if (holder == null) {
				holder = this.updatingChunkMap.get(chunkPos);
			}
			if (holder instanceof PlotChunkHolder plotHolder
				&& container.getChunkHolder(plotHolder.getPos()) == plotHolder) {
				it.remove();
				this.pendingUnloads.remove(chunkPos);
				this.updatingChunkMap.put(chunkPos, plotHolder);
				plotHolder.setTicketLevel(31);
				this.modified = true;
			}
		}
	}

	@Inject(method = "scheduleUnload", at = @At("HEAD"), cancellable = true)
	private void cubism$protectPlotChunkUnload(long chunkPos, ChunkHolder holder, CallbackInfo ci) {
		if (holder instanceof PlotChunkHolder plotHolder
			&& SubLevelContainer.getContainer(this.level).getChunkHolder(plotHolder.getPos()) == plotHolder) {
			this.updatingChunkMap.put(chunkPos, plotHolder);
			this.pendingUnloads.remove(chunkPos);
			plotHolder.setTicketLevel(31);
			this.modified = true;
			ci.cancel();
		}
	}
}
