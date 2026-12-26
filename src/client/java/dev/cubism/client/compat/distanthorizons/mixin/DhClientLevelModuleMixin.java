package dev.cubism.client.compat.distanthorizons.mixin;

import com.seibel.distanthorizons.core.dataObjects.fullData.sources.FullDataSourceV2;
import com.seibel.distanthorizons.core.file.fullDatafile.V2.FullDataSourceProviderV2;
import com.seibel.distanthorizons.core.level.ClientLevelModule;
import com.seibel.distanthorizons.core.level.IDhClientLevel;
import dev.cubism.client.compat.distanthorizons.DhFaces;
import java.util.concurrent.atomic.AtomicReference;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Keeps Distant Horizons' secondary face quadtrees ticked, updated, and cleaned up alongside the primary face.
 */
@Mixin(value = ClientLevelModule.class, remap = false)
public abstract class DhClientLevelModuleMixin {
	@Shadow @Final private IDhClientLevel clientLevel;
	@Shadow @Final public FullDataSourceProviderV2 fullDataSourceProvider;
	@Shadow @Final public AtomicReference<ClientLevelModule.ClientRenderState> ClientRenderStateRef;

	@Inject(method = "clientTick", at = @At("HEAD"))
	private void cubism$syncPrimaryFace(CallbackInfo ci) {
		DhFaces.syncPrimaryState(this.clientLevel, this.fullDataSourceProvider, this.ClientRenderStateRef, true);
	}

	@Inject(method = "clientTick", at = @At("RETURN"))
	private void cubism$tickSecondaryFaces(CallbackInfo ci) {
		DhFaces.tickSecondary(this.clientLevel, this.fullDataSourceProvider, this.ClientRenderStateRef.get());
	}

	@Inject(method = "OnDataSourceUpdated(Lcom/seibel/distanthorizons/core/dataObjects/fullData/sources/FullDataSourceV2;)V", at = @At("RETURN"))
	private void cubism$onDataSourceUpdated(FullDataSourceV2 data, CallbackInfo ci) {
		DhFaces.onDataSourceUpdated(this.clientLevel, data);
	}

	@Inject(method = "reloadPos", at = @At("RETURN"))
	private void cubism$reloadPos(long pos, CallbackInfo ci) {
		DhFaces.reloadPos(this.clientLevel, pos);
	}

	@Inject(method = "clearRenderCache", at = @At("HEAD"))
	private void cubism$clearRenderCache(boolean clearAll, CallbackInfo ci) {
		DhFaces.clearRenderCache(this.clientLevel, clearAll);
	}

	@Inject(method = "stopRenderer", at = @At("RETURN"))
	private void cubism$stopRenderer(CallbackInfo ci) {
		DhFaces.close(this.clientLevel, this.ClientRenderStateRef.get());
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void cubism$close(CallbackInfo ci) {
		DhFaces.close(this.clientLevel, this.ClientRenderStateRef.get());
	}
}
