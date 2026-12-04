package dev.cubism.client.mixin.render;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.cubism.client.CubeFlight;
import dev.cubism.client.SeamClient;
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
	@Unique private int cubism$weatherFace = -1;
	@Unique private double cubism$weatherCamY;
	@Unique private boolean cubism$gatheringWeather;

	@Shadow private void renderSnowAndRain(LightTexture lightTexture, float partialTick, double camX, double camY, double camZ) {}

	@Inject(method = "allChanged", at = @At("HEAD"))
	private void cubism$resetSeams(CallbackInfo ci) {
		SeamRenderer.reset();
		CubeClouds.close();
	}

	@Inject(method = "setSectionDirty(IIIZ)V", at = @At("HEAD"))
	private void cubism$markSeamSectionDirty(int x, int y, int z, boolean playerChanged, CallbackInfo ci) {
		SeamRenderer.markDirty(x, y, z, playerChanged);
		SeamRenderer.markAcrossSeamDirty(x, y, z, playerChanged);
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
			original.call(poseStack, consumer, shape, pos.getX() - camX, pos.getY() - camY, pos.getZ() - camZ, r, g, b, a);
			poseStack.popPose();
		}
	}

	@Inject(method = "renderSky", at = @At("HEAD"))
	private void cubism$extractSky(
		Matrix4f frustumMatrix, Matrix4f projectionMatrix, float partialTicks, Camera camera, boolean isFoggy, Runnable setupFog, CallbackInfo ci
	) {
		cubism$celestial = null;
		CubeSky.setCelestial(null);
		if (this.level == null || isFoggy) {
			return;
		}
		FogType fogType = camera.getFluidInCamera();
		if (fogType == FogType.POWDER_SNOW || fogType == FogType.LAVA || this.doesMobEffectBlockSky(camera)) {
			return;
		}
		if (this.level.effects().skyType() != DimensionSpecialEffects.SkyType.NORMAL) {
			return;
		}
		SeamLayout layout = SeamLayout.of(this.level);
		if (layout == null) {
			return;
		}
		double ticks = this.level.getDayTime() + (this.level.tickRateManager().runsNormally() ? partialTicks : 0.0F);
		cubism$celestial = CubeTime.celestial(layout, layout.regionOfX(Mth.floor(camera.getPosition().x)), ticks);
		CubeSky.setCelestial(cubism$celestial);
		Entity body = camera.getEntity();
		CubeSky.extract(this.level, camera.getPosition(), body == null ? camera.getPosition() : CubeFlight.timeFocus(body, partialTicks), ticks, partialTicks);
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
		CubeSky.renderSpace(modelView, projection);
		if (this.starBuffer != null) {
			FogRenderer.setupNoFog();
			RenderSystem.enableBlend();
			RenderSystem.blendFuncSeparate(
				GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE,
				GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ZERO
			);
			float sb = CubeSky.starMax();
			RenderSystem.setShaderColor(sb, sb, sb, sb);
			Matrix4f starMat = new Matrix4f(modelView).mul(new Matrix4f().rotate(new Quaternionf().setFromNormalized(cubism$celestial)));
			this.starBuffer.bind();
			this.starBuffer.drawWithShader(starMat, projection, GameRenderer.getPositionShader());
			VertexBuffer.unbind();
			RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
			setupFog.run();
		}
		CubeSky.renderAir(modelView, projection);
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

	@Inject(
		method = "renderSky",
		at = @At(value = "FIELD", target = "Lnet/minecraft/client/renderer/LevelRenderer;MOON_LOCATION:Lnet/minecraft/resources/ResourceLocation;")
	)
	private void cubism$fadeMoon(
		Matrix4f frustumMatrix, Matrix4f projectionMatrix, float partialTicks, Camera camera, boolean isFoggy, Runnable setupFog, CallbackInfo ci
	) {
		if (cubism$celestial != null && CubeSky.active()) {
			RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, cubism$rainBrightness * CubeSky.moonBrightness());
		}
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

	@WrapOperation(
		method = "renderSnowAndRain",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getHeight(Lnet/minecraft/world/level/levelgen/Heightmap$Types;II)I")
	)
	private int cubism$clipWeatherToWedge(Level level, Heightmap.Types type, int x, int z, Operation<Integer> original) {
		SeamLayout layout = SeamClient.layout;
		if (layout != null && this.cubism$weatherFace >= 0 && !CubeWeather.inWedge(layout, this.cubism$weatherFace, x, this.cubism$weatherCamY + 10.0, z)) {
			return Integer.MAX_VALUE;
		}
		return original.call(level, type, x, z);
	}

	@Inject(method = "renderSnowAndRain", at = @At("HEAD"))
	private void cubism$setWeatherFace(LightTexture lightTexture, float partialTick, double camX, double camY, double camZ, CallbackInfo ci) {
		this.cubism$weatherCamY = camY;
		SeamLayout layout = SeamClient.layout;
		if (layout != null && !this.cubism$gatheringWeather) {
			this.cubism$weatherFace = layout.regionOfX(Mth.floor(camX));
		}
	}

	@Inject(method = "renderSnowAndRain", at = @At("TAIL"))
	private void cubism$neighborWeather(LightTexture lightTexture, float partialTick, double camX, double camY, double camZ, CallbackInfo ci) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null || this.level == null || this.cubism$gatheringWeather || this.level.getRainLevel(partialTick) <= 0.0F) {
			this.cubism$weatherFace = -1;
			return;
		}
		int cameraFace = layout.regionOfX(Mth.floor(camX));
		Vec3 cameraPos = new Vec3(camX, camY, camZ);
		int radius = this.minecraft.options.graphicsMode().get().getId() >= 1 ? 10 : 5;
		this.cubism$gatheringWeather = true;
		try {
			for (int face = 0; face < SeamLayout.FACES.length; face++) {
				int[] toCamera = layout.motion(face, cameraFace);
				if (face == cameraFace || toCamera[4] == -1) {
					continue;
				}
				Vec3 neighborCam = SeamInteraction.move(layout.motion(cameraFace, face), cameraPos);
				if (!CubeWeather.reaches(layout, face, neighborCam, radius)) {
					continue;
				}
				this.cubism$weatherFace = face;
				var mvStack = RenderSystem.getModelViewStack();
				mvStack.pushMatrix();
				mvStack.mul(new Matrix4f(
					toCamera[0], toCamera[3], toCamera[6], 0,
					toCamera[1], toCamera[4], toCamera[7], 0,
					toCamera[2], toCamera[5], toCamera[8], 0,
					0, 0, 0, 1
				));
				RenderSystem.applyModelViewMatrix();
				this.renderSnowAndRain(lightTexture, partialTick, neighborCam.x, neighborCam.y, neighborCam.z);
				mvStack.popMatrix();
				RenderSystem.applyModelViewMatrix();
			}
		} finally {
			this.cubism$gatheringWeather = false;
			this.cubism$weatherFace = -1;
		}
	}
}
