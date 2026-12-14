package dev.cubism.client.compat.distanthorizons.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.seibel.distanthorizons.api.enums.rendering.EDhApiTerrainRenderPass;
import com.seibel.distanthorizons.api.interfaces.render.renderDef.IDhApiTerrainRenderer;
import com.seibel.distanthorizons.core.level.ClientLevelModule;
import com.seibel.distanthorizons.core.level.ClientLevelModule.ClientRenderState;
import com.seibel.distanthorizons.core.level.DhClientLevel;
import com.seibel.distanthorizons.core.level.DhClientServerLevel;
import com.seibel.distanthorizons.core.render.RenderBufferHandler;
import com.seibel.distanthorizons.core.render.RenderParam;
import com.seibel.distanthorizons.core.render.renderer.LodRenderer;
import com.seibel.distanthorizons.core.wrapperInterfaces.minecraft.IProfilerWrapper;
import dev.cubism.client.compat.distanthorizons.DhFaces;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Syncs the primary face's {@link RenderBufferHandler} before DH renders and draws all visible secondary cube faces.
 */
@Mixin(value = LodRenderer.class, remap = false)
public abstract class DhLodRendererMixin {
	@Inject(
		method = "renderTerrain(Lcom/seibel/distanthorizons/core/render/RenderParam;Lcom/seibel/distanthorizons/core/wrapperInterfaces/minecraft/IProfilerWrapper;Z)V",
		at = @At("HEAD"),
		cancellable = true
	)
	private void cubism$syncPrimaryBeforeRender(RenderParam param, IProfilerWrapper profiler, boolean deferred, CallbackInfo ci) {
		var mcLevel = net.minecraft.client.Minecraft.getInstance().level;
		if (mcLevel != null) {
			var planet = dev.cubism.space.PlanetRegistry.byDimension(mcLevel.dimension(), true);
			if (planet != null && planet.gasGiant()) {
				ci.cancel();
				return;
			}
		}
		ClientLevelModule clientside = null;
		if (param.dhClientLevel instanceof DhClientLevel dhLevel) {
			clientside = dhLevel.clientside;
		} else if (param.dhClientLevel instanceof DhClientServerLevel dhLevel) {
			clientside = dhLevel.clientside;
		}
		if (clientside != null) {
			DhFaces.syncPrimaryState(param.dhClientLevel, clientside.fullDataSourceProvider, clientside.ClientRenderStateRef, false);
			ClientRenderState active = clientside.ClientRenderStateRef.get();
			if (active != null) {
				param.renderBufferHandler = active.renderBufferHandler;
			}
		}
	}

	@WrapOperation(
		method = "renderTerrain(Lcom/seibel/distanthorizons/core/render/RenderParam;Lcom/seibel/distanthorizons/core/wrapperInterfaces/minecraft/IProfilerWrapper;Z)V",
		at = @At(
			value = "INVOKE",
			target = "Lcom/seibel/distanthorizons/core/render/renderer/LodRenderer;renderTerrain(Lcom/seibel/distanthorizons/api/interfaces/render/renderDef/IDhApiTerrainRenderer;Lcom/seibel/distanthorizons/core/render/RenderBufferHandler;Lcom/seibel/distanthorizons/core/render/RenderParam;Lcom/seibel/distanthorizons/api/enums/rendering/EDhApiTerrainRenderPass;)V"
		)
	)
	private void cubism$renderAllFaces(
		LodRenderer instance, IDhApiTerrainRenderer terrainRenderer, RenderBufferHandler bufferHandler, RenderParam param,
		EDhApiTerrainRenderPass pass, Operation<Void> original
	) {
		if (pass == EDhApiTerrainRenderPass.OPAQUE) {
			DhFaces.renderSpacePlanetDepth(param);
		}
		DhFaces.setPrimaryActiveRender(param.exactCameraPosition.x, param.exactCameraPosition.y, param.exactCameraPosition.z);
		try {
			original.call(instance, terrainRenderer, bufferHandler, param, pass);
		} finally {
			DhFaces.clearActiveRender();
		}
		DhFaces.renderSecondary(instance, terrainRenderer, param, pass, original);
	}
}
