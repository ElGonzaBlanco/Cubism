package dev.cubism.client.compat.distanthorizons.mixin;

import com.seibel.distanthorizons.api.enums.rendering.EDhApiTerrainRenderPass;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import com.seibel.distanthorizons.api.objects.util.IDhApiReadOnlyList;
import com.seibel.distanthorizons.common.render.openGl.glObject.shader.GlShaderProgram;
import com.seibel.distanthorizons.common.render.openGl.terrain.GlDhTerrainShaderProgram_neoforge;
import com.seibel.distanthorizons.core.render.RenderParam;
import com.seibel.distanthorizons.core.util.math.DhVec3f;
import dev.cubism.client.SeamClient;
import dev.cubism.client.compat.distanthorizons.DhFaces;
import dev.cubism.client.render.CubeSky;
import dev.cubism.cube.SeamLayout;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Binds Cubism's per-face wedge clipping uniforms on Distant Horizons' non-shader terrain program.
 */
@Mixin(value = GlDhTerrainShaderProgram_neoforge.class, remap = false)
public abstract class DhTerrainShaderProgramMixin extends GlShaderProgram {
	@Shadow private int frameIndexMod8;
	@Shadow public int uFrameMod8;
	@Unique private int cubism$uActive = -1;
	@Unique private int cubism$uFaceOrigin = -1;
	@Unique private int cubism$uCore = -1;
	@Unique private int cubism$uSpace = -1;
	@Unique private int cubism$uSpaceSun = -1;
	@Unique private int cubism$uCamPos = -1;
	@Unique private int cubism$uPlanetCenter = -1;
	@Unique private int cubism$uPlanetRadius = -1;

	private DhTerrainShaderProgramMixin(String vert, String frag, String[] attrs) {
		super(vert, frag, attrs);
	}

	@Shadow
	public abstract void fillUniformData(DhApiRenderParam renderEventParam);

	@Inject(method = "tryInit", at = @At("RETURN"))
	private void cubism$initUniforms(CallbackInfo ci) {
		this.cubism$uActive = this.tryGetUniformLocation("uCubismActive");
		this.cubism$uFaceOrigin = this.tryGetUniformLocation("uCubismFaceOrigin");
		this.cubism$uCore = this.tryGetUniformLocation("uCubismCore");
		this.cubism$uSpace = this.tryGetUniformLocation("uCubismSpace");
		this.cubism$uSpaceSun = this.tryGetUniformLocation("uCubismSpaceSun");
		this.cubism$uCamPos = this.tryGetUniformLocation("uCubismCamPos");
		this.cubism$uPlanetCenter = this.tryGetUniformLocation("uCubismPlanetCenter");
		this.cubism$uPlanetRadius = this.tryGetUniformLocation("uCubismPlanetRadius");
	}

	@Inject(method = "render", at = @At("HEAD"))
	private void cubism$refillFaceUniforms(
		RenderParam param, EDhApiTerrainRenderPass pass, IDhApiReadOnlyList<?> containers, CallbackInfo ci
	) {
		if ((SeamClient.layout != null && DhFaces.activeRenderFace() >= 0) || CubeSky.interplanetary()) {
			int savedFrame = this.frameIndexMod8;
			this.fillUniformData(param.apiCopy);
			this.frameIndexMod8 = savedFrame;
			this.setUniform(this.uFrameMod8, (float) savedFrame);
		}
	}

	@Inject(method = "fillUniformData", at = @At("RETURN"))
	private void cubism$fillClipUniforms(DhApiRenderParam renderEventParam, CallbackInfo ci) {
		if (CubeSky.interplanetary()) {
			this.trySetUniform(this.cubism$uActive, 0);
			this.trySetUniform(this.cubism$uSpace, 1);
			Vector3fc sun = CubeSky.sun();
			this.trySetUniform(this.cubism$uSpaceSun, new DhVec3f(sun.x(), sun.y(), sun.z()));
			this.trySetUniform(this.cubism$uCamPos, new DhVec3f(
				(float) DhFaces.activeRenderCamX(),
				(float) DhFaces.activeRenderCamY(),
				(float) DhFaces.activeRenderCamZ()
			));
			Vector3f center = CubeSky.closestPlanetCenter();
			this.trySetUniform(this.cubism$uPlanetCenter, new DhVec3f(center.x, center.y, center.z));
			this.trySetUniform(this.cubism$uPlanetRadius, CubeSky.closestPlanetRadius());
			return;
		}
		this.trySetUniform(this.cubism$uSpace, 0);
		SeamLayout layout = SeamClient.layout;
		int face = DhFaces.activeRenderFace();
		if (layout == null || face < 0 || face >= SeamLayout.FACES.length) {
			this.trySetUniform(this.cubism$uActive, 0);
			return;
		}
		this.trySetUniform(this.cubism$uActive, 1);
		this.trySetUniform(this.cubism$uFaceOrigin, new DhVec3f(
			(float) (layout.offsetX(face) - DhFaces.activeRenderCamX()),
			(float) (layout.centerY - DhFaces.activeRenderCamY()),
			(float) (-DhFaces.activeRenderCamZ())
		));
		this.trySetUniform(this.cubism$uCore, (float) (layout.radius + layout.openHeight + 0.5));
	}
}
