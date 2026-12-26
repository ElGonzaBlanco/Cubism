package dev.cubism.client.mixin.render;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.cubism.client.CubeFlight;
import dev.cubism.client.SeamClient;
import dev.cubism.client.debug.LoadTraceClient;
import dev.cubism.client.render.CubeClouds;
import dev.cubism.client.render.CubeSky;
import dev.cubism.client.render.CubeWeather;
import dev.cubism.client.render.SeamRenderer;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.time.CubeTime;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderBuffers;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Draws the seam terrain of neighbor cube faces alongside the vanilla camera-face terrain in 1.21.1.
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererMixin {
	@Shadow private @Nullable ClientLevel level;
	@Shadow private @Nullable ViewArea viewArea;
	@Shadow private @Nullable SectionRenderDispatcher sectionRenderDispatcher;
	@Shadow private @Nullable Frustum cullingFrustum;
	@Shadow @Final private ObjectArrayList<SectionRenderDispatcher.RenderSection> visibleSections;
	@Shadow @Final private EntityRenderDispatcher entityRenderDispatcher;
	@Shadow @Final private BlockEntityRenderDispatcher blockEntityRenderDispatcher;
	@Shadow @Final private RenderBuffers renderBuffers;
	@Shadow private @Nullable VertexBuffer starBuffer;
	@Shadow private int ticks;
	@Shadow @Final private Minecraft minecraft;
	@Shadow private boolean doesMobEffectBlockSky(Camera camera) {
		return false;
	}

	@Unique private @Nullable Matrix3f cubism$celestial;
	@Unique private float cubism$rainBrightness = 1.0F;
	@Unique private boolean cubism$blockChanging;

	@Inject(method = "allChanged", at = @At("HEAD"))
	private void cubism$resetSeams(CallbackInfo ci) {
		SeamRenderer.reset();
		CubeClouds.close();
		CubeSky.close();
		dev.cubism.client.render.SkyReflectionAtlas.close();
	}

	@Inject(method = {"blockChanged", "setBlocksDirty"}, at = @At("HEAD"))
	private void cubism$startBlockChange(CallbackInfo ci) {
		this.cubism$blockChanging = true;
	}

	@Inject(method = {"blockChanged", "setBlocksDirty"}, at = @At("RETURN"))
	private void cubism$endBlockChange(CallbackInfo ci) {
		this.cubism$blockChanging = false;
	}

	@Inject(method = "setSectionDirty(IIIZ)V", at = @At("HEAD"))
	private void cubism$markSeamSectionDirty(int x, int y, int z, boolean playerChanged, CallbackInfo ci) {
		boolean urgent = playerChanged || this.cubism$blockChanging;
		LoadTraceClient.count("dirty.sections");
		SeamRenderer.markDirty(x, y, z, urgent);
		SeamRenderer.markAcrossSeamDirty(x, y, z, urgent);
	}

	@Inject(method = "compileSections", at = @At("HEAD"))
	private void cubism$prepareSeams(Camera camera, CallbackInfo ci) {
		SeamRenderer.hideOtherFacesFromVanilla(this.visibleSections, camera.getPosition());
		SeamRenderer.tickFrame((LevelRenderer) (Object) this, this.level, this.viewArea, this.sectionRenderDispatcher, camera);
	}

	@WrapOperation(
		method = "renderLevel",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;renderSectionLayer(Lnet/minecraft/client/renderer/RenderType;DDDLorg/joml/Matrix4f;Lorg/joml/Matrix4f;)V")
	)
	private void cubism$renderSeamLayer(
		LevelRenderer self, RenderType renderType, double camX, double camY, double camZ,
		Matrix4f frustumMatrix, Matrix4f projectionMatrix, Operation<Void> original
	) {
		original.call(self, renderType, camX, camY, camZ, frustumMatrix, projectionMatrix);
		SeamRenderer.renderSeamLayer(
			self, this.visibleSections, this.level, this.cullingFrustum, renderType,
			camX, camY, camZ, frustumMatrix, projectionMatrix,
			(rt, x, y, z, fm, pm) -> original.call(self, rt, x, y, z, fm, pm)
		);
	}

	@WrapOperation(
		method = "renderLevel",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/EntityRenderDispatcher;shouldRender(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/culling/Frustum;DDD)Z")
	)
	private <E extends Entity> boolean cubism$shouldRenderAcrossSeam(
		EntityRenderDispatcher dispatcher, E entity, Frustum frustum, double camX, double camY, double camZ, Operation<Boolean> original
	) {
		return original.call(dispatcher, entity, frustum, camX, camY, camZ)
			|| SeamRenderer.shouldRenderEntityAcrossSeam(entity, camX, camY, camZ);
	}

	@WrapOperation(
		method = "renderLevel",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;isSectionCompiled(Lnet/minecraft/core/BlockPos;)Z")
	)
	private boolean cubism$seamSectionCompiled(LevelRenderer self, BlockPos pos, Operation<Boolean> original) {
		return original.call(self, pos) || SeamRenderer.isSeamSectionCompiled(pos);
	}

	@WrapOperation(
		method = "renderLevel",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;renderEntity(Lnet/minecraft/world/entity/Entity;DDDFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;)V")
	)
	private void cubism$entityAcrossSeam(
		LevelRenderer self, Entity entity, double camX, double camY, double camZ, float partialTicks,
		PoseStack poseStack, MultiBufferSource bufferSource, Operation<Void> original
	) {
		SeamLayout layout = SeamClient.layout;
		int cameraFace = layout == null ? -1 : SeamInteraction.regionFace(layout, camX, camZ);
		int face = layout == null ? -1 : SeamInteraction.regionFace(layout, entity.getX(), entity.getZ());
		if (cameraFace < 0 || face < 0 || face == cameraFace) {
			if (SeamRenderer.torn(entity)) {
				entity.xOld = entity.getX();
				entity.yOld = entity.getY();
				entity.zOld = entity.getZ();
			}
			poseStack.pushPose();
			SeamRenderer.keepOwnLight(poseStack, entity.getX(), entity.getY() + entity.getBbHeight() / 2.0, entity.getZ());
			original.call(self, entity, camX, camY, camZ, partialTicks, poseStack, bufferSource);
			poseStack.popPose();
			return;
		}
		if (entity.tickCount == 0 || SeamRenderer.torn(entity)) {
			entity.xOld = entity.getX();
			entity.yOld = entity.getY();
			entity.zOld = entity.getZ();
		}
		int[] motion = layout.motion(face, cameraFace);
		poseStack.pushPose();
		SeamRenderer.applyMotion(poseStack, motion, new Vec3(camX, camY, camZ), true);
		SeamRenderer.keepOwnLight(poseStack, entity.getX(), entity.getY() + entity.getBbHeight() / 2.0, entity.getZ());
		Quaternionf orientation = new Quaternionf(this.entityRenderDispatcher.cameraOrientation());
		this.entityRenderDispatcher.overrideCameraOrientation(SeamRenderer.motionRotation(motion).conjugate().mul(orientation));
		try {
			original.call(self, entity, 0.0, 0.0, 0.0, partialTicks, poseStack, bufferSource);
		} finally {
			this.entityRenderDispatcher.overrideCameraOrientation(orientation);
			poseStack.popPose();
		}
	}

	@Inject(
		method = "renderLevel",
		at = @At(value = "INVOKE_STRING", target = "Lnet/minecraft/util/profiling/ProfilerFiller;popPush(Ljava/lang/String;)V", args = "ldc=destroyProgress")
	)
	private void cubism$renderSeamBlockEntities(
		DeltaTracker deltaTracker, boolean renderBlockOutline, Camera camera, net.minecraft.client.renderer.GameRenderer gameRenderer,
		net.minecraft.client.renderer.LightTexture lightTexture, Matrix4f frustumMatrix, Matrix4f projectionMatrix,
		CallbackInfo ci, @Local PoseStack poseStack
	) {
		SeamRenderer.renderSeamBlockEntities(
			this.blockEntityRenderDispatcher, camera.getPosition(), deltaTracker.getGameTimeDeltaPartialTick(false),
			poseStack, this.renderBuffers.bufferSource()
		);
	}

	/** A targeted block across a seam is stored in another face region. Its outline goes where the block shows. */
	@WrapOperation(method = "renderHitOutline", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;renderShape(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;Lnet/minecraft/world/phys/shapes/VoxelShape;DDDFFFF)V"))
	private void cubism$outlineAcrossSeam(
		PoseStack poseStack, VertexConsumer consumer, net.minecraft.world.phys.shapes.VoxelShape shape,
		double x, double y, double z, float r, float g, float b, float a, Operation<Void> original,
		PoseStack p, VertexConsumer c, Entity entity, double camX, double camY, double camZ, BlockPos pos, BlockState state
	) {
		SeamLayout layout = SeamClient.layout;
		int cameraFace = layout == null ? -1 : SeamInteraction.regionFace(layout, camX, camZ);
		int blockFace = layout == null ? -1 : SeamInteraction.regionFace(layout, pos.getX(), pos.getZ());
		if (cameraFace < 0 || blockFace < 0 || cameraFace == blockFace) {
			original.call(poseStack, consumer, shape, x, y, z, r, g, b, a);
		} else {
			poseStack.pushPose();
			SeamRenderer.applyMotion(poseStack, layout.motion(blockFace, cameraFace), new Vec3(camX, camY, camZ), false);
			original.call(poseStack, consumer, shape, (double) pos.getX(), (double) pos.getY(), (double) pos.getZ(), r, g, b, a);
			poseStack.popPose();
		}
	}

	@Unique private boolean cubism$skyPrepared;

	@Inject(method = "renderLevel", at = @At("HEAD"))
	private void cubism$prepareSky(
		DeltaTracker deltaTracker, boolean renderBlockOutline, Camera camera, net.minecraft.client.renderer.GameRenderer gameRenderer,
		net.minecraft.client.renderer.LightTexture lightTexture, Matrix4f frustumMatrix, Matrix4f projectionMatrix,
		CallbackInfo ci
	) {
		this.cubism$updateSky(camera, deltaTracker.getGameTimeDeltaPartialTick(false));
		this.cubism$skyPrepared = true;
	}

	@Inject(method = "renderSky", at = @At("HEAD"))
	private void cubism$extractSky(
		Matrix4f frustumMatrix, Matrix4f projectionMatrix, float partialTicks, Camera camera, boolean isFoggy, Runnable setupFog, CallbackInfo ci
	) {
		boolean prepared = this.cubism$skyPrepared;
		this.cubism$skyPrepared = false;
		if ((isFoggy && CubeSky.orbit() <= 0.0F && this.level != null && this.level.effects().skyType() == DimensionSpecialEffects.SkyType.NORMAL)
			|| camera.getFluidInCamera() == FogType.POWDER_SNOW || camera.getFluidInCamera() == FogType.LAVA || this.doesMobEffectBlockSky(camera)) {
			cubism$celestial = null;
			CubeSky.setCelestial(null);
			return;
		}
		if (!prepared) {
			this.cubism$updateSky(camera, partialTicks);
		}
	}

	@Unique
	private void cubism$updateSky(Camera camera, float partialTicks) {
		cubism$celestial = null;
		CubeSky.setCelestial(null);
		if (this.level == null) {
			CubeSky.reset();
			return;
		}
		if (dev.cubism.space.PlanetRegistry.isSpace(this.level)) {
			double worldTicks = dev.cubism.space.SolarSystem.worldTicks(this.level, partialTicks);
			Vec3 cam = camera.getPosition();
			org.joml.Vector3f sunDir = dev.cubism.space.SolarSystem.sunDirectionFrom(cam.x, cam.y, cam.z);
			cubism$celestial = dev.cubism.space.SolarSystem.celestialBasisFromSun(sunDir);
			CubeSky.setCelestial(cubism$celestial);
			CubeSky.extractInterplanetary(cam, worldTicks);
			cubism$rainBrightness = 1.0F;
			return;
		}
		SeamLayout layout = SeamLayout.of(this.level);
		if (layout == null) {
			CubeSky.reset();
			return;
		}
		double worldTicks = dev.cubism.space.SolarSystem.worldTicks(this.level, partialTicks);
		double planetTicks = CubeTime.planetTicks(this.level, worldTicks);
		cubism$celestial = CubeTime.celestial(layout, layout.regionOfX(Mth.floor(camera.getPosition().x)), planetTicks);
		CubeSky.setCelestial(cubism$celestial);
		Entity body = camera.getEntity();
		CubeSky.extract(this.level, camera.getPosition(), body == null ? camera.getPosition() : CubeFlight.timeFocus(body, partialTicks), worldTicks, planetTicks, partialTicks);
		cubism$rainBrightness = 1.0F - this.level.getRainLevel(partialTicks);
	}

	@WrapOperation(
		method = "renderSky",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/VertexBuffer;drawWithShader(Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;Lnet/minecraft/client/renderer/ShaderInstance;)V", ordinal = 0)
	)
	private void cubism$renderSpaceAndAir(
		VertexBuffer buffer, Matrix4f modelView, Matrix4f projection, ShaderInstance shader, Operation<Void> original,
		@Local(argsOnly = true) Runnable setupFog
	) {
		if (cubism$celestial == null || !CubeSky.active()) {
			original.call(buffer, modelView, projection, shader);
			return;
		}
		boolean irisSky = CubeSky.irisPlanetSky();
		float spaceVis = irisSky ? CubeSky.irisSpaceVisibility() : 1.0F;
		if (irisSky) {
			dev.cubism.client.render.SkyReflectionAtlas.capture(spaceVis, this.cubism$rainBrightness);
		}
		CubeSky.renderSpace(modelView, projection);
		if (!irisSky) {
			this.cubism$drawStars(modelView, projection, CubeSky.starMax(), setupFog);
		}
		CubeSky.renderOtherPlanets(modelView, projection, spaceVis);
		CubeSky.renderAsteroidRing(modelView, projection, spaceVis);
		CubeSky.renderAir(modelView, projection);
	}

	@Unique
	private void cubism$drawStars(Matrix4f modelView, Matrix4f projection, float brightness, Runnable setupFog) {
		if (this.starBuffer == null || cubism$celestial == null || brightness <= 0.0F) {
			return;
		}
		FogRenderer.setupNoFog();
		RenderSystem.enableBlend();
		RenderSystem.blendFuncSeparate(
			GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE,
			GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ZERO
		);
		RenderSystem.setShaderColor(brightness, brightness, brightness, brightness);
		Matrix3f starRot = CubeSky.starRotation();
		Matrix4f starMat = starRot != null
			? new Matrix4f(modelView).mul(new Matrix4f().rotate(new Quaternionf().setFromNormalized(starRot)))
			: new Matrix4f(modelView);
		this.starBuffer.bind();
		this.starBuffer.drawWithShader(starMat, projection, GameRenderer.getPositionShader());
		VertexBuffer.unbind();
		RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
		RenderSystem.disableBlend();
		RenderSystem.defaultBlendFunc();
		setupFog.run();
	}

	@Inject(method = "renderSky", at = @At("RETURN"))
	private void cubism$renderNonNormalSpace(
		Matrix4f frustumMatrix, Matrix4f projectionMatrix, float partialTicks, Camera camera, boolean isFoggy, Runnable setupFog, CallbackInfo ci
	) {
		if (this.level == null || (this.level.effects().skyType() == DimensionSpecialEffects.SkyType.NORMAL && !isFoggy)) {
			return;
		}
		if (cubism$celestial == null || !CubeSky.active() || CubeSky.orbit() <= 0.0F) {
			return;
		}
		float orbit = CubeSky.orbit();
		float spaceAlpha = Math.max(Math.min(2.0F * orbit, 1.0F), CubeSky.fogClear());
		CubeSky.renderSpace(frustumMatrix, projectionMatrix, spaceAlpha);
		this.cubism$drawStars(frustumMatrix, projectionMatrix, spaceAlpha, setupFog);
		CubeSky.renderOtherPlanets(frustumMatrix, projectionMatrix, spaceAlpha);
		if (!CubeSky.interplanetary()) {
			CubeSky.renderSun(frustumMatrix, projectionMatrix, 1.0F, spaceAlpha);
		}
		CubeSky.renderPlanet(frustumMatrix, projectionMatrix);
	}

	@WrapOperation(
		method = "renderSky",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/DimensionSpecialEffects;getSunriseColor(FF)[F")
	)
	private float @Nullable [] cubism$skipGlowFan(DimensionSpecialEffects effects, float timeOfDay, float partialTicks, Operation<float[]> original) {
		if (cubism$celestial != null && CubeSky.active()) {
			return null;
		}
		return original.call(effects, timeOfDay, partialTicks);
	}

	@WrapOperation(
		method = "renderSky",
		at = @At(value = "INVOKE", target = "Lcom/mojang/math/Axis;rotationDegrees(F)Lorg/joml/Quaternionf;", ordinal = 3)
	)
	private Quaternionf cubism$skipVanillaSunYTurn(Axis axis, float degrees, Operation<Quaternionf> original) {
		return cubism$celestial != null ? new Quaternionf() : original.call(axis, degrees);
	}

	@WrapOperation(
		method = "renderSky",
		at = @At(value = "INVOKE", target = "Lcom/mojang/math/Axis;rotationDegrees(F)Lorg/joml/Quaternionf;", ordinal = 4)
	)
	private Quaternionf cubism$orientSunAndMoon(Axis axis, float degrees, Operation<Quaternionf> original) {
		return cubism$celestial != null ? new Quaternionf().setFromNormalized(cubism$celestial) : original.call(axis, degrees);
	}

	@WrapOperation(
		method = "renderSky",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/BufferUploader;drawWithShader(Lcom/mojang/blaze3d/vertex/MeshData;)V", ordinal = 1)
	)
	private void cubism$renderSunCube(
		MeshData meshData, Operation<Void> original,
		@Local(argsOnly = true, ordinal = 0) Matrix4f frustumMatrix,
		@Local(argsOnly = true, ordinal = 1) Matrix4f projectionMatrix
	) {
		if (cubism$celestial != null && CubeSky.active()) {
			meshData.close();
			if (!CubeSky.interplanetary()) {
				CubeSky.renderSun(frustumMatrix, projectionMatrix, cubism$rainBrightness, 1.0F);
			}
			return;
		}
		original.call(meshData);
	}

	@WrapOperation(
		method = "renderSky",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/BufferUploader;drawWithShader(Lcom/mojang/blaze3d/vertex/MeshData;)V", ordinal = 2)
	)
	private void cubism$skipMoon(MeshData meshData, Operation<Void> original) {
		if (cubism$celestial != null && CubeSky.active()) {
			meshData.close();
			return;
		}
		original.call(meshData);
	}

	@WrapOperation(
		method = "renderSky",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/VertexBuffer;drawWithShader(Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;Lnet/minecraft/client/renderer/ShaderInstance;)V", ordinal = 1)
	)
	private void cubism$skipLateStars(VertexBuffer buffer, Matrix4f modelView, Matrix4f projection, ShaderInstance shader, Operation<Void> original) {
		if (cubism$celestial == null || !CubeSky.active()) {
			original.call(buffer, modelView, projection, shader);
		}
	}

	@Inject(
		method = "renderSky",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;popPose()V", ordinal = 1)
	)
	private void cubism$renderPlanet(
		Matrix4f frustumMatrix, Matrix4f projectionMatrix, float partialTicks, Camera camera, boolean isFoggy, Runnable setupFog, CallbackInfo ci
	) {
		if (cubism$celestial != null && CubeSky.active()) {
			CubeSky.renderPlanet(frustumMatrix, projectionMatrix);
		}
	}

	@WrapOperation(
		method = "renderSky",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/VertexBuffer;drawWithShader(Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;Lnet/minecraft/client/renderer/ShaderInstance;)V", ordinal = 2)
	)
	private void cubism$skipDarkDisc(VertexBuffer buffer, Matrix4f modelView, Matrix4f projection, ShaderInstance shader, Operation<Void> original) {
		if (cubism$celestial == null || !CubeSky.active()) {
			original.call(buffer, modelView, projection, shader);
		}
	}

	@Inject(method = "renderClouds", at = @At("HEAD"), cancellable = true)
	private void cubism$renderCubeClouds(
		PoseStack poseStack, Matrix4f frustumMatrix, Matrix4f projectionMatrix, float partialTick,
		double camX, double camY, double camZ, CallbackInfo ci
	) {
		if (this.level == null || this.minecraft == null || SeamClient.layout == null) {
			return;
		}
		float bottomY = this.level.effects().getCloudHeight();
		if (Float.isNaN(bottomY)) {
			return;
		}
		poseStack.pushPose();
		poseStack.mulPose(frustumMatrix);
		boolean rendered = CubeClouds.render(
			this.level, poseStack, projectionMatrix, partialTick, camX, camY, camZ,
			this.level.getCloudColor(partialTick), this.minecraft.options.getCloudsType(), bottomY, this.ticks
		);
		poseStack.popPose();
		if (rendered) {
			ci.cancel();
		}
	}

	@Inject(method = "renderSnowAndRain", at = @At("HEAD"), cancellable = true)
	private void cubism$renderLeaningWeather(
		LightTexture lightTexture, float partialTick, double camX, double camY, double camZ, CallbackInfo ci
	) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null || this.level == null) {
			return;
		}
		CubeWeather.render(
			this.level, layout, lightTexture, partialTick, camX, camY, camZ,
			this.ticks, this.minecraft.options.graphicsMode().get().getId() >= 1
		);
		ci.cancel();
	}
}
