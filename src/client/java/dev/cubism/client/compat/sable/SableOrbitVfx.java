package dev.cubism.client.compat.sable;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.cubism.client.ClientConfig;
import dev.cubism.client.SeamClient;
import dev.cubism.client.compat.iris.IrisFaceUniforms;
import dev.cubism.client.compat.sodium.SeamFaces;
import dev.cubism.cube.SeamLayout;
import dev.cubism.space.PlanetRegistry;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import org.joml.Matrix4f;
import org.joml.Quaterniondc;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Client-side atmospheric reentry/ascent plasma and supersonic Mach vapor cone renderer for Sable contraptions.
 * Uses a custom core shader ({@code cubism:reentry_plasma}) on Vanilla/Sodium and switches to an Iris-native
 * emissive translucent pass ({@link RenderType#beaconBeam}) with a procedural scrolling {@link DynamicTexture}
 * whenever an Iris shader pack is active so it respects Iris depth buffers and gains shader-pack bloom.
 */
public final class SableOrbitVfx {
	/** Debug preview mode controlled via {@code /cubereentry}: 0=off, 1=plasma, 2=cone, 3=both. */
	public static int debugMode = 0;

	public static @Nullable ShaderInstance plasmaShader;
	private static @Nullable RenderType vanillaPlasmaType;

	private static @Nullable DynamicTexture irisPlasmaTexObj;
	private static @Nullable ResourceLocation irisPlasmaTexId;
	private static @Nullable DynamicTexture vaporConeTexObj;
	private static @Nullable ResourceLocation vaporConeTexId;

	private static final double PLASMA_MIN_SPEED = 0.95;   // blocks/tick (~19 m/s, 20% easier trigger)
	private static final double PLASMA_MAX_SPEED = 2.8;    // blocks/tick (~56 m/s, 20% easier full intensity)
	private static final double MACH_TRIGGER_SPEED = 2.8;  // blocks/tick (56 m/s)
	private static final double MACH_RESET_SPEED = MACH_TRIGGER_SPEED * 0.85;
	private static final double MAX_TICK_JUMP = 25.0;      // ignore teleport / seam crossing spikes
	private static final double MIN_ALTITUDE_PLASMA = 80.0;
	private static final double FULL_ALTITUDE_PLASMA = 140.0;
	private static final double ALTITUDE_FADE_TOP = 100.0;
	private static final int IRIS_WAKE_SEGMENTS = 4;

	private static final Map<UUID, ShipVfxState> STATES = new HashMap<>();
	private static float cameraShake;
	private static float activeWindVolume;
	private static float activeWindPitch = 1.0F;
	private static @Nullable ReentryWindSound windSound;
	private static final RandomSource SHAKE_RNG = RandomSource.create();

	private static final class ReentryWindSound extends AbstractTickableSoundInstance {
		ReentryWindSound() {
			super(SoundEvents.ELYTRA_FLYING, SoundSource.AMBIENT, SoundInstance.createUnseededRandom());
			this.looping = true;
			this.delay = 0;
			this.relative = true;
			this.attenuation = Attenuation.NONE;
			this.volume = 0.01F;
			this.pitch = 0.7F;
		}

		@Override
		public void tick() {
			Minecraft mc = Minecraft.getInstance();
			if (mc.level == null || activeWindVolume <= 0.01F) {
				this.stop();
				return;
			}
			this.volume = activeWindVolume;
			this.pitch = activeWindPitch;
		}
	}

	private record GreedyQuad(
		Direction face, int layer, int minU, int maxU, int minV, int maxV, float cosAngle
	) {}

	private static final class ShipVfxState {
		final Vector3d prevPos = new Vector3d();
		final Vector3f velocity = new Vector3f();
		boolean hasPrev;
		float heatIntensity;
		boolean wasSupersonic;
		float coneTimer;

		List<GreedyQuad> cachedQuads = List.of();
		final Vector3f cachedFlowDir = new Vector3f();
		long cachedAtTick = -1000L;
	}

	private SableOrbitVfx() {}

	public static void clear() {
		STATES.clear();
		cameraShake = 0.0F;
		activeWindVolume = 0.0F;
		windSound = null;
	}

	public static void close() {
		clear();
		if (irisPlasmaTexObj != null) {
			irisPlasmaTexObj.close();
			irisPlasmaTexObj = null;
			irisPlasmaTexId = null;
		}
		if (vaporConeTexObj != null) {
			vaporConeTexObj.close();
			vaporConeTexObj = null;
			vaporConeTexId = null;
		}
	}

	private static RenderType getVanillaPlasmaType() {
		if (vanillaPlasmaType == null) {
			vanillaPlasmaType = RenderType.create(
				"cubism_reentry_plasma",
				DefaultVertexFormat.POSITION_TEX_COLOR,
				VertexFormat.Mode.TRIANGLES,
				256,
				false,
				true,
				RenderType.CompositeState.builder()
					.setShaderState(new RenderStateShard.ShaderStateShard(
						() -> plasmaShader != null ? plasmaShader : GameRenderer.getPositionColorShader()
					))
					.setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
					.setWriteMaskState(RenderStateShard.COLOR_WRITE)
					.setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
					.setCullState(RenderStateShard.NO_CULL)
					.createCompositeState(false)
			);
		}
		return vanillaPlasmaType;
	}

	private static boolean isIrisPackActive() {
		return SeamClient.IRIS && dev.cubism.client.compat.iris.CubeShaderPatch.packInUse();
	}

	public static void onClientTick(ClientTickEvent.Post event) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.isPaused() || mc.level == null) {
			return;
		}
		if (!ClientConfig.reentryEffects && debugMode == 0) {
			if (!STATES.isEmpty()) {
				STATES.clear();
			}
			return;
		}
		ClientLevel level = mc.level;
		SubLevelContainer container = SubLevelContainer.getContainer(level);
		if (container == null) {
			STATES.clear();
			return;
		}

		SeamLayout layout = SeamLayout.of(level);
		boolean inSpaceDim = PlanetRegistry.isSpace(level);
		PlanetRegistry.PlanetEntry planet = inSpaceDim ? null : PlanetRegistry.byDimension(level.dimension(), true);
		float airDensity = computeAirDensity(layout, planet, inSpaceDim);
		double highAlt = layout == null ? 420.0 : Math.max(360.0, layout.gravity.exosphereRadius() - layout.radius + 60.0);

		float maxNearbyHeat = 0.0F;
		Vec3 playerPos = mc.player != null ? mc.player.position() : null;

		Map<UUID, Boolean> seen = new HashMap<>();
		for (SubLevel sl : container.getAllSubLevels()) {
			if (!(sl instanceof ClientSubLevel ship)) {
				continue;
			}
			UUID id = ship.getUniqueId();
			seen.put(id, Boolean.TRUE);
			ShipVfxState state = STATES.computeIfAbsent(id, k -> new ShipVfxState());
			Vector3dc pos = ship.logicalPose().position();

			if (!state.hasPrev) {
				state.prevPos.set(pos);
				state.hasPrev = true;
				continue;
			}

			double dx = pos.x() - state.prevPos.x;
			double dy = pos.y() - state.prevPos.y;
			double dz = pos.z() - state.prevPos.z;
			state.prevPos.set(pos);

			double distSq = dx * dx + dy * dy + dz * dz;
			if (distSq > MAX_TICK_JUMP * MAX_TICK_JUMP) {
				// Seam crossing or dimension warp jump: keep existing velocity/heat without spiking.
				state.heatIntensity *= 0.94F;
				continue;
			}

			double speed = Math.sqrt(distSq);
			if (speed > 0.02) {
				state.velocity.lerp(new Vector3f((float) dx, (float) dy, (float) dz), 0.45F);
			} else {
				state.velocity.mul(0.85F);
			}

			double alt = computeAltitude(layout, pos.x(), pos.y(), pos.z());
			float targetHeat = 0.0F;
			if (airDensity > 0.01F && alt > MIN_ALTITUDE_PLASMA && alt < highAlt && speed > PLASMA_MIN_SPEED) {
				float speedFactor = (float) Mth.clamp((speed - PLASMA_MIN_SPEED) / (PLASMA_MAX_SPEED - PLASMA_MIN_SPEED), 0.0, 1.0);
				float altFactor = 1.0F;
				if (alt < FULL_ALTITUDE_PLASMA) {
					altFactor = (float) ((alt - MIN_ALTITUDE_PLASMA) / (FULL_ALTITUDE_PLASMA - MIN_ALTITUDE_PLASMA));
				} else if (alt > highAlt - ALTITUDE_FADE_TOP) {
					altFactor = (float) ((highAlt - alt) / ALTITUDE_FADE_TOP);
				}
				targetHeat = Mth.clamp(speedFactor * altFactor * Math.min(1.0F, airDensity), 0.0F, 1.0F);
			}

			if (targetHeat > state.heatIntensity) {
				state.heatIntensity = Mth.lerp(0.28F, state.heatIntensity, targetHeat);
			} else {
				state.heatIntensity *= 0.94F;
				if (state.heatIntensity < 0.01F) {
					state.heatIntensity = 0.0F;
				}
			}

			float effectiveHeat = (debugMode == 1 || debugMode == 3) ? 1.0F : state.heatIntensity;
			if (playerPos != null && effectiveHeat > 0.05F) {
				double dist = Math.sqrt(playerPos.distanceToSqr(pos.x(), pos.y(), pos.z()));
				if (dist < 48.0) {
					float proximity = (float) (1.0 - dist / 48.0);
					maxNearbyHeat = Math.max(maxNearbyHeat, effectiveHeat * proximity);
				}
			}

			// Trailing ember particles during active reentry/ascent
			if (effectiveHeat > 0.25F && level.random.nextFloat() < effectiveHeat * 0.7F) {
				spawnReentryEmbers(level, pos, state.velocity, effectiveHeat);
			}

			// Mach 1 vapor cone trigger with hysteresis + sonic boom audio & cloud ring
			if (airDensity >= 0.1F && alt > 12.0 && alt < highAlt) {
				if (speed >= MACH_TRIGGER_SPEED) {
					if (!state.wasSupersonic) {
						state.wasSupersonic = true;
						state.coneTimer = 1.0F;
						triggerSonicBoom(level, pos, state.velocity, playerPos);
					}
				} else if (speed < MACH_RESET_SPEED) {
					state.wasSupersonic = false;
				}
			} else {
				state.wasSupersonic = false;
			}
		}

		// Update camera shake and atmospheric wind roar
		if (maxNearbyHeat > 0.05F) {
			cameraShake = Math.max(cameraShake, maxNearbyHeat * 0.14F);
			activeWindVolume = Mth.clamp(maxNearbyHeat * 0.55F, 0.02F, 0.60F);
			activeWindPitch = 0.55F + maxNearbyHeat * 0.45F;
			if (windSound == null || windSound.isStopped()) {
				windSound = new ReentryWindSound();
				mc.getSoundManager().play(windSound);
			}
		} else {
			activeWindVolume = 0.0F;
		}
		cameraShake *= 0.88F;
		if (cameraShake < 0.002F) {
			cameraShake = 0.0F;
		}

		Iterator<Map.Entry<UUID, ShipVfxState>> it = STATES.entrySet().iterator();
		while (it.hasNext()) {
			if (!seen.containsKey(it.next().getKey())) {
				it.remove();
			}
		}
	}

	private static float computeAirDensity(@Nullable SeamLayout layout, PlanetRegistry.@Nullable PlanetEntry planet, boolean inSpaceDim) {
		if (inSpaceDim) {
			return 0.0F;
		}
		if (planet != null) {
			if (planet.atmosphereStrength() <= 0.01F) {
				return 0.0F;
			}
			return Mth.clamp(planet.airDensityMultiplier(), 0.0F, 2.0F);
		}
		if (layout != null && layout.nether) {
			return 0.0F;
		}
		return 1.0F;
	}

	private static double computeAltitude(@Nullable SeamLayout layout, double x, double y, double z) {
		if (layout == null) {
			return y - 64.0;
		}
		double surfaceY = layout.centerY + 0.5 + layout.radius;
		return layout.gravity.levelHeight(x, y, z) - surfaceY;
	}

	public static void onComputeCameraAngles(ViewportEvent.ComputeCameraAngles event) {
		if (cameraShake <= 0.0F) {
			return;
		}
		float s = cameraShake;
		event.setPitch(event.getPitch() + (SHAKE_RNG.nextFloat() - 0.5F) * s * 6.0F);
		event.setYaw(event.getYaw() + (SHAKE_RNG.nextFloat() - 0.5F) * s * 6.0F);
		event.setRoll(event.getRoll() + (SHAKE_RNG.nextFloat() - 0.5F) * s * 4.0F);
	}

	private static void spawnReentryEmbers(ClientLevel level, Vector3dc pos, Vector3f vel, float intensity) {
		Vector3f flow = new Vector3f(vel).negate();
		if (flow.lengthSquared() < 0.0025F) {
			flow.set(0.0F, 1.0F, 0.0F);
		} else {
			flow.normalize();
		}
		RandomSource rng = level.random;
		int count = intensity > 0.65F ? 2 : 1;
		for (int i = 0; i < count; i++) {
			double ox = (rng.nextDouble() - 0.5) * 4.0;
			double oy = (rng.nextDouble() - 0.5) * 4.0;
			double oz = (rng.nextDouble() - 0.5) * 4.0;
			level.addParticle(
				rng.nextFloat() < 0.35F ? ParticleTypes.SOUL_FIRE_FLAME : ParticleTypes.FLAME,
				pos.x() + ox, pos.y() + oy, pos.z() + oz,
				flow.x * 0.35, flow.y * 0.35, flow.z * 0.35
			);
		}
	}

	private static void triggerSonicBoom(ClientLevel level, Vector3dc pos, Vector3f vel, @Nullable Vec3 playerPos) {
		if (playerPos != null) {
			double dist = Math.sqrt(playerPos.distanceToSqr(pos.x(), pos.y(), pos.z()));
			if (dist < 120.0) {
				float prox = (float) (1.0 - dist / 120.0);
				cameraShake = Math.max(cameraShake, prox * 0.45F);
				level.playLocalSound(pos.x(), pos.y(), pos.z(), SoundEvents.GENERIC_EXPLODE.value(), SoundSource.AMBIENT, 1.6F * prox, 0.55F, false);
				level.playLocalSound(pos.x(), pos.y(), pos.z(), SoundEvents.LIGHTNING_BOLT_THUNDER, SoundSource.AMBIENT, 0.8F * prox, 1.35F, false);
			}
		}

		Vector3f dir = new Vector3f(vel);
		if (dir.lengthSquared() < 0.0025F) {
			dir.set(0.0F, 1.0F, 0.0F);
		} else {
			dir.normalize();
		}
		Vector3f u = Math.abs(dir.x) > 0.9F ? new Vector3f(0.0F, 1.0F, 0.0F) : new Vector3f(1.0F, 0.0F, 0.0F);
		Vector3f v = new Vector3f();
		dir.cross(u, v).normalize();
		dir.cross(v, u).normalize();

		level.addParticle(ParticleTypes.FLASH, pos.x(), pos.y(), pos.z(), 0.0, 0.0, 0.0);
		for (int i = 0; i < 24; i++) {
			float ang = (float) (2.0 * Math.PI * i / 24);
			float rx = u.x * Mth.cos(ang) + v.x * Mth.sin(ang);
			float ry = u.y * Mth.cos(ang) + v.y * Mth.sin(ang);
			float rz = u.z * Mth.cos(ang) + v.z * Mth.sin(ang);
			level.addParticle(
				ParticleTypes.CLOUD,
				pos.x() + rx * 2.5, pos.y() + ry * 2.5, pos.z() + rz * 2.5,
				rx * 0.25, ry * 0.25, rz * 0.25
			);
		}
	}

	public static void onRenderStage(RenderLevelStageEvent event) {
		if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
			return;
		}
		if (!ClientConfig.reentryEffects && debugMode == 0) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		ClientLevel level = mc.level;
		if (level == null || STATES.isEmpty()) {
			return;
		}
		SubLevelContainer container = SubLevelContainer.getContainer(level);
		if (container == null) {
			return;
		}

		List<ClientSubLevel> all = new ArrayList<>();
		for (SubLevel sl : container.getAllSubLevels()) {
			if (sl instanceof ClientSubLevel csl) {
				all.add(csl);
			}
		}
		if (all.isEmpty()) {
			return;
		}

		float dtSec = event.getPartialTick().getRealtimeDeltaTicks() * 0.05F;
		for (ClientSubLevel ship : all) {
			ShipVfxState state = STATES.get(ship.getUniqueId());
			if (state == null) {
				continue;
			}
			if (debugMode == 2 || debugMode == 3) {
				state.coneTimer -= dtSec;
				if (state.coneTimer <= 0.0F) {
					state.coneTimer = 1.0F;
				}
			} else if (state.coneTimer > 0.0F) {
				state.coneTimer = Math.max(0.0F, state.coneTimer - dtSec);
			}
		}

		int atmoColor = 0x73A6FF;
		PlanetRegistry.PlanetEntry planet = PlanetRegistry.byDimension(level.dimension(), true);
		if (planet != null) {
			atmoColor = planet.atmosphereColor();
		}
		float tintR = ((atmoColor >> 16) & 0xFF) / 255.0F;
		float tintG = ((atmoColor >> 8) & 0xFF) / 255.0F;
		float tintB = (atmoColor & 0xFF) / 255.0F;

		float timeSec = (float) ((System.currentTimeMillis() % 100000L) / 1000.0);
		boolean iris = isIrisPackActive();
		PoseStack poseStack = event.getPoseStack();
		Vec3 camPos = event.getCamera().getPosition();
		SeamLayout layout = SeamClient.layout;

		if (layout == null || !SeamClient.SODIUM || !SeamFaces.active()) {
			renderFaceBatch(mc, level, poseStack, all, camPos.x, camPos.y, camPos.z, null, iris, timeSec, tintR, tintG, tintB);
			return;
		}

		int primary = SeamFaces.primary();
		List<ClientSubLevel> primaryShips = filterByFace(all, layout, primary);
		if (!primaryShips.isEmpty()) {
			renderFaceBatch(mc, level, poseStack, primaryShips, camPos.x, camPos.y, camPos.z, null, iris, timeSec, tintR, tintG, tintB);
		}

		boolean beganIris = false;
		try {
			for (int f = 0; f <= SeamLayout.SPACE; f++) {
				if (f == primary || !SeamFaces.isDrawn(f)) {
					continue;
				}
				List<ClientSubLevel> secondary = filterByFace(all, layout, f);
				if (secondary.isEmpty()) {
					continue;
				}
				int[] m = SeamFaces.faceMotion(f);
				if (iris) {
					IrisFaceUniforms.beginFace(m);
					beganIris = true;
				}
				Vector3d faceCam = SeamFaces.facePosition(f);
				Matrix4f turn = SeamFaces.turnMatrixFor(f, m);
				renderFaceBatch(mc, level, poseStack, secondary, faceCam.x, faceCam.y, faceCam.z, turn, iris, timeSec, tintR, tintG, tintB);
			}
		} finally {
			if (beganIris) {
				IrisFaceUniforms.endFaces();
			}
		}
	}

	private static List<ClientSubLevel> filterByFace(List<ClientSubLevel> all, SeamLayout layout, int face) {
		List<ClientSubLevel> out = new ArrayList<>();
		for (ClientSubLevel ship : all) {
			Vector3dc p = ship.renderPose().position();
			int region = layout.regionAt(Mth.floor(p.x()), Mth.floor(p.z()));
			if (region < 0) {
				region = layout.regionOfX(Mth.floor(p.x()));
			}
			if (region == face) {
				out.add(ship);
			}
		}
		return out;
	}

	private static void renderFaceBatch(
		Minecraft mc, ClientLevel mainLevel, PoseStack ms, List<ClientSubLevel> ships,
		double camX, double camY, double camZ, @Nullable Matrix4f faceTurn,
		boolean iris, float timeSec, float tintR, float tintG, float tintB
	) {
		MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
		RenderType plasmaType = iris ? RenderType.entityTranslucentEmissive(ensureIrisPlasmaTexture(), false) : getVanillaPlasmaType();
		boolean drewPlasma = false;
		boolean drewCone = false;

		ms.pushPose();
		if (faceTurn != null) {
			ms.mulPose(faceTurn);
		}

		for (ClientSubLevel ship : ships) {
			ShipVfxState state = STATES.get(ship.getUniqueId());
			if (state == null) {
				continue;
			}
			float intensity = (debugMode == 1 || debugMode == 3) ? 1.0F : state.heatIntensity;
			if (intensity > 0.04F) {
				if (!iris && plasmaShader != null) {
					var uTime = plasmaShader.getUniform("PlasmaTime");
					if (uTime != null) {
						uTime.set(timeSec);
					}
					var uInt = plasmaShader.getUniform("PlasmaIntensity");
					if (uInt != null) {
						uInt.set(intensity);
					}
					var uTint = plasmaShader.getUniform("AtmoTint");
					if (uTint != null) {
						uTint.set(tintR, tintG, tintB);
					}
				}
				renderShipPlasma(mainLevel, ms, buffers.getBuffer(plasmaType), ship, state, camX, camY, camZ, intensity, iris, timeSec, tintR, tintG, tintB);
				drewPlasma = true;
			}

			if (state.coneTimer > 0.01F) {
				RenderType coneType = RenderType.entityTranslucentEmissive(ensureVaporConeTexture(), false);
				renderVaporCone(ms, buffers.getBuffer(coneType), ship, state, camX, camY, camZ, timeSec);
				drewCone = true;
			}
		}

		ms.popPose();

		if (drewPlasma) {
			buffers.endBatch(plasmaType);
		}
		if (drewCone) {
			buffers.endBatch(RenderType.entityTranslucentEmissive(ensureVaporConeTexture(), false));
		}
	}

	private static void renderShipPlasma(
		ClientLevel mainLevel, PoseStack ms, VertexConsumer consumer, ClientSubLevel ship, ShipVfxState state,
		double camX, double camY, double camZ, float intensity, boolean iris, float timeSec,
		float tintR, float tintG, float tintB
	) {
		var plot = ship.getPlot();
		if (plot == null) {
			return;
		}
		var bounds = plot.getBoundingBox();
		if (bounds == null) {
			return;
		}

		Pose3dc renderPose = ship.renderPose();
		Quaterniondc worldRot = renderPose.orientation();
		Quaternionf worldQuat = new Quaternionf((float) worldRot.x(), (float) worldRot.y(), (float) worldRot.z(), (float) worldRot.w());
		Quaternionf invRot = new Quaternionf(worldQuat).invert();

		// Airflow trails opposite the contraption's travel vector (falls back to +Y when stationary in debug mode).
		Vector3f worldFlowDir = new Vector3f(state.velocity).negate();
		if (worldFlowDir.lengthSquared() < 0.0025F) {
			worldFlowDir.set(0.0F, 1.0F, 0.0F);
		} else {
			worldFlowDir.normalize();
		}
		Vector3f localFlowDir = new Vector3f(worldFlowDir).rotate(invRot).normalize();

		long gameTick = mainLevel.getGameTime();
		if (state.cachedQuads.isEmpty()
			|| state.cachedFlowDir.dot(localFlowDir) < 0.985F
			|| (gameTick - state.cachedAtTick) >= 20L) {
			state.cachedQuads = buildGreedyWindwardQuads(
				ship.getLevel(),
				bounds.minX(), bounds.maxX(), bounds.minY(), bounds.maxY(), bounds.minZ(), bounds.maxZ(),
				localFlowDir
			);
			state.cachedFlowDir.set(localFlowDir);
			state.cachedAtTick = gameTick;
		}
		if (state.cachedQuads.isEmpty()) {
			return;
		}

		Vector3f shipCenter = new Vector3f(
			(bounds.minX() + bounds.maxX() + 1) * 0.5F,
			(bounds.minY() + bounds.maxY() + 1) * 0.5F,
			(bounds.minZ() + bounds.maxZ() + 1) * 0.5F
		);
		float shipSize = Math.max(
			bounds.maxX() - bounds.minX() + 1,
			Math.max(bounds.maxY() - bounds.minY() + 1, bounds.maxZ() - bounds.minZ() + 1)
		);

		Vector3dc rawCenter = renderPose.position();
		float maxTrail = computeTerrainClippedTrail(
			mainLevel, new Vector3d(rawCenter.x(), rawCenter.y(), rawCenter.z()), worldFlowDir, shipSize * 0.5F, 30.0F
		);

		Vector3d localCoord = new Vector3d();
		Vector3d worldPos = new Vector3d();
		for (GreedyQuad quad : state.cachedQuads) {
			double midX;
			double midY;
			double midZ;
			switch (quad.face.getAxis()) {
				case Y -> {
					midX = (quad.minU + quad.maxU + 1) * 0.5;
					midY = quad.layer + 0.5;
					midZ = (quad.minV + quad.maxV + 1) * 0.5;
				}
				case Z -> {
					midX = (quad.minU + quad.maxU + 1) * 0.5;
					midY = (quad.minV + quad.maxV + 1) * 0.5;
					midZ = quad.layer + 0.5;
				}
				default -> {
					midX = quad.layer + 0.5;
					midY = (quad.minV + quad.maxV + 1) * 0.5;
					midZ = (quad.minU + quad.maxU + 1) * 0.5;
				}
			}
			localCoord.set(midX, midY, midZ);
			renderPose.transformPosition(localCoord, worldPos);

			ms.pushPose();
			ms.translate(worldPos.x - camX, worldPos.y - camY, worldPos.z - camZ);
			ms.mulPose(worldQuat);
			emitGreedyPlasmaQuad(
				consumer, ms.last().pose(), quad, localFlowDir, intensity,
				localCoord, shipCenter, shipSize, maxTrail, iris, timeSec, tintR, tintG, tintB
			);
			ms.popPose();
		}
	}

	private static List<GreedyQuad> buildGreedyWindwardQuads(
		Level shipLevel, int minX, int maxX, int minY, int maxY, int minZ, int maxZ, Vector3f localFlowDir
	) {
		List<GreedyQuad> quads = new ArrayList<>();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		BlockPos.MutableBlockPos adj = new BlockPos.MutableBlockPos();

		for (Direction dir : Direction.values()) {
			float cosAngle = -(dir.getStepX() * localFlowDir.x + dir.getStepY() * localFlowDir.y + dir.getStepZ() * localFlowDir.z);
			if (cosAngle <= 0.1F) {
				continue;
			}
			Direction.Axis axis = dir.getAxis();
			int minL, maxL, minUb, maxUb, minVb, maxVb;
			switch (axis) {
				case Y -> { minL = minY; maxL = maxY; minUb = minX; maxUb = maxX; minVb = minZ; maxVb = maxZ; }
				case Z -> { minL = minZ; maxL = maxZ; minUb = minX; maxUb = maxX; minVb = minY; maxVb = maxY; }
				default -> { minL = minX; maxL = maxX; minUb = minZ; maxUb = maxZ; minVb = minY; maxVb = maxY; }
			}
			int dimU = maxUb - minUb + 1;
			int dimV = maxVb - minVb + 1;
			boolean[][] mask = new boolean[dimU][dimV];

			for (int layer = minL; layer <= maxL; layer++) {
				boolean any = false;
				for (int u = 0; u < dimU; u++) {
					for (int v = 0; v < dimV; v++) {
						mask[u][v] = false;
						int gx, gy, gz;
						if (axis == Direction.Axis.Y) {
							gx = minUb + u; gy = layer; gz = minVb + v;
						} else if (axis == Direction.Axis.Z) {
							gx = minUb + u; gy = minVb + v; gz = layer;
						} else {
							gx = layer; gy = minVb + v; gz = minUb + u;
						}
						pos.set(gx, gy, gz);
						BlockState blockState = shipLevel.getBlockState(pos);
						if (blockState.isAir() || blockState.getCollisionShape(shipLevel, pos).isEmpty()) {
							continue;
						}
						adj.set(gx + dir.getStepX(), gy + dir.getStepY(), gz + dir.getStepZ());
						if (shipLevel.getBlockState(adj).isAir()
							&& !isUpwindOccluded(shipLevel, adj, localFlowDir, minX, maxX, minY, maxY, minZ, maxZ)) {
							mask[u][v] = true;
							any = true;
						}
					}
				}
				if (!any) {
					continue;
				}
				for (int v = 0; v < dimV; v++) {
					for (int u = 0; u < dimU; u++) {
						if (!mask[u][v]) {
							continue;
						}
						int w = 1;
						while (u + w < dimU && mask[u + w][v]) {
							w++;
						}
						int h = 1;
						outer:
						while (v + h < dimV) {
							for (int k = 0; k < w; k++) {
								if (!mask[u + k][v + h]) {
									break outer;
								}
							}
							h++;
						}
						for (int dv = 0; dv < h; dv++) {
							for (int du = 0; du < w; du++) {
								mask[u + du][v + dv] = false;
							}
						}
						quads.add(new GreedyQuad(dir, layer, minUb + u, minUb + u + w - 1, minVb + v, minVb + v + h - 1, cosAngle));
					}
				}
			}
		}
		return quads;
	}

	private static boolean isUpwindOccluded(
		Level shipLevel, BlockPos startAir, Vector3f localFlowDir,
		int minX, int maxX, int minY, int maxY, int minZ, int maxZ
	) {
		double step = 0.45;
		double dx = -localFlowDir.x * step;
		double dy = -localFlowDir.y * step;
		double dz = -localFlowDir.z * step;
		double x = startAir.getX() + 0.5;
		double y = startAir.getY() + 0.5;
		double z = startAir.getZ() + 0.5;
		int maxSteps = (int) (Math.max(maxX - minX, Math.max(maxY - minY, maxZ - minZ)) / step) + 4;
		BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();

		for (int i = 0; i < maxSteps; i++) {
			x += dx;
			y += dy;
			z += dz;
			if (x < minX || x > maxX + 1 || y < minY || y > maxY + 1 || z < minZ || z > maxZ + 1) {
				return false;
			}
			mpos.set(Mth.floor(x), Mth.floor(y), Mth.floor(z));
			if (mpos.equals(startAir)) {
				continue;
			}
			BlockState state = shipLevel.getBlockState(mpos);
			if (!state.isAir() && state.isSolidRender(shipLevel, mpos)) {
				return true;
			}
		}
		return false;
	}

	private static float computeTerrainClippedTrail(
		Level mainLevel, Vector3d shipCenter, Vector3f worldFlowDir, float startOffset, float maxAllowed
	) {
		float step = 0.5F;
		int steps = (int) ((maxAllowed + startOffset) / step) + 2;
		double x = shipCenter.x + worldFlowDir.x * startOffset;
		double y = shipCenter.y + worldFlowDir.y * startOffset;
		double z = shipCenter.z + worldFlowDir.z * startOffset;
		BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();

		for (int i = 0; i < steps; i++) {
			x += worldFlowDir.x * step;
			y += worldFlowDir.y * step;
			z += worldFlowDir.z * step;
			mpos.set(Mth.floor(x), Mth.floor(y), Mth.floor(z));
			BlockState state = mainLevel.getBlockState(mpos);
			if (!state.isAir() && state.isSolidRender(mainLevel, mpos)) {
				return Math.max(0.5F, i * step - 1.0F);
			}
		}
		return maxAllowed;
	}

	private static void emitGreedyPlasmaQuad(
		VertexConsumer consumer, Matrix4f mat, GreedyQuad quad, Vector3f localFlowDir, float intensity,
		Vector3d quadCenter, Vector3f shipCenter, float shipSize, float maxTrail,
		boolean iris, float timeSec, float tintR, float tintG, float tintB
	) {
		float hu = (quad.maxU - quad.minU + 1) * 0.5F;
		float hv = (quad.maxV - quad.minV + 1) * 0.5F;
		float off = 0.506F;

		Vector3f p1, p2, p3, p4;
		switch (quad.face) {
			case DOWN -> {
				p1 = new Vector3f(-hu, -off, -hv); p2 = new Vector3f(hu, -off, -hv);
				p3 = new Vector3f(hu, -off, hv);   p4 = new Vector3f(-hu, -off, hv);
			}
			case UP -> {
				p1 = new Vector3f(-hu, off, hv);   p2 = new Vector3f(hu, off, hv);
				p3 = new Vector3f(hu, off, -hv);   p4 = new Vector3f(-hu, off, -hv);
			}
			case NORTH -> {
				p1 = new Vector3f(hu, -hv, -off);  p2 = new Vector3f(-hu, -hv, -off);
				p3 = new Vector3f(-hu, hv, -off);  p4 = new Vector3f(hu, hv, -off);
			}
			case SOUTH -> {
				p1 = new Vector3f(-hu, -hv, off);  p2 = new Vector3f(hu, -hv, off);
				p3 = new Vector3f(hu, hv, off);    p4 = new Vector3f(-hu, hv, off);
			}
			case WEST -> {
				p1 = new Vector3f(-off, -hv, -hu); p2 = new Vector3f(-off, -hv, hu);
				p3 = new Vector3f(-off, hv, hu);   p4 = new Vector3f(-off, hv, -hu);
			}
			default -> {
				p1 = new Vector3f(off, -hv, hu);   p2 = new Vector3f(off, -hv, -hu);
				p3 = new Vector3f(off, hv, -hu);   p4 = new Vector3f(off, hv, hu);
			}
		}

		float alphaFactor = Mth.clamp((quad.cosAngle - 0.1F) / 0.4F, 0.0F, 1.0F);
		int alpha = (int) (255.0F * alphaFactor);

		// 1. Frontal incandescent shock shield
		if (quad.cosAngle >= 0.30F) {
			float shieldAlphaFactor = Mth.clamp((quad.cosAngle - 0.30F) / 0.20F, 0.0F, 1.0F);
			int shieldAlpha = (int) (255.0F * shieldAlphaFactor * (iris ? 0.85F * intensity : 1.0F));
			if (iris) {
				float scroll = (timeSec * 1.4F) % 1.0F;
				emitIrisDoubleQuad(consumer, mat, p1, p2, p3, p4, 0.0F, scroll, 1.0F, scroll + 0.25F, 255, 248, 224, shieldAlpha, 255, 248, 224, shieldAlpha);
			} else {
				emitVanillaTri(consumer, mat, p1, p2, p3, 0, 0, 1, 0, 1, 0, 255, 255, 255, shieldAlpha);
				emitVanillaTri(consumer, mat, p1, p3, p4, 0, 0, 1, 0, 0, 0, 255, 255, 255, shieldAlpha);
				emitVanillaTri(consumer, mat, p1, p3, p2, 0, 0, 1, 0, 1, 0, 255, 255, 255, shieldAlpha);
				emitVanillaTri(consumer, mat, p1, p4, p3, 0, 0, 0, 0, 1, 0, 255, 255, 255, shieldAlpha);
			}
		}

		// 2. Axis-radial flared slipstream wake
		float baseLen = Math.min(20.0F, Math.max(8.0F, shipSize * 0.55F + 5.0F));
		float trailLen = Math.min(baseLen * intensity * Math.max(0.2F, alphaFactor), maxTrail);
		float radialPush = 0.15F + trailLen * 0.055F;

		Vector3f flowVec = new Vector3f(localFlowDir).mul(trailLen);
		Vector3f faceNormal = new Vector3f(quad.face.step());

		Vector3f t1 = new Vector3f(p1).add(flowVec).add(axisRadialPush(p1, quadCenter, shipCenter, localFlowDir, faceNormal, radialPush));
		Vector3f t2 = new Vector3f(p2).add(flowVec).add(axisRadialPush(p2, quadCenter, shipCenter, localFlowDir, faceNormal, radialPush));
		Vector3f t3 = new Vector3f(p3).add(flowVec).add(axisRadialPush(p3, quadCenter, shipCenter, localFlowDir, faceNormal, radialPush));
		Vector3f t4 = new Vector3f(p4).add(flowVec).add(axisRadialPush(p4, quadCenter, shipCenter, localFlowDir, faceNormal, radialPush));

		if (iris) {
			float scroll = (timeSec * 2.2F) % 1.0F;
			emitIrisRibbon(consumer, mat, p1, p2, t2, t1, alphaFactor * intensity, scroll, tintR, tintG, tintB);
			emitIrisRibbon(consumer, mat, p2, p3, t3, t2, alphaFactor * intensity, scroll, tintR, tintG, tintB);
			emitIrisRibbon(consumer, mat, p3, p4, t4, t3, alphaFactor * intensity, scroll, tintR, tintG, tintB);
			emitIrisRibbon(consumer, mat, p4, p1, t1, t4, alphaFactor * intensity, scroll, tintR, tintG, tintB);
		} else {
			emitVanillaDoubleQuad(consumer, mat, p1, p2, t2, t1, alpha);
			emitVanillaDoubleQuad(consumer, mat, p2, p3, t3, t2, alpha);
			emitVanillaDoubleQuad(consumer, mat, p3, p4, t4, t3, alpha);
			emitVanillaDoubleQuad(consumer, mat, p4, p1, t1, t4, alpha);
		}
	}

	private static Vector3f axisRadialPush(
		Vector3f corner, Vector3d quadCenter, Vector3f shipCenter, Vector3f localFlowDir, Vector3f faceNormal, float push
	) {
		Vector3f dir = new Vector3f(
			(float) quadCenter.x + corner.x - shipCenter.x,
			(float) quadCenter.y + corner.y - shipCenter.y,
			(float) quadCenter.z + corner.z - shipCenter.z
		);
		float along = dir.dot(localFlowDir);
		dir.fma(-along, localFlowDir);
		if (dir.lengthSquared() > 1.0e-4F) {
			dir.normalize();
		} else {
			dir.set(faceNormal);
		}
		return dir.mul(push);
	}

	private static void emitIrisRibbon(
		VertexConsumer consumer, Matrix4f mat, Vector3f a0, Vector3f b0, Vector3f b1, Vector3f a1,
		float strength, float scroll, float tintR, float tintG, float tintB
	) {
		Vector3f curA = new Vector3f();
		Vector3f curB = new Vector3f();
		Vector3f nxtA = new Vector3f();
		Vector3f nxtB = new Vector3f();
		float[] c0 = new float[4];
		float[] c1 = new float[4];

		for (int i = 0; i < IRIS_WAKE_SEGMENTS; i++) {
			float f0 = (float) i / IRIS_WAKE_SEGMENTS;
			float f1 = (float) (i + 1) / IRIS_WAKE_SEGMENTS;
			a0.lerp(a1, f0, curA);
			b0.lerp(b1, f0, curB);
			a0.lerp(a1, f1, nxtA);
			b0.lerp(b1, f1, nxtB);
			samplePlasmaColor(f0, strength, tintR, tintG, tintB, c0);
			samplePlasmaColor(f1, strength, tintR, tintG, tintB, c1);

			float v0 = f0 * 1.5F - scroll;
			float v1 = f1 * 1.5F - scroll;
			emitIrisDoubleQuad(
				consumer, mat, curA, curB, nxtB, nxtA, 0.0F, v0, 1.0F, v1,
				(int) (c0[0] * 255), (int) (c0[1] * 255), (int) (c0[2] * 255), (int) (c0[3] * 255),
				(int) (c1[0] * 255), (int) (c1[1] * 255), (int) (c1[2] * 255), (int) (c1[3] * 255)
			);
		}
	}

	private static void samplePlasmaColor(float f, float strength, float tintR, float tintG, float tintB, float[] out) {
		float r, g, b;
		float magR = Mth.lerp(0.22F, 0.95F, Math.min(1.0F, tintR * 1.15F));
		float magG = Mth.lerp(0.22F, 0.36F, Math.min(1.0F, tintG * 1.15F));
		float magB = Mth.lerp(0.22F, 0.72F, Math.min(1.0F, tintB * 1.15F));
		float vioR = Mth.lerp(0.28F, 0.60F, tintR * 0.95F);
		float vioG = Mth.lerp(0.28F, 0.22F, tintG * 0.95F);
		float vioB = Mth.lerp(0.28F, 0.88F, tintB * 0.95F);
		float wakR = Mth.lerp(0.35F, 0.20F, tintR * 0.85F);
		float wakG = Mth.lerp(0.35F, 0.34F, tintG * 0.85F);
		float wakB = Mth.lerp(0.35F, 0.95F, tintB * 0.85F);

		if (f < 0.20F) {
			float t = f / 0.20F;
			r = Mth.lerp(t, 1.00F, 1.00F); g = Mth.lerp(t, 0.97F, 0.72F); b = Mth.lerp(t, 0.86F, 0.44F);
		} else if (f < 0.55F) {
			float t = (f - 0.20F) / 0.35F;
			r = Mth.lerp(t, 1.00F, magR); g = Mth.lerp(t, 0.72F, magG); b = Mth.lerp(t, 0.44F, magB);
		} else if (f < 0.80F) {
			float t = (f - 0.55F) / 0.25F;
			r = Mth.lerp(t, magR, vioR); g = Mth.lerp(t, magG, vioG); b = Mth.lerp(t, magB, vioB);
		} else {
			float t = (f - 0.80F) / 0.20F;
			r = Mth.lerp(t, vioR, wakR); g = Mth.lerp(t, vioG, wakG); b = Mth.lerp(t, vioB, wakB);
		}
		float alpha = (float) Math.pow(1.0F - f, 1.55) * 0.72F * Mth.clamp(strength, 0.0F, 1.0F);
		out[0] = r; out[1] = g; out[2] = b; out[3] = alpha;
	}

	private static void emitIrisDoubleQuad(
		VertexConsumer c, Matrix4f m, Vector3f a, Vector3f b, Vector3f b2, Vector3f a2,
		float u0, float v0, float u1, float v1,
		int r0, int g0, int bl0, int al0, int r1, int g1, int bl1, int al1
	) {
		addBeaconVertex(c, m, a, u0, v0, r0, g0, bl0, al0);
		addBeaconVertex(c, m, b, u1, v0, r0, g0, bl0, al0);
		addBeaconVertex(c, m, b2, u1, v1, r1, g1, bl1, al1);
		addBeaconVertex(c, m, a2, u0, v1, r1, g1, bl1, al1);

		addBeaconVertex(c, m, a, u0, v0, r0, g0, bl0, al0);
		addBeaconVertex(c, m, a2, u0, v1, r1, g1, bl1, al1);
		addBeaconVertex(c, m, b2, u1, v1, r1, g1, bl1, al1);
		addBeaconVertex(c, m, b, u1, v0, r0, g0, bl0, al0);
	}

	private static void addBeaconVertex(VertexConsumer c, Matrix4f m, Vector3f v, float u, float vt, int r, int g, int b, int a) {
		c.addVertex(m, v.x, v.y, v.z)
			.setColor(r, g, b, a)
			.setUv(u, vt)
			.setOverlay(OverlayTexture.NO_OVERLAY)
			.setLight(LightTexture.FULL_BRIGHT)
			.setNormal(0.0F, 1.0F, 0.0F);
	}

	private static void emitVanillaDoubleQuad(
		VertexConsumer c, Matrix4f m, Vector3f a, Vector3f b, Vector3f bTrail, Vector3f aTrail, int alpha
	) {
		emitVanillaTri(c, m, a, b, bTrail, 0, 0, 1, 0, 1, 1, 255, 255, 255, alpha);
		emitVanillaTri(c, m, a, bTrail, aTrail, 0, 0, 1, 1, 0, 1, 255, 255, 255, alpha);
		emitVanillaTri(c, m, a, bTrail, b, 0, 0, 1, 1, 1, 0, 255, 255, 255, alpha);
		emitVanillaTri(c, m, a, aTrail, bTrail, 0, 0, 0, 1, 1, 1, 255, 255, 255, alpha);
	}

	private static void emitVanillaTri(
		VertexConsumer c, Matrix4f m, Vector3f v1, Vector3f v2, Vector3f v3,
		float u1, float vt1, float u2, float vt2, float u3, float vt3, int r, int g, int b, int a
	) {
		c.addVertex(m, v1.x, v1.y, v1.z).setUv(u1, vt1).setColor(r, g, b, a);
		c.addVertex(m, v2.x, v2.y, v2.z).setUv(u2, vt2).setColor(r, g, b, a);
		c.addVertex(m, v3.x, v3.y, v3.z).setUv(u3, vt3).setColor(r, g, b, a);
	}

	/** Renders a double-sided expanding Prandtl-Glauert vapor cone aligned to the contraption's travel vector. */
	private static void renderVaporCone(
		PoseStack ms, VertexConsumer consumer, ClientSubLevel ship, ShipVfxState state,
		double camX, double camY, double camZ, float timeSec
	) {
		Vector3dc pos = ship.renderPose().position();
		Vector3f dir = new Vector3f(state.velocity);
		if (dir.lengthSquared() < 0.0025F) {
			dir.set(0.0F, 1.0F, 0.0F);
		} else {
			dir.normalize();
		}

		Vector3f u = Math.abs(dir.x) > 0.9F ? new Vector3f(0.0F, 1.0F, 0.0F) : new Vector3f(1.0F, 0.0F, 0.0F);
		Vector3f v = new Vector3f();
		dir.cross(u, v).normalize();
		dir.cross(v, u).normalize();

		float progress = 1.0F - state.coneTimer;
		float scale = 1.0F + progress * 4.5F;
		int alpha = (int) (255.0F * state.coneTimer * 0.78F);
		float scroll = (timeSec * 0.9F) % 1.0F;

		// {axialOffset, radius} profile of the condensation cone
		float[][] profile = {
			{ 1.0F, 0.15F },
			{ -0.4F, 0.95F },
			{ -1.9F, 3.10F },
			{ -3.0F, 2.65F },
			{ -4.4F, 1.40F },
			{ -5.8F, 0.20F }
		};
		int segments = 24;

		ms.pushPose();
		ms.translate(pos.x() - camX, pos.y() - camY, pos.z() - camZ);
		Matrix4f mat = ms.last().pose();

		Vector3f p00 = new Vector3f();
		Vector3f p01 = new Vector3f();
		Vector3f p10 = new Vector3f();
		Vector3f p11 = new Vector3f();

		for (int r = 0; r < profile.length - 1; r++) {
			float z1 = profile[r][0] * scale;
			float rad1 = profile[r][1] * scale;
			float z2 = profile[r + 1][0] * scale;
			float rad2 = profile[r + 1][1] * scale;
			float v0 = (float) r / (profile.length - 1) - scroll;
			float v1 = (float) (r + 1) / (profile.length - 1) - scroll;
			int a0 = (r == 0) ? alpha / 3 : alpha;
			int a1 = (r + 1 == profile.length - 1) ? 0 : alpha;

			for (int s = 0; s < segments; s++) {
				float ang1 = (float) (2.0 * Math.PI * s / segments);
				float ang2 = (float) (2.0 * Math.PI * (s + 1) / segments);
				float c1 = Mth.cos(ang1), s1 = Mth.sin(ang1);
				float c2 = Mth.cos(ang2), s2 = Mth.sin(ang2);

				ringPoint(dir, u, v, z1, rad1, c1, s1, p00);
				ringPoint(dir, u, v, z1, rad1, c2, s2, p01);
				ringPoint(dir, u, v, z2, rad2, c1, s1, p10);
				ringPoint(dir, u, v, z2, rad2, c2, s2, p11);

				float u0 = (float) s / segments;
				float u1 = (float) (s + 1) / segments;
				emitIrisDoubleQuad(consumer, mat, p00, p01, p11, p10, u0, v0, u1, v1, 235, 244, 255, a0, 235, 244, 255, a1);
			}
		}

		ms.popPose();
	}

	private static void ringPoint(Vector3f dir, Vector3f u, Vector3f v, float axial, float rad, float cos, float sin, Vector3f out) {
		out.set(
			dir.x * axial + (u.x * cos + v.x * sin) * rad,
			dir.y * axial + (u.y * cos + v.y * sin) * rad,
			dir.z * axial + (u.z * cos + v.z * sin) * rad
		);
	}

	/** Procedurally generates a seamless 64x64 turbulent streak texture for the Iris emissive plasma path. */
	private static ResourceLocation ensureIrisPlasmaTexture() {
		if (irisPlasmaTexId != null) {
			return irisPlasmaTexId;
		}
		int size = 64;
		NativeImage img = new NativeImage(size, size, false);
		for (int y = 0; y < size; y++) {
			for (int x = 0; x < size; x++) {
				double u = (double) x / size;
				double v = (double) y / size;
				double n = 0.55 * tileNoise(u * 4.0, v * 2.0, 4, 2) + 0.45 * tileNoise(u * 8.0, v * 4.0, 8, 4);
				int lum = Mth.clamp((int) ((0.72 + 0.28 * n) * 255.0), 0, 255);
				int a = Mth.clamp((int) ((0.35 + 0.65 * n) * 255.0), 0, 255);
				// NativeImage.setPixelRGBA uses ABGR byte order
				img.setPixelRGBA(x, y, (a << 24) | (lum << 16) | (lum << 8) | lum);
			}
		}
		irisPlasmaTexObj = new DynamicTexture(img);
		irisPlasmaTexObj.setFilter(true, false);
		irisPlasmaTexId = Minecraft.getInstance().getTextureManager().register("cubism_reentry_plasma", irisPlasmaTexObj);
		return irisPlasmaTexId;
	}

	/** Procedurally generates a crisp 32x32 vapor streak texture for the Mach 1 cone. */
	private static ResourceLocation ensureVaporConeTexture() {
		if (vaporConeTexId != null) {
			return vaporConeTexId;
		}
		int size = 32;
		NativeImage img = new NativeImage(size, size, false);
		for (int y = 0; y < size; y++) {
			for (int x = 0; x < size; x++) {
				double u = (double) x / size;
				double v = (double) y / size;
				double streak = tileNoise(u * 8.0, v * 3.0, 8, 3);
				int a = Mth.clamp((int) ((0.30 + 0.70 * streak) * 255.0), 0, 255);
				img.setPixelRGBA(x, y, (a << 24) | 0xFFFFFF);
			}
		}
		vaporConeTexObj = new DynamicTexture(img);
		vaporConeTexObj.setFilter(false, false);
		vaporConeTexId = Minecraft.getInstance().getTextureManager().register("cubism_vapor_cone", vaporConeTexObj);
		return vaporConeTexId;
	}

	private static double tileNoise(double x, double y, int periodX, int periodY) {
		int x0 = Math.floorMod((int) Math.floor(x), periodX);
		int y0 = Math.floorMod((int) Math.floor(y), periodY);
		int x1 = (x0 + 1) % periodX;
		int y1 = (y0 + 1) % periodY;
		double fx = x - Math.floor(x);
		double fy = y - Math.floor(y);
		fx = fx * fx * (3.0 - 2.0 * fx);
		fy = fy * fy * (3.0 - 2.0 * fy);
		double a = hashGrid(x0, y0);
		double b = hashGrid(x1, y0);
		double c = hashGrid(x0, y1);
		double d = hashGrid(x1, y1);
		return Mth.lerp(fy, Mth.lerp(fx, a, b), Mth.lerp(fx, c, d));
	}

	private static double hashGrid(int x, int y) {
		int n = x * 374761393 + y * 668265263;
		n = (n ^ (n >> 13)) * 1274126177;
		return ((n ^ (n >> 16)) & 0xFFFF) / 65535.0;
	}
}
