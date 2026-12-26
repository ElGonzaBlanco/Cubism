package dev.cubism.client.render;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.cubism.client.SeamClient;
import dev.cubism.space.PlanetRegistry;
import dev.cubism.space.SolarSystem;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import java.util.Random;

/**
 * Purely visual 3D volumetric planetary ring anchored around the orbiting Overworld (no blocks or colliders).
 * Renders a 20-degree tilted 3D slab volume in the skybox that smoothly fades out around the camera,
 * while a dense 2-layer world-wrapped 3D floating cube cloud fills the cutout in both cubism:space and high Overworld orbit.
 */
public final class OverworldRingView {
	// Exactly 2x the original 460..740 distance from the Overworld center
	public static final float R_INNER = 920.0F;
	public static final float R_OUTER = 1480.0F;
	private static final float RING_HALF_H = 26.0F;
	private static final float TILT_RAD = (float) Math.toRadians(20.0);
	private static final float COS_TILT = (float) Math.cos(TILT_RAD);
	private static final float SIN_TILT = (float) Math.sin(TILT_RAD);

	private static final int RING_SEGMENTS = 128;
	private static final int LUT_WIDTH = 512;
	private static final ResourceLocation RING_LUT_ID = ResourceLocation.fromNamespaceAndPath("cubism", "dynamic/overworld_ring_lut");
	private static final ResourceLocation WHITE_TEX_ID = ResourceLocation.fromNamespaceAndPath("cubism", "dynamic/overworld_ring_particle");

	// Vertical thickness of the 3D particle ring volume (halved to match the visible volumetric ring core)
	private static final float HALF_THICKNESS = 17.0F;
	private static final float THICKNESS_FADE_START = 7.0F;
	private static final float MAX_CLOUD_DIST = 64.0F;

	private static final class ParticleLayer {
		final int count;
		final float wrapXZ;
		final float wrapY;
		final float nearStart;
		final float nearEnd;
		final float farStart;
		final float farEnd;
		final float[] x, y, z, half, phase, ax, ay, az, spin;

		ParticleLayer(
			long seed, int count, float wrapXZ, float wrapY,
			float minHalf, float maxHalf, float nearStart, float nearEnd, float farStart, float farEnd
		) {
			this.count = count;
			this.wrapXZ = wrapXZ;
			this.wrapY = wrapY;
			this.nearStart = nearStart;
			this.nearEnd = nearEnd;
			this.farStart = farStart;
			this.farEnd = farEnd;
			this.x = new float[count];
			this.y = new float[count];
			this.z = new float[count];
			this.half = new float[count];
			this.phase = new float[count];
			this.ax = new float[count];
			this.ay = new float[count];
			this.az = new float[count];
			this.spin = new float[count];

			Random rng = new Random(seed);
			for (int i = 0; i < count; i++) {
				this.x[i] = rng.nextFloat() * wrapXZ;
				this.y[i] = rng.nextFloat() * wrapY;
				this.z[i] = rng.nextFloat() * wrapXZ;
				float u = rng.nextFloat();
				this.half[i] = minHalf + u * u * (maxHalf - minHalf);
				this.phase[i] = rng.nextFloat() * (float) (Math.PI * 2.0);
				float rx = rng.nextFloat() * 2.0F - 1.0F;
				float ry = rng.nextFloat() * 2.0F - 1.0F;
				float rz = rng.nextFloat() * 2.0F - 1.0F;
				float len = (float) Math.sqrt(rx * rx + ry * ry + rz * rz);
				if (len < 1e-4F) {
					rx = 0.0F; ry = 1.0F; rz = 0.0F; len = 1.0F;
				}
				this.ax[i] = rx / len;
				this.ay[i] = ry / len;
				this.az[i] = rz / len;
				this.spin[i] = (rng.nextBoolean() ? 1.0F : -1.0F) * (0.20F + rng.nextFloat() * 0.50F);
			}
		}
	}

	// Smaller cubes concentrated inside the halved vertical thickness, fading smoothly to alpha=0 before wrapping
	private static final ParticleLayer NEAR_LAYER = new ParticleLayer(
		0x51A7E219L, 2600, 54.0F, 28.0F, 0.11F, 0.30F, 1.5F, 4.0F, 11.0F, 25.0F
	);
	private static final ParticleLayer MID_LAYER = new ParticleLayer(
		0x7C93B40DL, 2200, 132.0F, 38.0F, 0.28F, 0.68F, 12.0F, 24.0F, 34.0F, MAX_CLOUD_DIST
	);

	static @Nullable ShaderInstance ringShader;

	private static @Nullable VertexBuffer ringMesh;
	private static @Nullable DynamicTexture ringLut;
	private static @Nullable DynamicTexture whiteTex;

	// Precomputed LUT mirror for O(1) particle sampling
	private static final float[] LUT_R = new float[LUT_WIDTH];
	private static final float[] LUT_G = new float[LUT_WIDTH];
	private static final float[] LUT_B = new float[LUT_WIDTH];
	private static final float[] LUT_A = new float[LUT_WIDTH];
	private static boolean lutReady;

	private OverworldRingView() {}

	/** Draws the tilted 3D volumetric Overworld ring in the skybox (back-face culled once per pixel). */
	public static void render(
		Matrix4f modelView, Matrix4f projection, Matrix4f frame, Vector3f sunDir, float planetRadius, float alpha
	) {
		if (ringShader == null || alpha <= 0.005F) {
			return;
		}
		ensureRingLut();
		VertexBuffer vb = ensureRingMesh();
		if (vb.isInvalid()) {
			return;
		}
		RenderSystem.setShaderTexture(0, RING_LUT_ID);
		// Solid convex bounding cylinder with inward-facing winding: GL_BACK culling guarantees every pixel is raymarched at most ONCE
		// (no inner wall, no double-overlap, no box corners); planet occlusion is computed analytically in overworld_ring.fsh.
		RenderSystem.enableCull();
		RenderSystem.disableDepthTest();
		RenderSystem.enableBlend();
		RenderSystem.defaultBlendFunc();
		RenderSystem.depthMask(false);
		RenderSystem.setShaderColor(planetRadius, R_INNER, R_OUTER, alpha);
		RenderSystem.setTextureMatrix(frame);
		Uniform modelOffset = ringShader.getUniform("ModelOffset");
		if (modelOffset != null) {
			modelOffset.set(sunDir);
		}
		ringShader.setDefaultUniforms(VertexFormat.Mode.TRIANGLES, modelView, projection, Minecraft.getInstance().getWindow());
		ringShader.apply();
		if (SeamClient.IRIS) {
			dev.cubism.client.compat.iris.IrisLink.allowCustomSkyShader();
		}
		RenderSystem.enableCull();
		RenderSystem.disableDepthTest();
		RenderSystem.depthMask(false);
		try {
			vb.bind();
			vb.draw();
		} finally {
			ringShader.clear();
			VertexBuffer.unbind();
			RenderSystem.resetTextureMatrix();
			RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
			RenderSystem.enableDepthTest();
			RenderSystem.enableCull();
			RenderSystem.disableBlend();
		}
	}

	/** Renders the dense 2-layer 3D floating ring cube cloud in cubism:space and high Overworld orbit. */
	public static void onRenderStage(RenderLevelStageEvent event) {
		if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		ClientLevel level = mc.level;
		if (level == null) {
			return;
		}
		boolean inSpace = PlanetRegistry.isSpace(level);
		boolean inOverworld = !inSpace && level.dimension().equals(Level.OVERWORLD) && CubeSky.active();
		if (!inSpace && !inOverworld) {
			return;
		}

		Camera camera = event.getCamera();
		Vec3 cam = camera.getPosition();
		float camOx, camOy, camOz;
		float owX, owY, owZ;
		Matrix3f cubeFromWorld;
		Vector3f sunWorld;
		Vector3f sunCube;

		if (inSpace) {
			PlanetRegistry.PlanetEntry overworld = PlanetRegistry.byDimension(Level.OVERWORLD, true);
			if (overworld == null) {
				return;
			}
			double worldTicks = CubeSky.currentWorldTicks();
			Vec3 owPos = overworld.positionAt(worldTicks);
			owX = (float) owPos.x; owY = (float) owPos.y; owZ = (float) owPos.z;
			cubeFromWorld = overworld.orientationAtF(worldTicks).transpose();
			float camSx = (float) (cam.x - owPos.x);
			float camSy = (float) (cam.y - owPos.y);
			float camSz = (float) (cam.z - owPos.z);
			camOx = cubeFromWorld.m00 * camSx + cubeFromWorld.m10 * camSy + cubeFromWorld.m20 * camSz;
			camOy = cubeFromWorld.m01 * camSx + cubeFromWorld.m11 * camSy + cubeFromWorld.m21 * camSz;
			camOz = cubeFromWorld.m02 * camSx + cubeFromWorld.m12 * camSy + cubeFromWorld.m22 * camSz;
			sunWorld = SolarSystem.sunDirectionFrom(owPos.x, owPos.y, owPos.z).normalize();
			sunCube = cubeFromWorld.transform(new Vector3f(sunWorld)).normalize();
		} else {
			// Inside minecraft:overworld (high orbit before exitRadius): CubeSky.cubeFromFeet() gives cubeFromFace + camInCube
			Matrix4f cff = CubeSky.cubeFromFeet();
			cubeFromWorld = cff.get3x3(new Matrix3f());
			camOx = cff.m30();
			camOy = cff.m31();
			camOz = cff.m32();
			// Virtual Overworld center in face-world coords: cam - faceFromCube * camInCube
			Matrix3f faceFromCube = new Matrix3f(cubeFromWorld).transpose();
			Vector3f camOffsetFace = faceFromCube.transform(new Vector3f(camOx, camOy, camOz));
			owX = (float) cam.x - camOffsetFace.x;
			owY = (float) cam.y - camOffsetFace.y;
			owZ = (float) cam.z - camOffsetFace.z;
			sunCube = new Vector3f(CubeSky.sun()).normalize();
			sunWorld = faceFromCube.transform(new Vector3f(sunCube)).normalize();
		}

		// Fast rejection when the player is nowhere near the Overworld ring
		float camRy = camOy * COS_TILT + camOz * SIN_TILT;
		if (Math.abs(camRy) > HALF_THICKNESS + MAX_CLOUD_DIST) {
			return;
		}
		float camRz = -camOy * SIN_TILT + camOz * COS_TILT;
		float camR = (float) Math.hypot(camOx, camRz);
		if (camR < R_INNER - MAX_CLOUD_DIST || camR > R_OUTER + MAX_CLOUD_DIST) {
			return;
		}

		ensureLutData();
		ResourceLocation whiteTexId = ensureWhiteTexture();
		float planetRadius = Math.max(16.0F, CubeSky.overworldRadius());

		Vector3f look = camera.getLookVector();
		float timeSec = (float) ((level.getGameTime() % 240000L) + event.getPartialTick().getGameTimeDeltaPartialTick(false)) * 0.05F;

		MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
		RenderType renderType = RenderType.entityTranslucentEmissive(whiteTexId, false);
		VertexConsumer consumer = buffers.getBuffer(renderType);
		PoseStack.Pose pose = event.getPoseStack().last();

		boolean emitted = emitParticleLayer(
			NEAR_LAYER, consumer, pose, cam, look, owX, owY, owZ, cubeFromWorld,
			sunWorld, sunCube, planetRadius, timeSec
		);
		emitted |= emitParticleLayer(
			MID_LAYER, consumer, pose, cam, look, owX, owY, owZ, cubeFromWorld,
			sunWorld, sunCube, planetRadius, timeSec
		);

		if (emitted) {
			buffers.endBatch(renderType);
		}
	}

	private static boolean emitParticleLayer(
		ParticleLayer layer, VertexConsumer consumer, PoseStack.Pose pose,
		Vec3 cam, Vector3f look, float owX, float owY, float owZ, Matrix3f cubeFromWorld,
		Vector3f sunWorld, Vector3f sunCube, float planetRadius, float timeSec
	) {
		float camX = (float) cam.x, camY = (float) cam.y, camZ = (float) cam.z;
		float fwdX = look.x, fwdY = look.y, fwdZ = look.z;
		float m00 = cubeFromWorld.m00, m10 = cubeFromWorld.m10, m20 = cubeFromWorld.m20;
		float m01 = cubeFromWorld.m01, m11 = cubeFromWorld.m11, m21 = cubeFromWorld.m21;
		float m02 = cubeFromWorld.m02, m12 = cubeFromWorld.m12, m22 = cubeFromWorld.m22;
		float sunWX = sunWorld.x, sunWY = sunWorld.y, sunWZ = sunWorld.z;
		float sunCX = sunCube.x, sunCY = sunCube.y, sunCZ = sunCube.z;

		float wrapXZ = layer.wrapXZ, halfWrapXZ = wrapXZ * 0.5F;
		float wrapY = layer.wrapY, halfWrapY = wrapY * 0.5F;
		float invHalfXZ = 1.0F / halfWrapXZ;
		float invHalfY = 1.0F / halfWrapY;
		float minDistSq = layer.nearStart * layer.nearStart;
		float maxDistSq = layer.farEnd * layer.farEnd;
		float invRingSpan = 1.0F / (R_OUTER - R_INNER);
		boolean emittedAny = false;

		for (int i = 0; i < layer.count; i++) {
			float phase = layer.phase[i];
			float drift = (float) Math.sin(timeSec * 0.35F + phase) * 1.1F;
			float wx = wrapCoord(layer.x[i] + drift, camX, wrapXZ, halfWrapXZ);
			float wy = wrapCoord(layer.y[i] + (float) Math.cos(timeSec * 0.28F + phase) * 0.9F, camY, wrapY, halfWrapY);
			float wz = wrapCoord(layer.z[i] - drift * 0.7F, camZ, wrapXZ, halfWrapXZ);

			float dx = wx - camX;
			float dy = wy - camY;
			float dz = wz - camZ;
			float half = layer.half[i];

			if (dx * fwdX + dy * fwdY + dz * fwdZ < -half * 3.0F) {
				continue;
			}
			float distSq = dx * dx + dy * dy + dz * dz;
			if (distSq > maxDistSq || distSq < minDistSq) {
				continue;
			}

			// Smooth fade to alpha=0 before hitting any wrap boundary so cubes never pop out
			float boxEdgeXZ = 1.0F - smoothstepF(0.55F, 0.96F, Math.max(Math.abs(dx), Math.abs(dz)) * invHalfXZ);
			float boxEdgeY = 1.0F - smoothstepF(0.55F, 0.96F, Math.abs(dy) * invHalfY);
			float boxFade = boxEdgeXZ * boxEdgeY;
			if (boxFade < 0.02F) {
				continue;
			}

			// Transform from world space to Overworld-cube space, then ring-local space
			float sx = wx - owX;
			float sy = wy - owY;
			float sz = wz - owZ;
			float ox = m00 * sx + m10 * sy + m20 * sz;
			float oy = m01 * sx + m11 * sy + m21 * sz;
			float oz = m02 * sx + m12 * sy + m22 * sz;

			float ry = oy * COS_TILT + oz * SIN_TILT;
			float absRy = Math.abs(ry);
			if (absRy >= HALF_THICKNESS) {
				continue;
			}
			float rz = -oy * SIN_TILT + oz * COS_TILT;
			float r = (float) Math.hypot(ox, rz);
			float t = (r - R_INNER) * invRingSpan;
			if (t <= 0.0F || t >= 1.0F) {
				continue;
			}

			int lutIdx = Math.min(LUT_WIDTH - 1, (int) (t * LUT_WIDTH));
			float density = LUT_A[lutIdx];
			if (density < 0.05F) {
				continue;
			}

			float dist = (float) Math.sqrt(distSq);
			float nearClip = smoothstepF(layer.nearStart, layer.nearEnd, dist);
			float farFade = 1.0F - smoothstepF(layer.farStart, layer.farEnd, dist);
			float vertFade = 1.0F - smoothstepF(THICKNESS_FADE_START, HALF_THICKNESS, absRy);
			float alpha = Math.min(1.0F, (0.65F + 0.35F * density) * nearClip * farFade * boxFade * vertFade);
			if (alpha < 0.02F) {
				continue;
			}

			float shadow = planetShadow(ox, oy, oz, sunCX, sunCY, sunCZ, planetRadius);
			float baseR = LUT_R[lutIdx];
			float baseG = LUT_G[lutIdx];
			float baseB = LUT_B[lutIdx];

			// Per-cube Rodrigues rotation matrix (zero allocations)
			float angle = phase + timeSec * layer.spin[i];
			float ca = (float) Math.cos(angle);
			float sa = (float) Math.sin(angle);
			float omc = 1.0F - ca;
			float ax = layer.ax[i], ay = layer.ay[i], az = layer.az[i];

			float ux = ca + ax * ax * omc;
			float uy = ay * ax * omc + az * sa;
			float uz = az * ax * omc - ay * sa;

			float vx = ax * ay * omc - az * sa;
			float vy = ca + ay * ay * omc;
			float vz = az * ay * omc + ax * sa;

			float wxA = ax * az * omc + ay * sa;
			float wyA = ay * az * omc - ax * sa;
			float wzA = ca + az * az * omc;

			// Emit only the 3 faces pointing toward the camera
			emitCubeFace(consumer, pose, dx, dy, dz, half,  ux,  uy,  uz,  vx,  vy,  vz,  wxA,  wyA,  wzA, baseR, baseG, baseB, alpha, sunWX, sunWY, sunWZ, shadow);
			emitCubeFace(consumer, pose, dx, dy, dz, half, -ux, -uy, -uz,  vx,  vy,  vz, -wxA, -wyA, -wzA, baseR, baseG, baseB, alpha, sunWX, sunWY, sunWZ, shadow);
			emitCubeFace(consumer, pose, dx, dy, dz, half,  vx,  vy,  vz,  wxA, wyA, wzA,  ux,  uy,  uz,  baseR, baseG, baseB, alpha, sunWX, sunWY, sunWZ, shadow);
			emitCubeFace(consumer, pose, dx, dy, dz, half, -vx, -vy, -vz,  wxA, wyA, wzA, -ux, -uy, -uz,  baseR, baseG, baseB, alpha, sunWX, sunWY, sunWZ, shadow);
			emitCubeFace(consumer, pose, dx, dy, dz, half,  wxA, wyA, wzA,  ux,  uy,  uz,  vx,  vy,  vz,  baseR, baseG, baseB, alpha, sunWX, sunWY, sunWZ, shadow);
			emitCubeFace(consumer, pose, dx, dy, dz, half, -wxA, -wyA, -wzA, ux, uy, uz,  -vx, -vy, -vz,  baseR, baseG, baseB, alpha, sunWX, sunWY, sunWZ, shadow);
			emittedAny = true;
		}
		return emittedAny;
	}

	private static void emitCubeFace(
		VertexConsumer consumer, PoseStack.Pose pose,
		float cx, float cy, float cz, float h,
		float nx, float ny, float nz,
		float tx, float ty, float tz,
		float bx, float by, float bz,
		float baseR, float baseG, float baseB, float alpha,
		float sunX, float sunY, float sunZ, float shadow
	) {
		if (nx * (-cx) + ny * (-cy) + nz * (-cz) <= 0.0F) {
			return;
		}
		float ndotl = Math.max(0.0F, nx * sunX + ny * sunY + nz * sunZ);
		float sunFactor = 0.50F + 0.72F * ndotl;
		float litR = baseR * lerpF(0.10F, 1.15F * sunFactor, shadow);
		float litG = baseG * lerpF(0.14F, 1.05F * sunFactor, shadow);
		float litB = baseB * lerpF(0.22F, 0.92F * sunFactor, shadow);
		int r = clampByte(litR);
		int g = clampByte(litG);
		int b = clampByte(litB);
		int a = clampByte(alpha);

		float fx = cx + nx * h;
		float fy = cy + ny * h;
		float fz = cz + nz * h;
		float thx = tx * h, thy = ty * h, thz = tz * h;
		float bhx = bx * h, bhy = by * h, bhz = bz * h;

		putVert(consumer, pose, fx - thx - bhx, fy - thy - bhy, fz - thz - bhz, 0.0F, 0.0F, r, g, b, a, nx, ny, nz);
		putVert(consumer, pose, fx + thx - bhx, fy + thy - bhy, fz + thz - bhz, 1.0F, 0.0F, r, g, b, a, nx, ny, nz);
		putVert(consumer, pose, fx + thx + bhx, fy + thy + bhy, fz + thz + bhz, 1.0F, 1.0F, r, g, b, a, nx, ny, nz);
		putVert(consumer, pose, fx - thx + bhx, fy - thy + bhy, fz - thz + bhz, 0.0F, 1.0F, r, g, b, a, nx, ny, nz);
	}

	private static void putVert(
		VertexConsumer consumer, PoseStack.Pose pose,
		float x, float y, float z, float u, float v,
		int r, int g, int b, int a, float nx, float ny, float nz
	) {
		consumer.addVertex(pose, x, y, z)
			.setColor(r, g, b, a)
			.setUv(u, v)
			.setOverlay(OverlayTexture.NO_OVERLAY)
			.setLight(LightTexture.FULL_BRIGHT)
			.setNormal(pose, nx, ny, nz);
	}

	private static float wrapCoord(float seed, float cam, float span, float halfSpan) {
		float d = seed - cam;
		d = ((d + halfSpan) % span + span) % span - halfSpan;
		return cam + d;
	}

	/** Matches overworld_ring.fsh planetShadow() against the Overworld cube. */
	private static float planetShadow(float px, float py, float pz, float sx, float sy, float sz, float radius) {
		float invX = 1.0F / (sx + 1e-6F);
		float invY = 1.0F / (sy + 1e-6F);
		float invZ = 1.0F / (sz + 1e-6F);
		float t0x = (-radius - px) * invX, t1x = (radius - px) * invX;
		float t0y = (-radius - py) * invY, t1y = (radius - py) * invY;
		float t0z = (-radius - pz) * invZ, t1z = (radius - pz) * invZ;
		float enterT = Math.max(Math.max(Math.min(t0x, t1x), Math.min(t0y, t1y)), Math.min(t0z, t1z));
		float exitT = Math.min(Math.min(Math.max(t0x, t1x), Math.max(t0y, t1y)), Math.max(t0z, t1z));
		if (exitT <= 0.0F || enterT > exitT) {
			return 1.0F;
		}
		float penumbra = 1.0F - smoothstepF(0.0F, 28.0F, exitT - enterT);
		return lerpF(0.10F, 1.0F, penumbra);
	}

	public static void close() {
		if (ringMesh != null) {
			ringMesh.close();
			ringMesh = null;
		}
		if (ringLut != null) {
			ringLut.close();
			ringLut = null;
		}
		if (whiteTex != null) {
			whiteTex.close();
			whiteTex = null;
		}
	}

	/** Radial optical density in [0..1] at normalized ring coordinate t in [0..1]. */
	private static float ringDensity(double t) {
		if (t <= 0.0 || t >= 1.0) {
			return 0.0F;
		}
		double edge = Math.pow(Math.sin(t * Math.PI), 0.75);
		double ringlets = 0.55
			+ 0.22 * Math.sin(t * 95.0)
			+ 0.14 * Math.cos(t * 230.0 + 1.1)
			+ 0.09 * Math.sin(t * 410.0);
		double gap1 = 1.0 - smoothBand(t, 0.36, 0.42, 0.015);
		double gap2 = 1.0 - 0.85 * smoothBand(t, 0.72, 0.76, 0.012);
		double innerThin = 0.45 + 0.55 * smoothstep(0.05, 0.25, t);
		return (float) Math.max(0.0, Math.min(1.0, edge * ringlets * gap1 * gap2 * innerThin));
	}

	private static double smoothBand(double t, double a, double b, double feather) {
		return smoothstep(a - feather, a + feather, t) * (1.0 - smoothstep(b - feather, b + feather, t));
	}

	private static double smoothstep(double e0, double e1, double x) {
		double t = Math.max(0.0, Math.min(1.0, (x - e0) / (e1 - e0)));
		return t * t * (3.0 - 2.0 * t);
	}

	private static float smoothstepF(float e0, float e1, float x) {
		float t = Math.max(0.0F, Math.min(1.0F, (x - e0) / (e1 - e0)));
		return t * t * (3.0F - 2.0F * t);
	}

	private static float lerpF(float a, float b, float t) {
		return a + (b - a) * t;
	}

	private static int clampByte(float v) {
		return Math.max(0, Math.min(255, (int) (v * 255.0F)));
	}

	private static void ensureLutData() {
		if (lutReady) {
			return;
		}
		Random rng = new Random(0xA57E201DL);
		for (int x = 0; x < LUT_WIDTH; x++) {
			double t = (x + 0.5) / LUT_WIDTH;
			float alpha = ringDensity(t) * (0.85F + 0.15F * rng.nextFloat());
			float icy = (float) smoothstep(0.42, 0.88, t);
			float r = (0.76F - 0.16F * icy) * (0.90F + 0.10F * rng.nextFloat());
			float g = (0.72F + 0.06F * icy) * (0.90F + 0.10F * rng.nextFloat());
			float b = (0.68F + 0.24F * icy) * (0.90F + 0.10F * rng.nextFloat());
			LUT_R[x] = r;
			LUT_G[x] = g;
			LUT_B[x] = b;
			LUT_A[x] = alpha;
		}
		lutReady = true;
	}

	private static void ensureRingLut() {
		if (ringLut != null) {
			return;
		}
		ensureLutData();
		DynamicTexture tex = new DynamicTexture(LUT_WIDTH, 1, false);
		NativeImage img = tex.getPixels();
		for (int x = 0; x < LUT_WIDTH; x++) {
			int ir = clampByte(LUT_R[x]);
			int ig = clampByte(LUT_G[x]);
			int ib = clampByte(LUT_B[x]);
			int ia = clampByte(LUT_A[x]);
			img.setPixelRGBA(x, 0, (ia << 24) | (ib << 16) | (ig << 8) | ir);
		}
		tex.setFilter(true, true);
		tex.upload();
		Minecraft.getInstance().getTextureManager().register(RING_LUT_ID, tex);
		ringLut = tex;
	}

	private static ResourceLocation ensureWhiteTexture() {
		if (whiteTex == null) {
			DynamicTexture tex = new DynamicTexture(1, 1, false);
			tex.getPixels().setPixelRGBA(0, 0, 0xFFFFFFFF);
			tex.upload();
			Minecraft.getInstance().getTextureManager().register(WHITE_TEX_ID, tex);
			whiteTex = tex;
		}
		return WHITE_TEX_ID;
	}

	private static void addTiltedVert(BufferBuilder b, float rx, float ry, float rz) {
		b.addVertex(rx, ry * COS_TILT - rz * SIN_TILT, ry * SIN_TILT + rz * COS_TILT);
	}

	/**
	 * Builds a strictly convex bounding cylinder (r = R_OUTER, y = +-RING_HALF_H) with inward-facing winding
	 * so standard GL_BACK culling draws the far shell at most once per pixel (eliminates inner-wall double-draw & box edges).
	 */
	private static VertexBuffer ensureRingMesh() {
		if (ringMesh != null && !ringMesh.isInvalid()) {
			return ringMesh;
		}
		int vertexCount = RING_SEGMENTS * 12;
		try (ByteBufferBuilder bytes = new ByteBufferBuilder(vertexCount * DefaultVertexFormat.POSITION.getVertexSize())) {
			BufferBuilder b = new BufferBuilder(bytes, VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION);
			float h = RING_HALF_H;
			for (int i = 0; i < RING_SEGMENTS; i++) {
				double a0 = (Math.PI * 2.0 * i) / RING_SEGMENTS;
				double a1 = (Math.PI * 2.0 * (i + 1)) / RING_SEGMENTS;
				float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
				float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);

				float ox0 = R_OUTER * c0, oz0 = R_OUTER * s0;
				float ox1 = R_OUTER * c1, oz1 = R_OUTER * s1;

				// Top disc (y = +h), inward normal = -Y
				addTiltedVert(b, 0.0F,  h, 0.0F); addTiltedVert(b, ox0,  h, oz0); addTiltedVert(b, ox1,  h, oz1);

				// Bottom disc (y = -h), inward normal = +Y
				addTiltedVert(b, 0.0F, -h, 0.0F); addTiltedVert(b, ox1, -h, oz1); addTiltedVert(b, ox0, -h, oz0);

				// Outer wall (r = R_OUTER), inward normal = -radial
				addTiltedVert(b, ox0, -h, oz0); addTiltedVert(b, ox1, -h, oz1); addTiltedVert(b, ox1,  h, oz1);
				addTiltedVert(b, ox0, -h, oz0); addTiltedVert(b, ox1,  h, oz1); addTiltedVert(b, ox0,  h, oz0);
			}
			try (MeshData mesh = b.buildOrThrow()) {
				VertexBuffer vb = new VertexBuffer(VertexBuffer.Usage.STATIC);
				vb.bind();
				vb.upload(mesh);
				VertexBuffer.unbind();
				ringMesh = vb;
				return vb;
			}
		}
	}
}
