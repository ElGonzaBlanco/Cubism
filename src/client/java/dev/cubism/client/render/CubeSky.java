package dev.cubism.client.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.cubism.client.SeamClient;
import dev.cubism.cube.SeamLayout;
import dev.cubism.space.PlanetRegistry;
import dev.cubism.space.SolarSystem;
import dev.cubism.time.CubeTime;
import dev.cubism.time.CubeTimeLevel;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.CubicSampler;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * The air of the cube, the central 3D Sun, and all orbiting/spinning cube planets with volumetric atmospheres
 * and dual-layer clouds.
 */
public final class CubeSky {
	private static final int TABLE_SIZE = 96;

	private static @Nullable ShaderInstance airShader;
	private static @Nullable ShaderInstance atmosphereShader;
	private static @Nullable ShaderInstance planetCloudsShader;
	private static @Nullable ShaderInstance sunShader;
	private static @Nullable ShaderInstance sunCoronaShader;
	private static @Nullable VertexBuffer box;
	private static @Nullable VertexBuffer sunCube;
	private static @Nullable VertexBuffer sunCoronaQuad;
	private static @Nullable DynamicTexture table;
	private static boolean active;
	private static boolean interplanetary;
	private static double currentWorldTicks;
	private static final Vector3f INTERPLANETARY_CAM = new Vector3f();
	private static final Vector3f CLOSEST_PLANET_CENTER = new Vector3f();
	private static float closestPlanetRadius = 192.0F;
	private static final Matrix4f FRAME = new Matrix4f();
	private static final Vector3f SUN = new Vector3f();
	private static float radius;
	private static final double ORBIT_START = 96.0;
	private static final double ORBIT_SPAN = 400.0;
	private static float orbit;
	private static float gasPlanetFade;
	private static float planetSkyEnd = 1.0F;
	private static float fogClear;
	private static final double FOG_CLEAR_SPAN = 20.0;
	private static float starMax;
	private static float moonBrightness;

	private static @Nullable Matrix3f celestial;
	private static @Nullable Matrix3f starRotation;
	private static final Matrix3f TILT = new Matrix3f();
	private static final Vector3f SURFACE_UP = new Vector3f(0.0F, 1.0F, 0.0F);
	private static final Matrix4f CUBE_FROM_FEET = new Matrix4f();
	private static float core;
	private static final Vector3f DAY_SKY = new Vector3f();
	private static float centerY;

	private CubeSky() {}

	/** Registers core shaders for the cube air, coarse planet, clouds, atmospheres, and central Sun. */
	public static void init(IEventBus modEventBus) {
		modEventBus.addListener((RegisterShadersEvent event) -> {
			try {
				event.registerShader(new ShaderInstance(event.getResourceProvider(), ResourceLocation.fromNamespaceAndPath("cubism", "air"), DefaultVertexFormat.POSITION), shader -> airShader = shader);
				event.registerShader(new ShaderInstance(event.getResourceProvider(), ResourceLocation.fromNamespaceAndPath("cubism", "atmosphere"), DefaultVertexFormat.POSITION), shader -> atmosphereShader = shader);
				event.registerShader(new ShaderInstance(event.getResourceProvider(), ResourceLocation.fromNamespaceAndPath("cubism", "planet_clouds"), DefaultVertexFormat.POSITION), shader -> planetCloudsShader = shader);
				event.registerShader(new ShaderInstance(event.getResourceProvider(), ResourceLocation.fromNamespaceAndPath("cubism", "sun"), DefaultVertexFormat.POSITION), shader -> sunShader = shader);
				event.registerShader(new ShaderInstance(event.getResourceProvider(), ResourceLocation.fromNamespaceAndPath("cubism", "sun_corona"), DefaultVertexFormat.POSITION), shader -> sunCoronaShader = shader);
				event.registerShader(new ShaderInstance(event.getResourceProvider(), ResourceLocation.fromNamespaceAndPath("cubism", "planet"), DefaultVertexFormat.POSITION_COLOR), shader -> PlanetView.shader = shader);
				event.registerShader(new ShaderInstance(event.getResourceProvider(), ResourceLocation.fromNamespaceAndPath("cubism", "clouds"), DefaultVertexFormat.POSITION_COLOR), shader -> CubeClouds.shader = shader);
				event.registerShader(new ShaderInstance(event.getResourceProvider(), ResourceLocation.fromNamespaceAndPath("cubism", "asteroid_ring"), DefaultVertexFormat.POSITION), shader -> AsteroidRingView.ringShader = shader);
				event.registerShader(new ShaderInstance(event.getResourceProvider(), ResourceLocation.fromNamespaceAndPath("cubism", "asteroid_rock"), DefaultVertexFormat.POSITION_TEX_COLOR), shader -> AsteroidRingView.rockShader = shader);
				event.registerShader(new ShaderInstance(event.getResourceProvider(), ResourceLocation.fromNamespaceAndPath("cubism", "overworld_ring"), DefaultVertexFormat.POSITION), shader -> OverworldRingView.ringShader = shader);
				if (SeamClient.SABLE) {
					event.registerShader(new ShaderInstance(event.getResourceProvider(), ResourceLocation.fromNamespaceAndPath("cubism", "reentry_plasma"), DefaultVertexFormat.POSITION_TEX_COLOR), shader -> dev.cubism.client.compat.sable.SableOrbitVfx.plasmaShader = shader);
				}
			} catch (java.io.IOException e) {
				throw new java.io.UncheckedIOException("Failed to register Cubism shaders", e);
			}
		});
	}

	public static @Nullable Matrix3f celestial() {
		return celestial;
	}

	/** Rotation from Solar System starfield into the current camera frame, or {@code null} for identity in space. */
	public static @Nullable Matrix3f starRotation() {
		return starRotation;
	}

	public static @Nullable Matrix3f tiltedCelestial() {
		return celestial == null ? null : new Matrix3f(TILT).mul(celestial);
	}

	public static @Nullable VertexBuffer sunCubeMesh() {
		return ensureSunCube();
	}

	private static final float SHADOW_REACH = 256.0F;
	private static final float REACH_STEP = 8.0F;
	private static final int REACH_DIRECTIONS = 8;

	public static float shadowLightSign() {
		if (interplanetary) {
			return 1.0F;
		}
		if (celestial == null) {
			return 1.0F;
		}
		Vector3f sun = celestial.getColumn(1, new Vector3f());
		Vector3f axis = celestial.getColumn(2, new Vector3f());
		if (packLightIsSun(sun, axis, SURFACE_UP)) {
			return 1.0F;
		}
		Matrix3f cubeFromFace = CUBE_FROM_FEET.get3x3(new Matrix3f());
		Matrix3f faceFromCube = new Matrix3f(cubeFromFace).transpose();
		Vector3f camera = CUBE_FROM_FEET.getTranslation(new Vector3f());
		Vector3f up = cubeFromFace.transform(new Vector3f(SURFACE_UP));
		float height = Math.max(camera.distance(clampToCore(camera)), 1.0F);
		Vector3f first = up.cross(Math.abs(up.y) < 0.9F ? new Vector3f(0.0F, 1.0F, 0.0F) : new Vector3f(1.0F, 0.0F, 0.0F), new Vector3f()).normalize();
		Vector3f second = up.cross(first, new Vector3f());
		Vector3f point = new Vector3f();
		Vector3f direction = new Vector3f();
		Vector3f normal = new Vector3f();
		Vector3f faceNormal = new Vector3f();
		for (int i = 0; i < REACH_DIRECTIONS; i++) {
			double angle = i * 2.0 * Math.PI / REACH_DIRECTIONS;
			point.set(camera);
			direction.set(first).mul((float) Math.cos(angle)).fma((float) Math.sin(angle), second);
			for (float walked = REACH_STEP; walked <= SHADOW_REACH; walked += REACH_STEP) {
				point.fma(REACH_STEP, direction);
				Vector3f base = clampToCore(point);
				normal.set(point).sub(base).normalize();
				point.set(base).fma(height, normal);
				direction.fma(-direction.dot(normal), normal).normalize();
				if (packLightIsSun(sun, axis, faceFromCube.transform(normal, faceNormal))) {
					return 1.0F;
				}
			}
		}
		return -1.0F;
	}

	private static Vector3f clampToCore(Vector3f point) {
		return new Vector3f(Mth.clamp(point.x, -core, core), Mth.clamp(point.y, -core, core), Mth.clamp(point.z, -core, core));
	}

	private static boolean packLightIsSun(Vector3f sun, Vector3f axis, Vector3f up) {
		double local = Math.acos(Mth.clamp(sun.dot(up) / 0.81649658, -1.0, 1.0));
		if (sun.dot(axis.cross(up, new Vector3f())) < 0.0F) {
			local = -local;
		}
		double d = Mth.frac(local / (2.0 * Math.PI));
		double sunAngle = Mth.frac((2.0 * d + 0.5 - Math.cos(d * Math.PI) * 0.5) / 3.0 + 0.25);
		double tAmin = Mth.frac(sunAngle - 0.033333333);
		double tAlin = tAmin < 0.433333333 ? tAmin * 1.15384615385 : tAmin * 0.882352941176 + 0.117647058824;
		double hA = tAlin > 0.5 ? 1.0 : 0.0;
		double tAfrc = Mth.frac(tAlin * 2.0);
		double tAfrs = tAfrc * tAfrc * (3.0 - 2.0 * tAfrc);
		double tAmix = hA < 0.5 ? 0.3 : -0.1;
		double timeAngle = (tAfrc * (1.0 - tAmix) + tAfrs * tAmix + hA) * 0.5;
		return timeAngle < 0.5325 || timeAngle > 0.9675;
	}

	public static void setCelestial(@Nullable Matrix3f frame) {
		celestial = frame;
	}

	public static Vector3f surfaceUp() {
		return SURFACE_UP;
	}

	public static Matrix4f cubeFromFeet() {
		return CUBE_FROM_FEET;
	}

	public static float core() {
		return core;
	}

	public static float centerY() {
		return centerY;
	}

	public static boolean active() {
		return active;
	}

	public static float moonBrightness() {
		return moonBrightness;
	}

	public static Vector3fc daySky() {
		return DAY_SKY;
	}

	public static float orbit() {
		return orbit;
	}

	public static float fogClear() {
		return fogClear;
	}

	public static Vector3fc sun() {
		return SUN;
	}

	public static Vector3fc interplanetaryCam() {
		return INTERPLANETARY_CAM;
	}

	public static Vector3f closestPlanetCenter() {
		return new Vector3f(CLOSEST_PLANET_CENTER);
	}

	public static float closestPlanetRadius() {
		return closestPlanetRadius;
	}

	public static float overworldRadius() {
		SeamLayout overworld = SeamLayout.ofClient(Level.OVERWORLD);
		return overworld != null ? (float) overworld.radius : 192.0F;
	}

	public static Vector3f overworldCenter() {
		PlanetRegistry.PlanetEntry entry = PlanetRegistry.byDimension(Level.OVERWORLD, true);
		if (entry == null) {
			return new Vector3f();
		}
		Vec3 p = entry.positionAt(currentWorldTicks);
		return new Vector3f((float) p.x, (float) p.y, (float) p.z);
	}

	public static float starMax() {
		return starMax;
	}

	private static double sq(double v) {
		return v * v;
	}

	private static Vec3 sampleBaseFog(ClientLevel level, Vec3 pos) {
		BiomeManager biomeManager = level.getBiomeManager();
		return CubicSampler.gaussianSampleVec3(
			pos.subtract(2.0, 2.0, 2.0).scale(0.25),
			(x, y, z) -> Vec3.fromRGB24(biomeManager.getNoiseBiomeAtQuart(x, y, z).value().getFogColor())
		);
	}

	private static int abgr(float a, float r, float g, float b) {
		int ia = Mth.clamp(Math.round(a * 255.0F), 0, 255);
		int ir = Mth.clamp(Math.round(r * 255.0F), 0, 255);
		int ig = Mth.clamp(Math.round(g * 255.0F), 0, 255);
		int ib = Mth.clamp(Math.round(b * 255.0F), 0, 255);
		return ia << 24 | ib << 16 | ig << 8 | ir;
	}

	/** Samples the colors of the day and the position of the camera and the sun for the current frame. */
	public static void extract(ClientLevel level, Vec3 camera, Vec3 body, double worldTicks, double planetTicks, float partialTicks) {
		interplanetary = false;
		currentWorldTicks = worldTicks;
		SeamLayout layout = SeamLayout.of(level);
		CubeTime.State time = ((CubeTimeLevel) level).cubism$cubeTime();
		active = layout != null;
		if (!active) {
			orbit = 0.0F;
			gasPlanetFade = 0.0F;
			fogClear = 0.0F;
			starRotation = null;
			return;
		}
		PlanetView.prepare();
		radius = layout.radius;
		double[] up = CubeTime.surfaceNormal(layout, body.x, body.y, body.z);
		SURFACE_UP.set((float) up[0], (float) up[1], (float) up[2]).normalize();
		TILT.rotation(new Quaternionf().rotationTo(SURFACE_UP, new Vector3f(0.0F, 1.0F, 0.0F)));
		core = layout.radius - CubeTime.EDGE_BLEND;
		centerY = layout.centerY;

		int face = layout.regionOfX(Mth.floor(camera.x));
		int[] m = layout.rotation(face);
		FRAME.identity();
		for (int row = 0; row < 3; row++) {
			for (int column = 0; column < 3; column++) {
				FRAME.setRowColumn(row, column, m[row * 3 + column]);
			}
		}
		double x = camera.x - layout.offsetX(face) - 0.5;
		double y = camera.y - layout.centerY - 0.5;
		double z = camera.z - 0.5;
		long cameraTicks = Math.floorMod(Math.round(planetTicks) + CubeTime.offsetTicks(layout, body.x, body.y, body.z), CubeTime.DAY_TICKS);
		double cubeX = m[0] * x + m[1] * y + m[2] * z;
		double cubeY = m[3] * x + m[4] * y + m[5] * z;
		double cubeZ = m[6] * x + m[7] * y + m[8] * z;
		FRAME.setColumn(3, new Vector4f((float) cubeX, (float) cubeY, (float) cubeZ, cameraTicks));
		double over = Math.sqrt(sq(cubeX - Math.clamp(cubeX, -core, core)) + sq(cubeY - Math.clamp(cubeY, -core, core))
			+ sq(cubeZ - Math.clamp(cubeZ, -core, core))) - CubeTime.EDGE_BLEND - ORBIT_START;
		orbit = (float) Mth.smoothstep(Mth.clamp(over / ORBIT_SPAN, 0.0, 1.0));
		PlanetRegistry.PlanetEntry planetEntry = PlanetRegistry.byDimension(level.dimension(), true);
		if (planetEntry != null) {
			Matrix3f faceFromCube = FRAME.get3x3(new Matrix3f()).transpose();
			Matrix3f cubeFromSolar = planetEntry.orientationAtF(worldTicks).transpose();
			starRotation = faceFromCube.mul(cubeFromSolar);
		} else {
			starRotation = celestial != null ? new Matrix3f(celestial) : null;
		}
		if (planetEntry != null && planetEntry.gasGiant()) {
			double altAboveSurface = Math.max(0.0, over + ORBIT_START);
			double renderDistBlocks = Minecraft.getInstance().options.getEffectiveRenderDistance() * 16.0;
			double fadeStart = Math.max(8.0, renderDistBlocks * 0.45 - layout.radius * 0.5);
			double fadeSpan = Math.max(24.0, renderDistBlocks * 0.25);
			gasPlanetFade = (float) Mth.smoothstep(Mth.clamp((altAboveSurface - fadeStart) / fadeSpan, 0.0, 1.0));
		} else {
			gasPlanetFade = 0.0F;
		}
		double aboveAir = over + ORBIT_START - (layout.stratosphereTop() - layout.radius);
		double ax = Math.abs(cubeX);
		double ay = Math.abs(cubeY);
		double az = Math.abs(cubeZ);
		double side = Math.max(Math.min(ax, ay), Math.min(Math.max(ax, ay), az));
		double toSide = side - layout.sideSpaceLevel() + 4.0 + FOG_CLEAR_SPAN;
		fogClear = (float) Mth.smoothstep(Mth.clamp(Math.max(aboveAir, toSide) / FOG_CLEAR_SPAN, 0.0, 1.0));
		CUBE_FROM_FEET.set(FRAME).m33(1.0F);

		double[] sun = CubeTime.sunDirection(planetTicks);
		SUN.set((float) sun[0], (float) sun[1], (float) sun[2]);
		planetSkyEnd = RenderSystem.getShaderFogEnd();

		if (level.effects().skyType() != DimensionSpecialEffects.SkyType.NORMAL) {
			DAY_SKY.set(0.0F, 0.0F, 0.0F);
			starMax = 1.0F;
			moonBrightness = 1.0F;
			return;
		}

		Vec3 sample = layout.ownerStorage(camera);
		Vec3 planet = new Vec3(layout.offsetX(0) + 0.5, layout.centerY + layout.radius, 0.5);
		DynamicTexture texture = table;
		if (texture == null) {
			texture = new DynamicTexture(TABLE_SIZE, 3, false);
			texture.setFilter(true, false);
			table = texture;
		}
		boolean gasGiant = planetEntry != null && planetEntry.gasGiant();
		Vec3 gasFogBase = Vec3.ZERO;
		Vec3 gasSkyBase = Vec3.ZERO;
		if (gasGiant) {
			int atmo = planetEntry.atmosphereColor();
			float ar = ((atmo >> 16) & 0xFF) / 255.0F;
			float ag = ((atmo >> 8) & 0xFF) / 255.0F;
			float ab = (atmo & 0xFF) / 255.0F;
			gasFogBase = new Vec3(ar, ag, ab);
			gasSkyBase = new Vec3(ar * 0.72F, ag * 0.64F, ab * 0.60F);
		}
		Vec3 baseFogSample = gasGiant ? gasFogBase : sampleBaseFog(level, sample);
		Vec3 baseFogPlanet = gasGiant ? gasFogBase : (orbit > 0.0F ? sampleBaseFog(level, planet) : Vec3.ZERO);
		float maxStars = 0.0F;
		float maxSky = 1.0E-4F;
		for (int i = 0; i < TABLE_SIZE; i++) {
			long sampleTicks = (long) i * CubeTime.DAY_TICKS / TABLE_SIZE;
			Vec3 sky;
			if (gasGiant) {
				final Vec3 skyBase = gasSkyBase;
				sky = sampleAt(time, sampleTicks, () -> {
					float sunHeight = Mth.clamp(Mth.cos(level.getTimeOfDay(partialTicks) * ((float) Math.PI * 2F)) * 2.0F + 0.5F, 0.0F, 1.0F);
					return level.effects().getBrightnessDependentFogColor(skyBase, sunHeight);
				});
			} else {
				sky = sampleAt(time, sampleTicks, () -> level.getSkyColor(sample, partialTicks));
			}
			Vec3 fog = sampleAt(time, sampleTicks, () -> {
				float sunHeight = Mth.clamp(Mth.cos(level.getTimeOfDay(partialTicks) * ((float) Math.PI * 2F)) * 2.0F + 0.5F, 0.0F, 1.0F);
				return level.effects().getBrightnessDependentFogColor(baseFogSample, sunHeight);
			});
			float stars = sampleAt(time, sampleTicks, () -> level.getStarBrightness(partialTicks));
			float[] glow = sampleAt(time, sampleTicks, () -> level.effects().getSunriseColor(level.getTimeOfDay(partialTicks), partialTicks));
			if (orbit > 0.0F && !gasGiant) {
				Vec3 planetSky = sampleAt(time, sampleTicks, () -> level.getSkyColor(planet, partialTicks));
				Vec3 planetFog = sampleAt(time, sampleTicks, () -> {
					float sunHeight = Mth.clamp(Mth.cos(level.getTimeOfDay(partialTicks) * ((float) Math.PI * 2F)) * 2.0F + 0.5F, 0.0F, 1.0F);
					return level.effects().getBrightnessDependentFogColor(baseFogPlanet, sunHeight);
				});
				float planetStars = sampleAt(time, sampleTicks, () -> level.getStarBrightness(partialTicks));
				float[] planetGlow = sampleAt(time, sampleTicks, () -> level.effects().getSunriseColor(level.getTimeOfDay(partialTicks), partialTicks));
				sky = sky.lerp(planetSky, orbit);
				fog = fog.lerp(planetFog, orbit);
				stars = Mth.lerp(orbit, stars, planetStars);
				float gr = Mth.lerp(orbit, glow != null ? glow[0] : 0.0F, planetGlow != null ? planetGlow[0] : 0.0F);
				float gg = Mth.lerp(orbit, glow != null ? glow[1] : 0.0F, planetGlow != null ? planetGlow[1] : 0.0F);
				float gb = Mth.lerp(orbit, glow != null ? glow[2] : 0.0F, planetGlow != null ? planetGlow[2] : 0.0F);
				float ga = Mth.lerp(orbit, glow != null ? glow[3] : 0.0F, planetGlow != null ? planetGlow[3] : 0.0F);
				glow = new float[] {gr, gg, gb, ga};
			}
			float gr = glow != null ? glow[0] : 0.0F;
			float gg = glow != null ? glow[1] : 0.0F;
			float gb = glow != null ? glow[2] : 0.0F;
			float ga = glow != null ? glow[3] : 0.0F;
			texture.getPixels().setPixelRGBA(i, 0, abgr(stars, (float) sky.x, (float) sky.y, (float) sky.z));
			texture.getPixels().setPixelRGBA(i, 1, abgr(1.0F, (float) fog.x, (float) fog.y, (float) fog.z));
			texture.getPixels().setPixelRGBA(i, 2, abgr(ga, gr, gg, gb));
			maxStars = Math.max(maxStars, stars);
			float brightest = (float) Math.max(sky.x, Math.max(sky.y, sky.z));
			if (brightest > maxSky) {
				maxSky = brightest;
				DAY_SKY.set((float) sky.x, (float) sky.y, (float) sky.z);
			}
		}
		texture.upload();
		starMax = Math.max(maxStars, 0.01F);

		final Vec3 camGasSkyBase = gasSkyBase;
		Vec3 cameraSky = sampleAt(time, cameraTicks, () -> gasGiant
			? level.effects().getBrightnessDependentFogColor(camGasSkyBase, Mth.clamp(Mth.cos(level.getTimeOfDay(partialTicks) * ((float) Math.PI * 2F)) * 2.0F + 0.5F, 0.0F, 1.0F))
			: level.getSkyColor(sample, partialTicks));
		float daylight = (float) Math.max(cameraSky.x, Math.max(cameraSky.y, cameraSky.z)) / maxSky;
		moonBrightness = Mth.lerp(orbit, 1.0F - 0.85F * Mth.clamp(daylight, 0.0F, 1.0F), 1.0F);
	}

	/** True when an Iris shaderpack handles the planetary atmosphere, so vanilla stars should not be stamped over it. */
	public static boolean irisPlanetSky() {
		return !interplanetary && irisShaderPackActive();
	}

	/** Visibility of deep-space sky objects (distant planets, asteroid belt) through the planetary atmosphere.
	 * Always visible from inside planets (brightening smoothly from day to night and orbit). */
	public static float irisSpaceVisibility() {
		if (interplanetary) {
			return 1.0F;
		}
		float night = 0.0F;
		if (celestial != null) {
			float sunDotUp = celestial.getColumn(1, new Vector3f()).dot(SURFACE_UP);
			night = (float) Mth.smoothstep(Mth.clamp((0.28F - sunDotUp) / 0.42F, 0.0F, 1.0F));
		}
		float spaceReveal = (float) Mth.smoothstep(Mth.clamp((orbit - 0.10F) / 0.55F, 0.0F, 1.0F));
		return Mth.lerp(Math.max(night, spaceReveal), 0.65F, 1.0F);
	}

	private static <T> T sampleAt(CubeTime.@Nullable State time, long sampleTicks, java.util.function.Supplier<T> action) {
		return time != null ? time.sampleAt(sampleTicks, action) : action.get();
	}

	/** Draws black space, for the stars that the caller draws next. */
	public static void renderSpace(Matrix4f modelView, Matrix4f projection) {
		renderSpace(modelView, projection, 1.0F);
	}

	/** Draws black space with {@code alpha} opacity, for transitioning from non-normal skies. */
	public static void renderSpace(Matrix4f modelView, Matrix4f projection, float alpha) {
		if (alpha <= 0.0F) {
			return;
		}
		ShaderInstance shader = GameRenderer.getPositionShader();
		if (shader == null) {
			return;
		}
		VertexBuffer vertices = ensureBox();
		RenderSystem.disableCull();
		if (alpha < 1.0F) {
			RenderSystem.enableBlend();
			RenderSystem.defaultBlendFunc();
		} else {
			RenderSystem.disableBlend();
		}
		RenderSystem.depthMask(false);
		RenderSystem.setShaderColor(0.0F, 0.0F, 0.0F, alpha);
		vertices.bind();
		vertices.drawWithShader(modelView, projection, shader);
		VertexBuffer.unbind();
		RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
		RenderSystem.depthMask(true);
		if (alpha < 1.0F) {
			RenderSystem.disableBlend();
		}
		RenderSystem.enableCull();
	}

	/** Sets up starfield, central Sun, and orbiting multi-planet state when the camera is in {@code cubism:space}. */
	public static void extractInterplanetary(Vec3 camera, double worldTicks) {
		active = true;
		interplanetary = true;
		currentWorldTicks = worldTicks;
		starRotation = null;
		orbit = 1.0F;
		fogClear = 1.0F;
		starMax = 1.0F;
		planetSkyEnd = 1.0F;
		moonBrightness = 1.0F;
		INTERPLANETARY_CAM.set((float) camera.x, (float) camera.y, (float) camera.z);
		SUN.set(SolarSystem.sunDirectionFrom(camera.x, camera.y, camera.z));
		TILT.identity();
		PlanetRegistry.PlanetEntry closest = PlanetRegistry.closest(camera.x, camera.y, camera.z, worldTicks, true);
		if (closest != null) {
			SeamLayout planetLayout = SeamLayout.ofClient(closest.dimension());
			Vec3 pPos = closest.positionAt(worldTicks);
			CLOSEST_PLANET_CENTER.set((float) pPos.x, (float) pPos.y, (float) pPos.z);
			closestPlanetRadius = closest.radius();
			radius = closest.radius();
			core = planetLayout != null ? planetLayout.radius - planetLayout.edgeRounding() : closest.radius() - closest.edgeRounding();
			centerY = planetLayout != null ? planetLayout.centerY : (float) pPos.y;
			Matrix3f cubeFromSolar = closest.orientationAtF(worldTicks).transpose();
			Vector3f camLocal = cubeFromSolar.transform(new Vector3f(
				(float) (camera.x - pPos.x),
				(float) (camera.y - pPos.y),
				(float) (camera.z - pPos.z)
			));
			FRAME.identity().set3x3(cubeFromSolar);
			FRAME.setColumn(3, new Vector4f(camLocal.x, camLocal.y, camLocal.z, 0.0F));
			CUBE_FROM_FEET.set(FRAME).m33(1.0F);
		}
	}

	/** Draws the air over the space and stars. */
	public static void renderAir(Matrix4f modelView, Matrix4f projection) {
		if (interplanetary) {
			return;
		}
		ShaderInstance shader = airShader;
		DynamicTexture texture = table;
		if (shader == null || texture == null) {
			return;
		}
		VertexBuffer vertices = ensureBox();
		RenderSystem.disableCull();
		RenderSystem.enableBlend();
		RenderSystem.blendFuncSeparate(
			GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
			GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA
		);
		RenderSystem.setShaderTexture(0, texture.getId());
		RenderSystem.setShaderColor(radius, starMax, orbit, planetSkyEnd);
		RenderSystem.setTextureMatrix(FRAME);
		Uniform modelOffset = shader.getUniform("ModelOffset");
		if (modelOffset != null) {
			modelOffset.set(SUN);
		}
		vertices.bind();
		vertices.drawWithShader(modelView, projection, shader);
		VertexBuffer.unbind();
		RenderSystem.resetTextureMatrix();
		RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
		RenderSystem.defaultBlendFunc();
		RenderSystem.enableCull();
	}

	public static boolean interplanetary() {
		return interplanetary;
	}

	static double currentWorldTicks() {
		return currentWorldTicks;
	}

	/** Draws other visible orbiting planets in the skybox as seen from inside the current planet. */
	public static void renderOtherPlanets(Matrix4f modelView, Matrix4f projection, float fade) {
		ShaderInstance shader = PlanetView.shader;
		if (interplanetary || fade <= 0.0F || shader == null) {
			return;
		}
		ClientLevel level = Minecraft.getInstance().level;
		PlanetRegistry.PlanetEntry self = level == null ? null : PlanetRegistry.byDimension(level.dimension(), true);
		if (self == null) {
			return;
		}
		Matrix4f savedFrame = new Matrix4f(FRAME);
		Matrix3f cubeFromFaceA = savedFrame.get3x3(new Matrix3f());
		Matrix3f solarFromCubeA = self.orientationAtF(currentWorldTicks);
		Matrix3f solarFromFace = new Matrix3f(solarFromCubeA).mul(cubeFromFaceA);

		Vec3 selfPos = self.positionAt(currentWorldTicks);
		Vector3f camSolarOff = solarFromCubeA.transform(new Vector3f(savedFrame.m30(), savedFrame.m31(), savedFrame.m32()));
		double camX = selfPos.x + camSolarOff.x;
		double camY = selfPos.y + camSolarOff.y;
		double camZ = selfPos.z + camSolarOff.z;

		List<PlanetRegistry.PlanetEntry> planets = new ArrayList<>();
		for (PlanetRegistry.PlanetEntry planet : PlanetRegistry.all(true)) {
			if (planet.visibleFromSpace() && !planet.sun() && !planet.dimension().equals(self.dimension())) {
				planets.add(planet);
			}
		}
		if (planets.isEmpty()) {
			return;
		}
		planets.sort((a, b) -> Double.compare(
			b.distanceToSqr(camX, camY, camZ, currentWorldTicks),
			a.distanceToSqr(camX, camY, camZ, currentWorldTicks)
		));
		try {
			for (PlanetRegistry.PlanetEntry planet : planets) {
				SeamLayout planetLayout = SeamLayout.ofClient(planet.dimension());
				@Nullable VertexBuffer @Nullable [] faces = PlanetView.faceMeshes(planet.dimension(), planetLayout);
				if (faces == null || planetLayout == null) {
					continue;
				}
				Vec3 pPos = planet.positionAt(currentWorldTicks);
				Matrix3f cubeFromSolarB = planet.orientationAtF(currentWorldTicks).transpose();
				Matrix3f cubeBFromFace = new Matrix3f(cubeFromSolarB).mul(solarFromFace);
				Vector3f camInCubeB = cubeFromSolarB.transform(new Vector3f(
					(float) (camX - pPos.x),
					(float) (camY - pPos.y),
					(float) (camZ - pPos.z)
				));
				Vector3f sunInCubeB = cubeFromSolarB.transform(SolarSystem.sunDirectionFrom(pPos.x, pPos.y, pPos.z)).normalize();

				FRAME.identity().set3x3(cubeBFromFace);
				FRAME.setColumn(3, new Vector4f(camInCubeB.x, camInCubeB.y, camInCubeB.z, savedFrame.m33()));
				drawCompletePlanet(modelView, projection, shader, faces, planetLayout, planet, sunInCubeB, fade, true);
			}
		} finally {
			FRAME.set(savedFrame);
		}
	}

	private record SpaceBody(PlanetRegistry.@Nullable PlanetEntry planet, double distSqr) {}

	/** Draws the central 3D Sun, Solar Asteroid Belt, and all orbiting/spinning planets in {@code cubism:space}, or the current planet from orbit. */
	public static void renderPlanet(Matrix4f modelView, Matrix4f projection) {
		ShaderInstance shader = PlanetView.shader;
		float planetFade = interplanetary ? orbit : Math.max(orbit, gasPlanetFade);
		if (planetFade <= 0.0F || shader == null) {
			return;
		}
		if (interplanetary) {
			Matrix4f savedFrame = new Matrix4f(FRAME);
			try {
				// Draw the Solar Main Asteroid Belt centered on the Sun (0, 0, 0) in Solar System frame.
				FRAME.identity();
				FRAME.setColumn(3, new Vector4f(INTERPLANETARY_CAM.x, INTERPLANETARY_CAM.y, INTERPLANETARY_CAM.z, 0.0F));
				AsteroidRingView.render(modelView, projection, FRAME, SUN, 0.42F * orbit, 1.0F * orbit);
				RenderSystem.depthMask(true);
				RenderSystem.clear(org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
				RenderSystem.depthMask(false);

				// Sort all visible planets + the central 3D Sun back-to-front for accurate eclipses and transits.
				List<SpaceBody> bodies = new ArrayList<>();
				bodies.add(new SpaceBody(null, INTERPLANETARY_CAM.lengthSquared()));
				for (PlanetRegistry.PlanetEntry planet : PlanetRegistry.all(true)) {
					if (planet.visibleFromSpace() && !planet.sun()) {
						bodies.add(new SpaceBody(
							planet,
							planet.distanceToSqr(INTERPLANETARY_CAM.x, INTERPLANETARY_CAM.y, INTERPLANETARY_CAM.z, currentWorldTicks)
						));
					}
				}
				bodies.sort((a, b) -> Double.compare(b.distSqr(), a.distSqr()));

				for (SpaceBody body : bodies) {
					PlanetRegistry.PlanetEntry planet = body.planet();
					if (planet == null) {
						renderSpaceSun(modelView, projection, orbit);
						continue;
					}
					SeamLayout planetLayout = SeamLayout.ofClient(planet.dimension());
					@Nullable VertexBuffer @Nullable [] faces = PlanetView.faceMeshes(planet.dimension(), planetLayout);
					if (faces == null || planetLayout == null) {
						continue;
					}
					Vec3 pPos = planet.positionAt(currentWorldTicks);
					Matrix3f cubeFromSolar = planet.orientationAtF(currentWorldTicks).transpose();
					Vector3f camInCube = cubeFromSolar.transform(new Vector3f(
						(float) (INTERPLANETARY_CAM.x - pPos.x),
						(float) (INTERPLANETARY_CAM.y - pPos.y),
						(float) (INTERPLANETARY_CAM.z - pPos.z)
					));
					Vector3f sunInCube = cubeFromSolar.transform(SolarSystem.sunDirectionFrom(pPos.x, pPos.y, pPos.z)).normalize();

					FRAME.identity().set3x3(cubeFromSolar);
					FRAME.setColumn(3, new Vector4f(camInCube.x, camInCube.y, camInCube.z, 0.0F));
					drawCompletePlanet(modelView, projection, shader, faces, planetLayout, planet, sunInCube, orbit, true);
				}
			} finally {
				FRAME.set(savedFrame);
			}
			return;
		}

		@Nullable VertexBuffer @Nullable [] faces = PlanetView.faceMeshes();
		SeamLayout layout = SeamClient.layout;
		if (faces == null || layout == null) {
			return;
		}
		ClientLevel level = Minecraft.getInstance().level;
		PlanetRegistry.PlanetEntry entry = level == null ? null : PlanetRegistry.byDimension(level.dimension(), true);
		int atmoColor = entry != null ? entry.atmosphereColor() : 0x5CA0FF;
		float atmoStrength = entry != null ? entry.atmosphereStrength() : 0.72F;
		boolean hasClouds = entry == null || entry.hasClouds();
		int cloudLayers = entry != null ? entry.cloudLayers() : 2;
		boolean gasGiant = entry != null && entry.gasGiant();
		boolean isSun = entry != null && entry.sun();
		float coreSize = layout.radius - layout.edgeRounding();
		float edgeSize = layout.edgeRounding();
		if (isSun) {
			// Negative atmosphere strength signals self-luminous solar rendering in planet.fsh (never dark/night).
			drawPlanetFaces(modelView, projection, shader, faces, layout, coreSize, edgeSize, atmoColor, -Math.max(0.25F, atmoStrength), planetFade, SUN, true);
			return;
		}
		drawPlanetAtmosphere(modelView, projection, coreSize, edgeSize, atmoColor, atmoStrength, orbit, SUN, 0.0F);
		drawPlanetFaces(modelView, projection, shader, faces, layout, coreSize, edgeSize, atmoColor, atmoStrength, planetFade, SUN, true);
		if (hasClouds && cloudLayers > 0) {
			drawPlanetClouds(modelView, projection, coreSize, edgeSize, atmoColor, atmoStrength, orbit, SUN, cloudLayers, gasGiant);
		}
		drawPlanetAtmosphere(modelView, projection, coreSize, edgeSize, atmoColor, atmoStrength, orbit, SUN, 1.0F);
	}

	private static void drawCompletePlanet(
		Matrix4f modelView, Matrix4f projection, ShaderInstance shader,
		@Nullable VertexBuffer[] faces, SeamLayout planetLayout, PlanetRegistry.PlanetEntry planet,
		Vector3f sunDirCube, float fade, boolean clearDepthAfter
	) {
		float coreSize = planetLayout.radius - planetLayout.edgeRounding();
		float edgeSize = planetLayout.edgeRounding();
		int atmoColor = planet.atmosphereColor();
		float atmoStrength = planet.atmosphereStrength();
		boolean isOverworld = planet.dimension().equals(net.minecraft.world.level.Level.OVERWORLD);
		// Pass 1: outer atmospheric limb scattering behind the planet silhouette.
		drawPlanetAtmosphere(modelView, projection, coreSize, edgeSize, atmoColor, atmoStrength, fade, sunDirCube, 0.0F);
		// Pass 2: solid terrain cube faces shaded by this planet's sun direction.
		drawPlanetFaces(modelView, projection, shader, faces, planetLayout, coreSize, edgeSize, atmoColor, atmoStrength, fade, sunDirCube, clearDepthAfter && !isOverworld);
		// Pass 3: dual-layer volumetric drifting clouds (cumulus + high cirrus / gas giant jet streams).
		if (planet.hasClouds() && planet.cloudLayers() > 0) {
			drawPlanetClouds(modelView, projection, coreSize, edgeSize, atmoColor, atmoStrength, fade, sunDirCube, planet.cloudLayers(), planet.gasGiant());
		}
		// Pass 4: subtle front atmospheric aerial-perspective veil so clouds sit nestled inside the atmosphere.
		drawPlanetAtmosphere(modelView, projection, coreSize, edgeSize, atmoColor, atmoStrength, fade, sunDirCube, 1.0F);
		if (isOverworld) {
			OverworldRingView.render(modelView, projection, FRAME, sunDirCube, planetLayout.radius, 0.85F * fade);
			if (clearDepthAfter) {
				RenderSystem.depthMask(true);
				RenderSystem.clear(org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
				RenderSystem.depthMask(false);
			}
		}
	}

	private static boolean irisShaderPackActive() {
		return SeamClient.IRIS && dev.cubism.client.compat.iris.IrisLink.shaderPackActive();
	}

	private static void drawPlanetAtmosphere(
		Matrix4f modelView, Matrix4f projection, float coreSize, float edgeSize,
		int atmoColor, float atmoStrength, float fade, Vector3f sunDir, float frontVeilMode
	) {
		float hdrScale = irisShaderPackActive() ? 1.45F : 1.0F;
		drawPlanetBoxShader(atmosphereShader, modelView, projection, coreSize, edgeSize, fade, hdrScale, atmoColor, atmoStrength, sunDir, frontVeilMode, 0.0F);
	}

	private static void drawPlanetClouds(
		Matrix4f modelView, Matrix4f projection, float coreSize, float edgeSize,
		int atmoColor, float atmoStrength, float fade, Vector3f sunDir, int cloudLayers, boolean gasGiant
	) {
		ClientLevel level = Minecraft.getInstance().level;
		float drift = level == null ? 0.0F : (float) ((level.getGameTime() % 240000L) * 0.0025);
		float layerFlag = (cloudLayers >= 2 ? 2.0F : 1.0F) + (gasGiant ? 10.0F : 0.0F);
		drawPlanetBoxShader(planetCloudsShader, modelView, projection, coreSize, edgeSize, fade, drift, atmoColor, atmoStrength, sunDir, layerFlag, 0.0F);
	}

	private static void drawPlanetBoxShader(
		@Nullable ShaderInstance shader, Matrix4f modelView, Matrix4f projection,
		float coreSize, float edgeSize, float fade, float wParam, int atmoColor, float atmoStrength,
		Vector3f sunDir, float extraMode, float unused
	) {
		if (shader == null || atmoStrength <= 0.0F) {
			return;
		}
		VertexBuffer vertices = ensureBox();
		RenderSystem.disableDepthTest();
		RenderSystem.disableCull();
		RenderSystem.enableBlend();
		RenderSystem.blendFuncSeparate(
			GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
			GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA
		);
		RenderSystem.depthMask(false);
		RenderSystem.setShaderColor(coreSize, edgeSize, fade, wParam);
		RenderSystem.setTextureMatrix(FRAME);
		Uniform modelOffset = shader.getUniform("ModelOffset");
		if (modelOffset != null) {
			modelOffset.set(sunDir);
		}
		Uniform atmosphereUniform = shader.getUniform("AtmosphereColor");
		if (atmosphereUniform != null) {
			atmosphereUniform.set(
				((atmoColor >> 16) & 0xFF) / 255.0F,
				((atmoColor >> 8) & 0xFF) / 255.0F,
				(atmoColor & 0xFF) / 255.0F,
				atmoStrength
			);
		}
		Uniform cloudHdrUniform = shader.getUniform("CloudHdr");
		if (cloudHdrUniform != null) {
			cloudHdrUniform.set(irisShaderPackActive() ? 1.15F : 1.0F);
		}
		Uniform layerModeUniform = shader.getUniform("LayerMode");
		if (layerModeUniform != null) {
			layerModeUniform.set(extraMode);
		}
		shader.setDefaultUniforms(VertexFormat.Mode.TRIANGLES, modelView, projection, Minecraft.getInstance().getWindow());
		shader.apply();
		if (SeamClient.IRIS) {
			dev.cubism.client.compat.iris.IrisLink.allowCustomSkyShader();
		}
		RenderSystem.disableDepthTest();
		RenderSystem.depthMask(false);
		try {
			vertices.bind();
			vertices.draw();
		} finally {
			shader.clear();
			VertexBuffer.unbind();
			RenderSystem.resetTextureMatrix();
			RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
			RenderSystem.defaultBlendFunc();
			RenderSystem.enableDepthTest();
			RenderSystem.enableCull();
		}
	}

	private static void drawPlanetFaces(
		Matrix4f modelView, Matrix4f projection, ShaderInstance shader,
		@Nullable VertexBuffer[] faces, SeamLayout layout, float coreSize, float edgeSize, int atmoColor, float atmoStrength,
		float fade, Vector3f sunDir, boolean clearDepthAfter
	) {
		Vector3f camera = FRAME.getTranslation(new Vector3f());
		Integer[] order = new Integer[SeamLayout.FACES.length];
		double[] distance = new double[order.length];
		for (int face = 0; face < order.length; face++) {
			int[] m = layout.rotation(face);
			double dx = m[1] * layout.radius - camera.x;
			double dy = m[4] * layout.radius - camera.y;
			double dz = m[7] * layout.radius - camera.z;
			distance[face] = dx * dx + dy * dy + dz * dz;
			order[face] = face;
		}
		java.util.Arrays.sort(order, (a, b) -> Double.compare(distance[b], distance[a]));

		RenderSystem.enableDepthTest();
		RenderSystem.enableCull();
		RenderSystem.depthMask(true);
		RenderSystem.clear(org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
		RenderSystem.enableBlend();
		RenderSystem.defaultBlendFunc();
		float planetHdrScale = irisShaderPackActive() ? 1.35F : 1.0F;
		RenderSystem.setShaderColor(coreSize, edgeSize, fade, planetHdrScale);
		RenderSystem.setTextureMatrix(FRAME);
		Uniform modelOffset = shader.getUniform("ModelOffset");
		if (modelOffset != null) {
			modelOffset.set(sunDir);
		}
		Uniform atmosphereUniform = shader.getUniform("AtmosphereColor");
		if (atmosphereUniform != null) {
			atmosphereUniform.set(
				((atmoColor >> 16) & 0xFF) / 255.0F,
				((atmoColor >> 8) & 0xFF) / 255.0F,
				(atmoColor & 0xFF) / 255.0F,
				atmoStrength
			);
		}
		shader.setDefaultUniforms(VertexFormat.Mode.TRIANGLES, modelView, projection, Minecraft.getInstance().getWindow());
		shader.apply();
		if (SeamClient.IRIS) {
			dev.cubism.client.compat.iris.IrisLink.allowCustomSkyShader();
		}
		RenderSystem.depthMask(true);
		try {
			for (int face : order) {
				VertexBuffer vb = faces[face];
				if (vb != null && !vb.isInvalid()) {
					vb.bind();
					vb.draw();
				}
			}
		} finally {
			shader.clear();
			VertexBuffer.unbind();
			RenderSystem.resetTextureMatrix();
			RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
			if (clearDepthAfter) {
				RenderSystem.depthMask(true);
				RenderSystem.clear(org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
				RenderSystem.depthMask(false);
			}
		}
	}

	/** Renders the central 3D cube Sun at {@link SolarSystem#SUN_CENTER} in {@code cubism:space} in exact true perspective. */
	private static void renderSpaceSun(Matrix4f modelView, Matrix4f projection, float alpha) {
		ShaderInstance shader = sunShader;
		if (shader == null || alpha <= 0.001F) {
			return;
		}
		PlanetRegistry.PlanetEntry sunEntry = PlanetRegistry.sun(true);
		float sunRadius = sunEntry != null ? (float) sunEntry.radius() : (float) SolarSystem.SUN_RADIUS;
		float rawDist = INTERPLANETARY_CAM.length();
		float invRaw = rawDist > 1.0E-4F ? 1.0F / rawDist : 0.0F;
		Vector3f toSun = invRaw > 0.0F
			? new Vector3f(-INTERPLANETARY_CAM.x * invRaw, -INTERPLANETARY_CAM.y * invRaw, -INTERPLANETARY_CAM.z * invRaw)
			: new Vector3f(0.0F, 1.0F, 0.0F);
		float dist = Math.max(sunRadius * 1.05F, rawDist);
		float angRatio = sunRadius / dist;
		boolean irisActive = irisShaderPackActive();

		// Organic corona scales proportionally with apparent angular size and softens cleanly near orbital entry.
		float coronaScaleMult = Mth.clamp(angRatio * 12.5F, 0.45F, 4.8F);
		float closeSoften = sunEntry != null
			? Mth.clamp((dist - (float) sunEntry.entryRadius() * 0.75F) / 380.0F, 0.25F, 1.0F)
			: 1.0F;
		renderSunCoronaDir(modelView, projection, toSun, alpha * closeSoften, irisActive, coronaScaleMult);

		// Uniformly scale world-space (sun - camera) by skyDist / dist: preserves 100% exact 3D perspective at all distances.
		float hdrScale = irisActive ? 2.6F : 1.0F;
		float skyDist = 25.0F;
		float sunRadiusScaled = skyDist * angRatio;
		Matrix3f sunOrient = sunEntry != null
			? sunEntry.orientationAtF(currentWorldTicks)
			: SolarSystem.sunToSpaceMatrixF(currentWorldTicks);
		Matrix4f sunModelView = new Matrix4f(modelView)
			.translate(toSun.x * skyDist, toSun.y * skyDist, toSun.z * skyDist)
			.mul(new Matrix4f().set(sunOrient))
			.scale(sunRadiusScaled);

		VertexBuffer vertices = ensureSunCube();
		RenderSystem.enableDepthTest();
		RenderSystem.depthMask(true);
		RenderSystem.clear(org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
		RenderSystem.enableCull();
		RenderSystem.enableBlend();
		RenderSystem.defaultBlendFunc();
		RenderSystem.setShaderColor(1.0F, hdrScale, 1.0F, alpha);
		Uniform sunTimeUniform = shader.getUniform("SunTime");
		if (sunTimeUniform != null) {
			sunTimeUniform.set((float) ((currentWorldTicks % 240000.0) * 0.015));
		}
		shader.setDefaultUniforms(VertexFormat.Mode.TRIANGLES, sunModelView, projection, Minecraft.getInstance().getWindow());
		shader.apply();
		if (SeamClient.IRIS) {
			dev.cubism.client.compat.iris.IrisLink.allowCustomSkyShader();
		}
		RenderSystem.enableCull();
		RenderSystem.depthMask(true);
		try {
			vertices.bind();
			vertices.draw();
		} finally {
			shader.clear();
			VertexBuffer.unbind();
			RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
			RenderSystem.defaultBlendFunc();
			RenderSystem.enableCull();
			RenderSystem.depthMask(true);
			RenderSystem.clear(org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
			RenderSystem.depthMask(false);
		}
	}

	/** Draws a bright, solid 3D cube sun and orbital corona in a planet's skybox, scaled by orbital distance. */
	public static void renderSun(Matrix4f modelView, Matrix4f projection, float rainBrightness, float alpha) {
		ShaderInstance shader = sunShader;
		Matrix3f frame = celestial;
		if (shader == null || frame == null || alpha <= 0.001F) {
			return;
		}
		ClientLevel level = Minecraft.getInstance().level;
		PlanetRegistry.PlanetEntry self = level == null ? null : PlanetRegistry.byDimension(level.dimension(), true);
		if (self != null && self.sun()) {
			return;
		}
		float rainFade = Mth.lerp(orbit, Mth.clamp(rainBrightness, 0.0F, 1.0F), 1.0F);
		float sunDotUp = frame.getColumn(1, new Vector3f()).dot(SURFACE_UP);
		float horizonFade = Mth.lerp(orbit, Mth.clamp((sunDotUp + 0.18F) / 0.22F, 0.0F, 1.0F), 1.0F);
		float visibility = rainFade * horizonFade * alpha;
		if (visibility <= 0.001F) {
			return;
		}
		boolean irisActive = irisShaderPackActive();
		double orbitDist = self != null && self.orbitRadius() > 100.0 ? self.orbitRadius() : 4550.0;
		PlanetRegistry.PlanetEntry sunEntry = PlanetRegistry.sun(true);
		double sunRad = sunEntry != null ? sunEntry.radius() : SolarSystem.SUN_RADIUS;
		float sunScale = Mth.clamp(100.0F * (float) (sunRad / orbitDist), 2.8F, 15.0F);
		float coronaScaleMult = Mth.clamp((float) (4550.0 / orbitDist), 0.55F, 1.95F);

		renderSunCoronaDir(modelView, projection, frame.getColumn(1, new Vector3f()).normalize(), visibility, irisActive, coronaScaleMult);

		float hdrScale = irisActive ? Mth.lerp(orbit, 2.1F, 2.4F) : 1.0F;
		float sunSpin = (float) ((currentWorldTicks / SolarSystem.SUN_ROTATION_PERIOD_TICKS) * Math.PI * 2.0);
		Matrix4f sunModelView = new Matrix4f(modelView)
			.rotate(new Quaternionf().setFromNormalized(frame))
			.translate(0.0F, 100.0F, 0.0F)
			.rotateY((float) Math.toRadians(38.0) + sunSpin)
			.rotateX((float) Math.toRadians(28.0))
			.rotateZ((float) Math.toRadians(16.0))
			.scale(sunScale);
		VertexBuffer vertices = ensureSunCube();
		RenderSystem.enableDepthTest();
		RenderSystem.depthMask(false);
		RenderSystem.enableCull();
		RenderSystem.enableBlend();
		RenderSystem.defaultBlendFunc();
		RenderSystem.setShaderColor(rainFade, hdrScale, horizonFade, alpha);
		Uniform sunTimeUniform = shader.getUniform("SunTime");
		if (sunTimeUniform != null) {
			sunTimeUniform.set((float) ((currentWorldTicks % 240000.0) * 0.015));
		}
		shader.setDefaultUniforms(VertexFormat.Mode.TRIANGLES, sunModelView, projection, Minecraft.getInstance().getWindow());
		shader.apply();
		if (SeamClient.IRIS) {
			dev.cubism.client.compat.iris.IrisLink.allowCustomSkyShader();
		}
		RenderSystem.enableCull();
		RenderSystem.depthMask(false);
		try {
			vertices.bind();
			vertices.draw();
		} finally {
			shader.clear();
			VertexBuffer.unbind();
			RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
			RenderSystem.defaultBlendFunc();
			RenderSystem.enableCull();
		}
	}

	private static void renderSunCoronaDir(
		Matrix4f modelView, Matrix4f projection, Vector3f sunDirWorld, float visibility, boolean irisActive, float scaleMult
	) {
		ShaderInstance shader = sunCoronaShader;
		float flareIntensity = dev.cubism.client.ClientConfig.sunFlareIntensity;
		if (shader == null || flareIntensity <= 0.001F) {
			return;
		}
		Vector3f sunViewPos = new Vector3f(sunDirWorld).normalize();
		modelView.transformDirection(sunViewPos).mul(102.0F);
		if (sunViewPos.z >= -8.0F) {
			return;
		}
		float edgeVis = Mth.clamp((-sunViewPos.z - 8.0F) / 20.0F, 0.0F, 1.0F);
		float coronaVis = visibility * edgeVis;
		if (coronaVis <= 0.001F) {
			return;
		}
		float coronaSize = 46.0F * scaleMult;
		Matrix4f coronaModelView = new Matrix4f()
			.translate(sunViewPos.x, sunViewPos.y, sunViewPos.z)
			.scale(coronaSize, coronaSize, 1.0F);
		float coronaHdr = irisActive ? 1.50F : 1.0F;
		VertexBuffer quad = ensureSunCoronaQuad();
		RenderSystem.enableDepthTest();
		RenderSystem.depthMask(false);
		RenderSystem.disableCull();
		RenderSystem.enableBlend();
		RenderSystem.blendFuncSeparate(
			GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE,
			GlStateManager.SourceFactor.ZERO, GlStateManager.DestFactor.ONE
		);
		RenderSystem.setShaderColor(coronaVis, coronaHdr, orbit, flareIntensity);
		Uniform sunTimeUniform = shader.getUniform("SunTime");
		if (sunTimeUniform != null) {
			sunTimeUniform.set((float) ((currentWorldTicks % 240000.0) * 0.015));
		}
		shader.setDefaultUniforms(VertexFormat.Mode.TRIANGLES, coronaModelView, projection, Minecraft.getInstance().getWindow());
		shader.apply();
		if (SeamClient.IRIS) {
			dev.cubism.client.compat.iris.IrisLink.allowCustomSkyShader();
		}
		RenderSystem.disableCull();
		RenderSystem.depthMask(false);
		try {
			quad.bind();
			quad.draw();
		} finally {
			shader.clear();
			VertexBuffer.unbind();
			RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
			RenderSystem.defaultBlendFunc();
			RenderSystem.enableCull();
		}
	}

	/** Draws the Solar Main Asteroid Belt as seen in the sky from inside any planet. */
	public static void renderAsteroidRing(Matrix4f modelView, Matrix4f projection, float visibility) {
		if (interplanetary || visibility <= 0.005F) {
			return;
		}
		ClientLevel level = Minecraft.getInstance().level;
		PlanetRegistry.PlanetEntry self = level == null ? null : PlanetRegistry.byDimension(level.dimension(), true);
		if (self == null) {
			return;
		}
		Matrix4f savedFrame = new Matrix4f(FRAME);
		try {
			Matrix3f cubeFromFaceA = savedFrame.get3x3(new Matrix3f());
			Matrix3f solarFromCubeA = self.orientationAtF(currentWorldTicks);
			Matrix3f solarFromFace = new Matrix3f(solarFromCubeA).mul(cubeFromFaceA);
			Vec3 selfPos = self.positionAt(currentWorldTicks);
			Vector3f camSolarOff = solarFromCubeA.transform(new Vector3f(savedFrame.m30(), savedFrame.m31(), savedFrame.m32()));
			FRAME.identity().set3x3(solarFromFace);
			FRAME.setColumn(3, new Vector4f(
				(float) (selfPos.x + camSolarOff.x),
				(float) (selfPos.y + camSolarOff.y),
				(float) (selfPos.z + camSolarOff.z),
				0.0F
			));
			AsteroidRingView.render(modelView, projection, FRAME, SUN, 0.36F * visibility, 0.90F * visibility);
			RenderSystem.depthMask(true);
			RenderSystem.clear(org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
			RenderSystem.depthMask(false);
		} finally {
			FRAME.set(savedFrame);
		}
		if (level.dimension().equals(net.minecraft.world.level.Level.OVERWORLD)) {
			OverworldRingView.render(modelView, projection, FRAME, SUN, overworldRadius(), 0.85F * visibility);
		}
	}

	public static void reset() {
		active = false;
		interplanetary = false;
		orbit = 0.0F;
		fogClear = 0.0F;
		celestial = null;
		starRotation = null;
	}

	public static void close() {
		reset();
		AsteroidRingView.close();
		OverworldRingView.close();
		if (box != null) {
			box.close();
			box = null;
		}
		if (sunCube != null) {
			sunCube.close();
			sunCube = null;
		}
		if (sunCoronaQuad != null) {
			sunCoronaQuad.close();
			sunCoronaQuad = null;
		}
		if (table != null) {
			table.close();
			table = null;
		}
	}

	private static VertexBuffer ensureBox() {
		if (box != null && !box.isInvalid()) {
			return box;
		}
		try (ByteBufferBuilder bytes = new ByteBufferBuilder(36 * DefaultVertexFormat.POSITION.getVertexSize())) {
			BufferBuilder builder = new BufferBuilder(bytes, VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION);
			float s = 50.0F;
			for (int axis = 0; axis < 3; axis++) {
				for (int sign = -1; sign <= 1; sign += 2) {
					Vector3f[] corners = new Vector3f[4];
					for (int c = 0; c < 4; c++) {
						float u = (c == 1 || c == 2) ? s : -s;
						float v = c >= 2 ? s : -s;
						float[] p = new float[3];
						p[axis] = sign * s;
						p[(axis + 1) % 3] = u;
						p[(axis + 2) % 3] = v;
						corners[c] = new Vector3f(p[0], p[1], p[2]);
					}
					for (int index : new int[] {0, 1, 2, 0, 2, 3}) {
						builder.addVertex(corners[index].x, corners[index].y, corners[index].z);
					}
				}
			}
			try (MeshData mesh = builder.buildOrThrow()) {
				VertexBuffer vb = new VertexBuffer(VertexBuffer.Usage.STATIC);
				vb.bind();
				vb.upload(mesh);
				VertexBuffer.unbind();
				box = vb;
				return vb;
			}
		}
	}

	private static VertexBuffer ensureSunCube() {
		if (sunCube != null && !sunCube.isInvalid()) {
			return sunCube;
		}
		try (ByteBufferBuilder bytes = new ByteBufferBuilder(36 * DefaultVertexFormat.POSITION.getVertexSize())) {
			BufferBuilder builder = new BufferBuilder(bytes, VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION);
			for (int axis = 0; axis < 3; axis++) {
				for (int sign = -1; sign <= 1; sign += 2) {
					Vector3f[] corners = new Vector3f[4];
					for (int c = 0; c < 4; c++) {
						float u = (c == 1 || c == 2) ? 1.0F : -1.0F;
						float v = c >= 2 ? 1.0F : -1.0F;
						float[] p = new float[3];
						p[axis] = sign;
						p[(axis + 1) % 3] = u;
						p[(axis + 2) % 3] = v;
						corners[c] = new Vector3f(p[0], p[1], p[2]);
					}
					int[] indices = sign > 0 ? new int[] {0, 1, 2, 0, 2, 3} : new int[] {0, 2, 1, 0, 3, 2};
					for (int index : indices) {
						builder.addVertex(corners[index].x, corners[index].y, corners[index].z);
					}
				}
			}
			try (MeshData mesh = builder.buildOrThrow()) {
				VertexBuffer vb = new VertexBuffer(VertexBuffer.Usage.STATIC);
				vb.bind();
				vb.upload(mesh);
				VertexBuffer.unbind();
				sunCube = vb;
				return vb;
			}
		}
	}

	private static VertexBuffer ensureSunCoronaQuad() {
		if (sunCoronaQuad != null && !sunCoronaQuad.isInvalid()) {
			return sunCoronaQuad;
		}
		try (ByteBufferBuilder bytes = new ByteBufferBuilder(6 * DefaultVertexFormat.POSITION.getVertexSize())) {
			BufferBuilder builder = new BufferBuilder(bytes, VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION);
			builder.addVertex(-1.0F, -1.0F, 0.0F);
			builder.addVertex( 1.0F, -1.0F, 0.0F);
			builder.addVertex( 1.0F,  1.0F, 0.0F);
			builder.addVertex(-1.0F, -1.0F, 0.0F);
			builder.addVertex( 1.0F,  1.0F, 0.0F);
			builder.addVertex(-1.0F,  1.0F, 0.0F);
			try (MeshData mesh = builder.buildOrThrow()) {
				VertexBuffer vb = new VertexBuffer(VertexBuffer.Usage.STATIC);
				vb.bind();
				vb.upload(mesh);
				VertexBuffer.unbind();
				sunCoronaQuad = vb;
				return vb;
			}
		}
	}
}
