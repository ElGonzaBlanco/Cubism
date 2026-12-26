package dev.cubism.client.compat.sodium.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.cubism.client.SeamClient;
import dev.cubism.client.compat.sable.SableLink;
import dev.cubism.client.compat.sodium.SeamFaces;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.caffeinemc.mods.sodium.client.SodiumClientMod;
import net.caffeinemc.mods.sodium.client.gl.device.CommandList;
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.ChunkRenderMatrices;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.map.ChunkTracker;
import net.caffeinemc.mods.sodium.client.render.chunk.map.ChunkTrackerHolder;
import net.caffeinemc.mods.sodium.client.render.chunk.translucent_sorting.SortBehavior;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.caffeinemc.mods.sodium.client.services.PlatformRuntimeInformation;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderBuffers;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.server.level.BlockDestructionProgress;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.SortedSet;

/**
 * Gives Sodium a section manager per face region, routes chunks and rebuilds to the manager of their face, and draws
 * the faces next to the camera face folded over the seams. Only applies in a world with seams.
 */
@Mixin(value = SodiumWorldRenderer.class, remap = false)
public abstract class SodiumWorldRendererMixin {
	@Shadow private Minecraft client;
	@Shadow private ClientLevel level;
	@Shadow private int renderDistance;
	@Shadow private Vector3d lastCameraPos;
	@Shadow private RenderSectionManager renderSectionManager;

	@org.spongepowered.asm.mixin.Unique private boolean cubism$pendingMainDirty;

	@Shadow public void reload() {}

	@Inject(method = "initRenderer", at = @At("HEAD"), cancellable = true)
	private void cubism$initFaces(CommandList commandList, CallbackInfo ci) {
		if (SeamClient.layout == null) {
			return;
		}
		RenderSectionManager prev = this.renderSectionManager;
		SeamFaces.destroyAllBut(prev);
		if (prev != null) {
			try {
				prev.destroy();
			} catch (IllegalStateException ignored) {
			}
			this.renderSectionManager = null;
		}
		boolean useTranslucencySorting = !PlatformRuntimeInformation.getInstance().isDevelopmentEnvironment()
			|| SodiumClientMod.options().debug.terrainSortingEnabled;
		SortBehavior sort = useTranslucencySorting ? SortBehavior.DYNAMIC_DEFER_NEARBY_ZERO_FRAMES : SortBehavior.OFF;
		this.renderDistance = this.client.options.getEffectiveRenderDistance();
		int face = SeamFaces.faceOfCamera(this.client.gameRenderer.getMainCamera());
		SeamFaces.start(this.level, this.renderDistance, sort, face);
		this.renderSectionManager = SeamFaces.manager(face);
		ChunkTracker tracker = ChunkTrackerHolder.get(this.level);
		ChunkTracker.forEachChunk(tracker.getReadyChunks(), (x, z) -> {
			if (!SeamClient.SABLE || !SableLink.isPlotChunk(this.level, x, z)) {
				SeamFaces.manager(SeamFaces.faceOfChunk(x)).onChunkAdded(x, z);
			}
		});
		ci.cancel();
	}

	@Inject(method = "unloadLevel", at = @At("HEAD"))
	private void cubism$deleteFaces(CallbackInfo ci) {
		SeamFaces.destroyAllBut(this.renderSectionManager);
	}

	@Inject(method = "processChunkEvents", at = @At("HEAD"), cancellable = true)
	private void cubism$routeChunkEvents(CallbackInfo ci) {
		if (!SeamFaces.active()) {
			return;
		}
		SeamFaces.forEachManager(RenderSectionManager::beforeSectionUpdates);
		ChunkTrackerHolder.get(this.level).forEachEvent(
			(x, z) -> {
				if (!SeamClient.SABLE || !SableLink.isPlotChunk(this.level, x, z)) {
					SeamFaces.manager(SeamFaces.faceOfChunk(x)).onChunkAdded(x, z);
				}
			},
			(x, z) -> {
				if (SeamClient.SABLE && SableLink.isPlotChunk(this.level, x, z)) {
					return;
				}
				RenderSectionManager manager = SeamFaces.existing(SeamFaces.faceOfChunk(x));
				if (manager != null) {
					manager.onChunkRemoved(x, z);
				}
			});
		ci.cancel();
	}

	@Inject(method = "setupTerrain", at = @At("HEAD"))
	private void cubism$swapPrimary(Camera camera, Viewport viewport, boolean spectator, boolean updateChunksImmediately, CallbackInfo ci) {
		if (SeamClient.layout == null) {
			return;
		}
		if (!SeamFaces.active()) {
			this.reload();
		}
		int face = SeamFaces.faceOfCamera(camera);
		if (face != SeamFaces.primary()) {
			SeamFaces.setPrimary(face);
			this.renderSectionManager = SeamFaces.manager(face);
			this.renderSectionManager.markGraphDirty();
			this.lastCameraPos = null;
			this.cubism$pendingMainDirty = SeamClient.IRIS && dev.cubism.client.compat.iris.IrisLink.shadowsActive();
		} else if (this.cubism$pendingMainDirty && (!SeamClient.IRIS || !dev.cubism.client.compat.iris.IrisLink.shadowsActive())) {
			this.cubism$pendingMainDirty = false;
			this.renderSectionManager.markGraphDirty();
			this.lastCameraPos = null;
		}
	}

	@Inject(method = "setupTerrain", at = @At("TAIL"))
	private void cubism$driveFaces(Camera camera, Viewport viewport, boolean spectator, boolean updateChunksImmediately, CallbackInfo ci) {
		if (SeamFaces.active()) {
			SeamFaces.drive(camera, viewport, spectator, updateChunksImmediately, updateChunksImmediately ? this.renderDistance : 1);
		}
	}

	@Inject(method = "drawChunkLayer", at = @At("TAIL"))
	private void cubism$drawFaces(RenderType renderLayer, ChunkRenderMatrices matrices, double x, double y, double z, CallbackInfo ci) {
		if (SeamFaces.active()) {
			SeamFaces.draw(renderLayer, matrices);
		}
	}

	@Inject(method = "scheduleTerrainUpdate", at = @At("TAIL"))
	private void cubism$dirtyFaces(CallbackInfo ci) {
		if (SeamFaces.active()) {
			SeamFaces.forEachManager(RenderSectionManager::markGraphDirty);
		}
	}

	// Wrap the rebuild call instead of cancelling at HEAD so other mods' TAIL hooks (e.g. Sable sublevels) still run.
	@WrapOperation(
		method = "scheduleRebuildForChunk",
		at = @At(value = "INVOKE", target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/RenderSectionManager;scheduleRebuild(IIIZ)V")
	)
	private void cubism$routeRebuild(RenderSectionManager manager, int x, int y, int z, boolean playerChanged, Operation<Void> original) {
		if (SeamFaces.active() && (!SeamClient.SABLE || !SableLink.isPlotChunk(this.level, x, z))) {
			SeamFaces.manager(SeamFaces.faceOfChunk(x)).scheduleRebuild(x, y, z, playerChanged);
		} else {
			original.call(manager, x, y, z, playerChanged);
		}
	}

	@Inject(method = "isSectionReady", at = @At("HEAD"), cancellable = true)
	private void cubism$routeReady(int x, int y, int z, CallbackInfoReturnable<Boolean> cir) {
		if (SeamFaces.active() && (!SeamClient.SABLE || !SableLink.isPlotChunk(this.level, x, z))) {
			RenderSectionManager manager = SeamFaces.existing(SeamFaces.faceOfChunk(x));
			cir.setReturnValue(manager != null && manager.isSectionBuilt(x, y, z));
		}
	}

	@Inject(
		method = "renderBlockEntities(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/RenderBuffers;Lit/unimi/dsi/fastutil/longs/Long2ObjectMap;Lnet/minecraft/client/Camera;FLcom/llamalad7/mixinextras/sugar/ref/LocalBooleanRef;)V",
		at = @At("TAIL")
	)
	private void cubism$renderFaceBlockEntities(
		PoseStack poseStack, RenderBuffers bufferBuilders, Long2ObjectMap<SortedSet<BlockDestructionProgress>> blockBreakingProgressions,
		Camera camera, float tickDelta, LocalBooleanRef isGlowing, CallbackInfo ci
	) {
		if (SeamFaces.active()) {
			SeamFaces.renderBlockEntities(poseStack, bufferBuilders, blockBreakingProgressions, camera, tickDelta);
		}
	}
}
