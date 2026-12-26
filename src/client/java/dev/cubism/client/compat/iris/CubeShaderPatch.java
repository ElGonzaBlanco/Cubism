package dev.cubism.client.compat.iris;

import dev.cubism.client.SeamClient;
import dev.cubism.client.render.CubeSky;
import dev.cubism.cube.SeamLayout;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;
import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.gl.uniform.UniformHolder;
import net.irisshaders.iris.gl.uniform.UniformUpdateFrequency;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Edits the source of Complementary Unbound r5.9.3 as Iris reads it, so that it lights with the one real sun of the cube,
 * takes the sky up from the rounded surface under the camera, and puts its volumetric clouds on a shell around the cube.
 * Every edit replaces an exact piece of text. If a pack does not hold that text, the edit does nothing, and the pack
 * keeps the tilted sun that every pack gets.
 */
public final class CubeShaderPatch {
	private static final String COMMON = "/lib/util/commonFunctions.glsl";
	private static final String COMMON_ROOT = "/lib/common.glsl";
	private static final String TIME_ANCHOR = "    #if SHADOW_QUALITY == -1\n      float timeAngle = worldTime / 24000.0;";
	private static final String SUN_ANGLE = "float tAmin     = fract(sunAngle - 0.033333333);";
	private static final String AURORA = "/lib/atmospherics/auroraBorealis.glsl";
	private static final String STARS = "/lib/atmospherics/stars.glsl";
	private static final String MAIN_CLOUDS = "/lib/atmospherics/clouds/mainClouds.glsl";
	private static final String UNBOUND_CLOUDS = "/lib/atmospherics/clouds/unboundClouds.glsl";
	private static final String MAIN_FOG = "/lib/atmospherics/fog/mainFog.glsl";
	private static final String NETHER_STORM = "/lib/atmospherics/netherStorm.glsl";
	private static final String MAIN_LIGHTING = "/lib/lighting/mainLighting.glsl";
	/** The programs that draw once for the whole view. They take the rounded up at the camera. */
	private static final String[] CAMERA_UP_PROGRAMS = {
		"composite", "composite1", "composite3", "composite4", "composite5", "deferred1",
		"gbuffers_skybasic", "gbuffers_skytextured", "gbuffers_clouds", "gbuffers_weather", "gbuffers_hand"
	};
	/** The programs that draw the ground and what stands on it. They take the rounded up at each point. */
	private static final String[] POINT_UP_PROGRAMS = {
		"gbuffers_terrain", "gbuffers_water", "gbuffers_block", "gbuffers_entities", "gbuffers_textured", "gbuffers_basic", "voxy_opaque", "voxy_translucent", "dh_terrain", "dh_water"
	};

	/**
	 * Voxy draws the levels of detail of every face with the values of the camera face, from a uniform block that the
	 * program cannot change. These copies stand in for them, so that each point can take the values of its own face, as
	 * {@link IrisFaceUniforms} gives the pack while a folded face of Sodium draws.
	 */
	private static final String VOXY_FACE_VALUES = """
		mat3 cw_viewToFeet = mat3(vxModelViewInv);
		mat4 cw_vxModelView = vxModelView;
		mat4 cw_vxModelViewInv = vxModelViewInv;
		mat4 cw_vxModelViewPrev = vxModelViewPrev;
		mat4 cw_shadowModelView = shadowModelView;
		mat4 cw_shadowModelViewInverse = shadowModelViewInverse;
		vec3 cw_cameraPosition = cameraPosition;
		vec3 cw_previousCameraPosition = previousCameraPosition;
		mat3 cw_faceTurn = mat3(1.0);
		#define vxModelView cw_vxModelView
		#define vxModelViewInv cw_vxModelViewInv
		#define vxModelViewPrev cw_vxModelViewPrev
		#define shadowModelView cw_shadowModelView
		#define shadowModelViewInverse cw_shadowModelViewInverse
		#define cameraPosition cw_cameraPosition
		#define previousCameraPosition cw_previousCameraPosition
		""";

	/**
	 * The face of a point is the one whose up points most along the point from the center of the cube, the same diagonal
	 * split as the storage. The values of that face are the ones of the camera face turned by its motion.
	 */
	private static final String VOXY_FACE_SETUP = """
		void cubismVoxyFace() {
		    if (cubism_active == 0) return;
		    vec3 view = ScreenToView(vec3(gl_FragCoord.xy / vec2(viewWidth, viewHeight), gl_FragCoord.z));
		    vec3 cube = (cubism_cubeFromView * vec4(view, 1.0)).xyz;
		    mat4 motion = mat4(1.0);
		    float best = -1.0e30;
		    #define CW_FACE(m) { float d = dot(cube, mat3(cubism_cubeFromFeet) * m[1].xyz); if (d > best) { best = d; motion = m; } }
		    CW_FACE(cubism_voxyTurn0) CW_FACE(cubism_voxyTurn1) CW_FACE(cubism_voxyTurn2)
		    CW_FACE(cubism_voxyTurn3) CW_FACE(cubism_voxyTurn4) CW_FACE(cubism_voxyTurn5)
		    #undef CW_FACE
		    mat4 turn = mat4(mat3(motion));
		    mat4 back = transpose(turn);
		    vxModelView = vxModelView * turn;
		    vxModelViewInv = back * vxModelViewInv;
		    vxModelViewPrev = vxModelViewPrev * turn;
		    gbufferModelView = vxModelView;
		    gbufferModelViewInverse = vxModelViewInv;
		    gbufferPreviousModelView = vxModelViewPrev;
		    shadowModelView = shadowModelView * turn;
		    shadowModelViewInverse = back * shadowModelViewInverse;
		    cameraPosition = mat3(back) * (cameraPosition - motion[3].xyz);
		    previousCameraPosition = mat3(back) * (previousCameraPosition - motion[3].xyz);
		    cw_faceTurn = mat3(motion);
		    eastVec = normalize(gbufferModelView[0].xyz);
		    northVec = normalize(gbufferModelView[2].xyz);
		}

		""";

	private static final String SUN_DEFINE =
		"    #define GetSunVector() normalize((gbufferModelView * vec4(vec3(-sin(overworldAngle), cos(overworldAngle) * SUN_ROTATION_DATA) * 2000.0, 1.0)).xyz)";
	private static final String UP = "upVec = normalize(gbufferModelView[1].xyz);";

	/**
	 * The cube coordinates of the clouds are about the center of the cube. The altitude of a point is the height it would
	 * have on a face, over a rounded box: the core box, and around it the distance to the core. Over the middle of a face
	 * it is the plain y of the face storage, so the cloud height of the pack stays as it is.
	 */
	private static final String HELPERS = """
		#define CUBISM
		#ifndef VOXY_PATCH
		    uniform int cubism_active;
		    uniform int cubism_interplanetary;
		    uniform int cubism_dhActive;
		    uniform float cubism_coldFog;
		    uniform float cubism_gasGiant;
		    uniform float cubism_dhLimit;
		    uniform vec3 cubism_sunPosition;
		    uniform vec3 cubism_upPosition;
		    uniform mat4 cubism_cubeFromFeet;
		    uniform mat4 cubism_cubeFromView;
		    uniform float cubism_core;
		    uniform float cubism_centerY;
		    uniform mat4 cubism_celestialFrameMat4;
		    #define cubism_celestialFrame mat3(cubism_celestialFrameMat4)
		    uniform mat4 cubism_viewToFeetMat4;
		    #define cubism_viewToFeet mat3(cubism_viewToFeetMat4)
		    uniform vec3 cubism_shadowLight;
		    uniform vec3 cubism_daySkyColor;
		    uniform float cubism_orbit;
		    uniform vec3 cubism_spaceSun;
		    uniform vec3 cubism_spaceCam;
		    uniform vec3 cubism_planetCenter;
		    uniform float cubism_planetRadius;
		    uniform float cubism_spaceRimStrength;
		    uniform float cubism_mcFar;
		    // The columns of the planet mesh, see PlanetView. Voxy binds no textures of the pack.
		    #define CUBISM_PLANET
		    uniform sampler2D cubism_planetTex;
		    // Offscreen 6-face (3x2) reflection atlas of Cubism's real 3D planets, asteroid belt, and 3D Sun.
		    uniform sampler2D cubism_skyReflTex;
		    // From the storage frame of the face that draws into the one of the camera face. It is the identity except while a
		    // folded face draws.
		    uniform mat4 cubism_faceTurnMat4;
		    #define cubism_faceTurn mat3(cubism_faceTurnMat4)
		    #define cubismTurn(v) (cubism_faceTurn * (v))
		    #define cubismFolded() (cubism_faceTurn != mat3(1.0))
		    // From the frame of the camera face back into the one of the face it left, on the frame of a crossing. Else the identity.
		    uniform mat4 cubism_crossTurnMat4;
		    #define cubism_crossTurn mat3(cubism_crossTurnMat4)
		    // The normals that the programs of the ground store for the passes after them are read back with the view matrix of the
		    // camera face. A folded face draws with the matrix of its own face, so it stores them in the frame of the camera face.
		    #define cubism_normalOut(n) ((cubism_active != 0 ? cubism_viewToFeet : mat3(gbufferModelViewInverse)) * (n))
		#else
		    // Voxy takes the other uniforms from the list that CubeShaderPatch adds to voxy.json. That list holds no 3 by 3
		    // matrices. The program sets the values of the face of each point, see VOXY_FACE_VALUES.
		    #define cubismTurn(v) (cw_faceTurn * (v))
		    #define cubismFolded() (cw_faceTurn != mat3(1.0))
		    #define cubism_normalOut(n) (cw_viewToFeet * (n))
		    #define cubism_celestialFrame mat3(gbufferModelViewInverse)
		#endif
		    // The sky color of Iris follows the time at the camera. The light that the sky gives a point follows the time of the
		    // point, as vanilla dims the sky color of the full day: by the height of the sun.
		    #define cubismSkyColor() (cubism_interplanetary != 0 ? vec3(0.20, 0.24, 0.34) : (cubism_active != 0 ? cubism_daySkyColor * clamp(sin(cubismSunAngle() * 6.28318531) * 2.0 + 0.5, 0.0, 1.0) : skyColor))
		    float cubismSpacePlanetShadow(vec3 worldPos, vec3 sunDir, float distToSun) {
		        vec3 oc = worldPos - cubism_planetCenter;
		        float r = max(cubism_planetRadius * 1.12, 1.0);
		        float b = dot(oc, sunDir);
		        if (b >= 0.0) return 1.0;
		        float c = dot(oc, oc) - r * r;
		        float disc = b * b - c;
		        if (disc <= 0.0) return 1.0;
		        float sq = sqrt(disc);
		        float enterT = -b - sq;
		        float exitT = -b + sq;
		        if (exitT <= 0.0 || enterT > distToSun) return 1.0;
		        float penumbra = 1.0 - smoothstep(0.0, 32.0, exitT - max(enterT, 0.0));
		        return mix(0.08, 1.0, penumbra);
		    }
		    // 0 on the ground, 1 well above the air. In orbit the air no longer lies between the camera and what it sees.
		    #define cubismSpace() (cubism_active != 0 ? cubism_orbit : 0.0)
		    #define CUBISM_UP_VEC (cubism_active != 0 ? normalize(cubism_upPosition) : normalize(gbufferModelView[1].xyz))
		    float cubismAlt(vec3 p) {
		        if (cubism_active == 0) return p.y;
		        return cubism_centerY + cubism_core + length(max(abs(p) - cubism_core, 0.0));
		    }
		    vec3 cubismNormal(vec3 p) {
		        vec3 e = sign(p) * max(abs(p) - cubism_core, 0.0);
		        return dot(e, e) > 0.0 ? normalize(e) : normalize(p);
		    }
		    vec3 cubismToFeet(vec3 d) {
		        return cubism_active != 0 ? transpose(mat3(cubism_cubeFromFeet)) * d : d;
		    }
		    // The height of a point relative to the camera. It goes through view space, which every face shares, so it
		    // holds in programs that draw a folded face with the matrices of that face.
		    float cubismFeetAlt(vec3 playerPos) {
		        if (cubism_active == 0) return playerPos.y + cameraPosition.y;
		        return cubismAlt((cubism_cubeFromView * vec4(mat3(gbufferModelView) * playerPos, 1.0)).xyz);
		    }
		    float cubismCameraAlt() {
		        return cubism_active != 0 ? cubismAlt(cubism_cubeFromFeet[3].xyz) : cameraPosition.y;
		    }
		    // The distance that the border fog grows with. The pack takes a box upright in the frame it draws in, which is the
		    // frame of the face in the programs of the ground and the frame of the camera face in the deferred pass. The two
		    // did not agree on a folded face, and the fog over the far ground jumped at a crossing. The straight distance is
		    // the same in every frame, and it reaches the render distance before the chunks of any face end.
		    float cubismBorderDist(vec3 playerPos) {
		        return cubism_active != 0 ? length(playerPos) : max(length(playerPos.xz), abs(playerPos.y));
		    }
		    // The rounded up at a point of view space.
		    vec3 cubismUpAtView(vec3 viewPos) {
		        vec3 p = (cubism_cubeFromView * vec4(viewPos, 1.0)).xyz;
		        return normalize(transpose(mat3(cubism_cubeFromView)) * cubismNormal(p));
		    }
		    // 0 where a ray of view space from the camera meets the sea surface of the planet, else 1. It steps by the height
		    // over the sea, which is the distance to that rounded surface, so it never steps through it.
		    float cubismPlanetMiss(vec3 viewDir) {
		        if (cubism_active == 0) return 1.0;
		        vec3 cam = cubism_cubeFromFeet[3].xyz;
		        vec3 dir = normalize(mat3(cubism_cubeFromView) * viewDir);
		        float t = 0.0;
		        for (int j = 0; j < 48; j++) {
		            float gap = cubismAlt(cam + t * dir) - 62.0;
		            if (gap < 1.0) return 0.0;
		            t += gap;
		        }
		        return 1.0;
		    }
		#ifdef CUBISM_PLANET
		    // Two bytes of a texel of the planet texture, the low one in red.
		    float cubismPlanetShort(ivec2 at) {
		        vec4 t = texelFetch(cubism_planetTex, at, 0);
		        return floor(t.r * 255.0 + 0.5) + floor(t.g * 255.0 + 0.5) * 256.0 - 1024.0;
		    }
		    // Where a point of the cube frame is over the planet mesh: xy the place on its face in cells, z the height over the
		    // rounded surface of the mesh, w the face. The mesh is rounded by the edge rounding of the world, not by the 32
		    // blocks of cubismAlt, and over an edge the place follows the normal of that rounding, as the mesh does.
		    vec4 cubismPlanetPlace(vec3 p) {
		        float rounding = cubismPlanetShort(ivec2(0, 64));
		        if (rounding < 1.0) return vec4(0.0, 0.0, 1.0e6, -1.0);
		        float radius = cubism_core + 32.0;
		        float core = radius - rounding;
		        vec3 q = clamp(p, -core, core);
		        vec3 e = p - q;
		        vec3 a = abs(e);
		        float m = max(a.x, max(a.y, a.z));
		        if (m < 0.001) return vec4(0.0, 0.0, -1.0e6, 0.0);
		        vec2 uv;
		        float face;
		        if (a.x == m) { face = e.x < 0.0 ? 1.0 : 0.0; uv = q.yz + e.yz * rounding / m; }
		        else if (a.y == m) { face = e.y < 0.0 ? 3.0 : 2.0; uv = q.xz + e.xz * rounding / m; }
		        else { face = e.z < 0.0 ? 5.0 : 4.0; uv = q.xy + e.xy * rounding / m; }
		        return vec4((uv / radius + 1.0) * 32.0, length(e) - rounding, face);
		    }
		    // How far a ray of the cube frame goes before it meets a column of the planet mesh, at most maxT. The mesh writes no
		    // depth. Over the highest column the ray steps by its height over that, and among the columns by half a cell.
		    float cubismPlanetHit(vec3 origin, vec3 dir, float maxT) {
		        float highest = cubismPlanetShort(ivec2(1, 64));
		        float halfCell = (cubism_core + 32.0) / 64.0;
		        float t = 0.0;
		        for (int j = 0; j < 96; j++) {
		            vec3 p = origin + t * dir;
		            vec4 place = cubismPlanetPlace(p);
		            // No texture yet.
		            if (place.w < 0.0) return maxT;
		            ivec2 cell = clamp(ivec2(floor(place.xy)), ivec2(0), ivec2(63));
		            if (place.z < cubismPlanetShort(ivec2(int(place.w) * 64 + cell.x, cell.y))) return t;
		            // The planet is convex, so a ray over every column that goes away from it never comes back.
		            if (place.z > highest && dot(dir, cubismNormal(p)) >= 0.0) return maxT;
		            t += max(place.z - highest, halfCell);
		            if (t > maxT) return maxT;
		        }
		        return maxT;
		    }
		    // 1 over a cold biome, 0 elsewhere, blended between the centers of the cells.
		    float cubismPlanetCold(vec3 p) {
		        vec4 place = cubismPlanetPlace(p);
		        if (place.w < 0.0) return 0.0;
		        vec2 c = clamp(place.xy - 0.5, vec2(0.0), vec2(63.0));
		        ivec2 i = ivec2(min(floor(c), vec2(62.0)));
		        vec2 f = c - vec2(i);
		        int x = int(place.w) * 64 + i.x;
		        float c00 = texelFetch(cubism_planetTex, ivec2(x, i.y), 0).b;
		        float c10 = texelFetch(cubism_planetTex, ivec2(x + 1, i.y), 0).b;
		        float c01 = texelFetch(cubism_planetTex, ivec2(x, i.y + 1), 0).b;
		        float c11 = texelFetch(cubism_planetTex, ivec2(x + 1, i.y + 1), 0).b;
		        return mix(mix(c00, c10, f.x), mix(c01, c11, f.x), f.y);
		    }
		#endif
		    // The blocks of a face all face its flat up, while the time of day turns with the rounded up over an edge. Seen
		    // from the light, the top of a block next to an edge then took the full light of its own face, and the one across
		    // the edge none, a hard line. The light is turned by the tilt of the rounded up from the flat one, so the direct
		    // light turns over the same width as the time does, and both faces get the same light at the diagonal.
		    vec3 cubismBendLight(vec3 lightView, vec3 viewPos) {
		        if (cubism_active == 0 || cubism_interplanetary != 0) return lightView;
		        vec3 p = (cubism_cubeFromView * vec4(viewPos, 1.0)).xyz;
		        vec3 a = abs(p);
		        vec3 flatUp = a.y >= a.x && a.y >= a.z ? vec3(0.0, sign(p.y), 0.0) : a.x >= a.z ? vec3(sign(p.x), 0.0, 0.0) : vec3(0.0, 0.0, sign(p.z));
		        vec3 n = cubismNormal(p);
		        vec3 axis = cross(n, flatUp);
		        float s = length(axis);
		        if (s < 0.0001) return lightView;
		        axis /= s;
		        float c = dot(n, flatUp);
		        mat3 toCube = mat3(cubism_cubeFromView);
		        vec3 l = toCube * lightView;
		        l = l * c + cross(axis, l) * s + axis * dot(axis, l) * (1.0 - c);
		        return transpose(toCube) * l;
		    }
		    // The programs that draw the ground take the up, and so the time of day, of each point they draw. Two faces
		    // then meet at an edge with the same light, and the light turns smoothly around it.
		    #if defined CUBISM_POINT_UP && defined FRAGMENT_SHADER
		        vec3 cubismPointUp() {
		            if (cubism_active == 0) return normalize(gbufferModelView[1].xyz);
		            vec4 clip = vec4(vec3(gl_FragCoord.xy / vec2(viewWidth, viewHeight), gl_FragCoord.z) * 2.0 - 1.0, 1.0);
		            #ifdef CUBISM_DH
		                vec4 view = dhProjectionInverse * clip;
		            #else
		                vec4 view = gbufferProjectionInverse * clip;
		            #endif
		            return cubismUpAtView(view.xyz / view.w);
		        }
		    #elif defined CUBISM_POINT_UP && defined VERTEX_SHADER
		        vec3 cubismPointUp() {
		            if (cubism_active == 0) return normalize(gbufferModelView[1].xyz);
		            return cubismUpAtView((gl_ModelViewMatrix * gl_Vertex).xyz);
		        }
		    #endif
		    // The time of day where the sky is seen from: the rounded up at the camera for the programs that draw the whole
		    // view, the up at each point for the programs that draw the ground, and the up of the face for the rest. It follows the height of the sun over that
		    // up, scaled so that the sun at its highest over the middle of a face is noon. The angle around the axis of the
		    // sun is not used for it: at the two corners on the axis the sun circles the horizon, and that angle has no
		    // stable value there. Morning or afternoon comes from the side the sun is on. Same in CubeShaderPatch.java.
		    float cubismSunAngle() {
		        if (cubism_active == 0) return sunAngle;
		        if (cubism_interplanetary != 0) return 0.25;
		        #if defined CUBISM_CAMERA_UP
		            vec3 upView = cubism_upPosition;
		        #elif defined CUBISM_POINT_UP && (defined FRAGMENT_SHADER || defined VERTEX_SHADER)
		            vec3 upView = cubismPointUp();
		        #else
		            vec3 upView = gbufferModelView[1].xyz;
		        #endif
		        vec3 n = normalize(mat3(cubism_cubeFromView) * upView);
		        vec3 s = normalize(mat3(cubism_cubeFromView) * cubism_sunPosition);
		        float local = acos(clamp(dot(s, n) / 0.81649658, -1.0, 1.0));
		        if (dot(s, cross(vec3(0.57735027), n)) < 0.0) local = -local;
		        float d = fract(local / 6.28318531);
		        float timeOfDay = (2.0 * d + 0.5 - cos(d * 3.14159265) * 0.5) / 3.0;
		        return fract(timeOfDay + 0.25);
		    }
		""";

	/**
	 * The aurora of the cube hangs over the rounded surface like the clouds, between two heights. A point of it shows only
	 * where it is night under it. The aurora condition of the pack picks where: a snowy biome is a cold cell of the planet
	 * texture under the point, and the full moon is the phase of the one moon of the world (see CubeTime). The pattern of
	 * the pack lies on the three axis planes, blended by the normal so that it bends over an edge. Over the middle of a
	 * face only one plane counts.
	 */
	private static final String CUBE_AURORA = """

		#ifdef CUBISM
		#define CUBISM_CUBE_AURORA
		const float cubismAuroraLow = 320.0;
		const float cubismAuroraDepth = 240.0;

		float cubismAuroraNoise(vec2 planePos, float auroraAnimate) {
		    #if AURORA_STYLE == 1
		        planePos = floor(planePos) * 0.0007;
		        float noise = texture2DLod(noisetex, planePos, 0.0).b;
		        noise = pow2(pow2(pow2(pow2(1.0 - 2.0 * abs(noise - 0.5)))));
		        noise *= pow1_5(texture2DLod(noisetex, planePos * 100.0 + auroraAnimate, 0.0).b);
		    #else
		        planePos *= 0.0007;
		        float noise = texture2DLod(noisetex, planePos, 0.0).r;
		        noise = pow2(pow2(pow2(pow2(1.0 - 2.0 * abs(noise - 0.5)))));
		        noise *= texture2DLod(noisetex, planePos * 3.0 + auroraAnimate, 0.0).b;
		        noise *= texture2DLod(noisetex, planePos * 5.0 - auroraAnimate, 0.0).b;
		    #endif
		    return noise;
		}



		// The distance along the ray from t on to where it comes into the band of the aurora, from below or from above, or -1.
		// It steps by the gap to the band. A ray that goes under the sea has met the planet.
		float cubismAuroraEntry(vec3 cam, vec3 dir, float t, float maxT) {
		    float top = cubismAuroraLow + cubismAuroraDepth;
		    for (int j = 0; j < 64; j++) {
		        float alt = cubismAlt(cam + t * dir);
		        float gap = max(cubismAuroraLow - alt, alt - top);
		        if (gap < 1.0) return t;
		        if (alt < 62.0) return -1.0;
		        t += max(gap, max(2.0, t * 0.01));
		        if (t > min(maxT, 100000.0)) return -1.0;
		    }
		    return -1.0;
		}

		// The ray ends at maxT, where it meets the ground.
		vec3 GetAuroraBorealisCube(vec3 viewPos, float VdotU, float dither, float maxT) {
		    // The rain is at the camera, and from orbit the camera sees past it.
		    float vis = 1.0 - rainFactor * (1.0 - cubismSpace());
		    #if AURORA_CONDITION == 1 || AURORA_CONDITION == 3
		        vis -= float(moonPhase);
		    #endif
		    // 1 where the aurora shows over any ground, 0 where it shows over cold ground only.
		    #if AURORA_CONDITION == 2 || AURORA_CONDITION == 3
		        float everywhere = 0.0;
		    #elif AURORA_CONDITION == 4
		        float everywhere = moonPhase == 0 ? 1.0 : 0.0;
		    #else
		        float everywhere = 1.0;
		    #endif
		    vis = max0(vis);
		    if (vis <= 0.0 || maxBlindnessDarkness >= 1.0) return vec3(0.0);

		    vec3 dir = normalize(mat3(cubism_cubeFromView) * viewPos);
		    vec3 cam = cubism_cubeFromFeet[3].xyz;
		    vec3 sunDir = normalize(mat3(cubism_cubeFromView) * cubism_sunPosition);
		    float top = cubismAuroraLow + cubismAuroraDepth;
		    // The planet mesh writes no depth, so over it the ground distance is the sky. The aurora ends at the mesh.
		    #ifdef CUBISM_PLANET
		        if (cubismSpace() > 0.0) maxT = min(maxT, cubismPlanetHit(cam, dir, maxT));
		    #endif
		    if (cubism_interplanetary != 0) return vec3(0.0);

		    float t = cubismAuroraEntry(cam, dir, 0.0, maxT);
		    if (t < 0.0) return vec3(0.0);

		    #ifdef DEFERRED1
		        int sampleCount = 25;
		    #else
		        int sampleCount = 10;
		    #endif
		    float layer = cubismAuroraDepth / float(sampleCount);

		    float auroraAnimate = frameTimeCounter * 0.001;
		    vec2 wind = vec2(syncedTime * 0.04, 0.0);
		    vec3 aurora = vec3(0.0);
		    float path = 0.0;
		    t += layer * dither;
		    for (int i = 0; i < sampleCount * 3; i++) {
		        if (t > maxT) break;
		        vec3 p = cam + t * dir;
		        float alt = cubismAlt(p);
		        // The height along a ray falls and then rises, so a ray out of the top never comes back. A ray out of the bottom
		        // can come back into the band past an edge, over the next face, unless it meets the planet first.
		        if (alt > top + 1.0) break;
		        if (alt < cubismAuroraLow - 1.0) {
		            t = cubismAuroraEntry(cam, dir, t, maxT);
		            if (t < 0.0) break;
		            t += layer * dither;
		            continue;
		        }
		        vec3 n = cubismNormal(p);
		        // About one sample for each layer that a ray straight up crosses. A slanted ray takes longer steps, which
		        // weigh more, as it sees more of the aurora.
		        float stepLen = layer / max(abs(dot(dir, n)), 0.2);
		        float weight = stepLen / cubismAuroraDepth;
		        t += stepLen;
		        path += weight;

		        float where = 1.0 - clamp01((dot(sunDir, n) + 0.0625) / 0.125);
		        if (where > 0.0 && everywhere < 1.0) {
		            #ifdef CUBISM_PLANET
		                where *= cubismPlanetCold(p);
		            #else
		                where *= inSnowy;
		            #endif
		        }
		        if (where > 0.0) {
		            vec3 w = pow2(pow2(n));
		            w /= w.x + w.y + w.z;
		            vec3 q = p * 0.037;
		            float noise = 0.0;
		            if (w.x > 0.01) noise += w.x * cubismAuroraNoise(q.zy + wind, auroraAnimate);
		            if (w.y > 0.01) noise += w.y * cubismAuroraNoise(q.xz + wind, auroraAnimate);
		            if (w.z > 0.01) noise += w.z * cubismAuroraNoise(q.xy + wind, auroraAnimate);

		            float current = clamp01((alt - cubismAuroraLow) / cubismAuroraDepth);
		            float currentM = 1.0 - current;
		            // The pack puts more of its samples near the bottom of the aurora, which weighs it there.
		            float density = min(0.5 / sqrt(max(current, 0.01)), 3.0);
		            aurora += where * weight * density * noise * currentM * mix(vec3(7.0, 2.2, 12.0), vec3(6.0, 16.0, 12.0), pow2(pow2(currentM)));
		        }
		        if (path > 3.0) break;
		    }

		    // The pack dims its flat aurora overhead, where the band is thin to the eye. Here the length of the ray in the band
		    // does that, and this scale brings the band seen edge on to the brightness of the pack at the horizon.
		    #if AURORA_STYLE == 1
		        aurora *= 1.3 * 0.35;
		    #else
		        aurora *= 1.8 * 0.35;
		    #endif
		    #ifdef ATM_COLOR_MULTS
		        aurora *= sqrtAtmColorMult;
		    #endif
		    return aurora * vis * (1.0 - maxBlindnessDarkness);
		}
		#endif

		vec3 GetAuroraBorealis(vec3 viewPos, float VdotU, float dither) {
		    #ifdef CUBISM
		        if (cubism_active != 0) return GetAuroraBorealisCube(viewPos, VdotU, dither, 1.0e9);
		    #endif
		    return GetAuroraBorealisFlat(viewPos, VdotU, dither);
		}
		""";

	/**
	 * Put on its own lines before an edit to the voxel volumes, so that it still compiles in a pack that did not take the
	 * helpers. It goes at the edit and not at the top of the file, which comes before the helpers in some programs.
	 */
	private static final String VOXEL_FALLBACK = "\n#ifndef cubismTurn\n#define cubismTurn(v) (v)\n#define cubismFolded() false\n#endif\n";

	private static boolean pending;
	private static boolean active;

	private CubeShaderPatch() {}

	/** True when the shader pack in use took the patch, so it lights with the real sun. */
	public static boolean active() {
		return active && packInUse();
	}

	public static boolean packInUse() {
		return IrisApi.getInstance().isShaderPackInUse();
	}

	/** Called when Iris starts reading a pack so a failed prior load cannot leak {@code pending}. */
	public static void beginPack() {
		pending = false;
	}

	/** Called when Iris has read all the files of a pack. */
	public static void finishPack() {
		active = pending;
		pending = false;
		IrisFaceUniforms.clearCache();
	}

	public static String patch(Path path, String source) {
		String name = path.toString().replace('\\', '/');
		// The pack is written with Windows line ends, and the edits match on whole lines.
		source = source.replace("\r\n", "\n");
		if (name.endsWith(COMMON)) {
			if (!source.contains(SUN_DEFINE)) {
				return source;
			}
			pending = true;
			String sun = "    #ifdef CUBISM\n"
				+ "        #define GetSunVector() (cubism_active != 0 ? normalize(cubism_sunPosition) : "
				+ SUN_DEFINE.substring(SUN_DEFINE.indexOf("normalize(")) + ")\n"
				+ "    #else\n" + SUN_DEFINE + "\n    #endif";
			return source.replace(SUN_DEFINE, sun);
		}
		if (name.endsWith(COMMON_ROOT)) {
			// The helpers go after the uniforms of the pack and before the time of day, which they replace.
			// Without a shadow map the pack takes the time of the world. On the cube it takes the local sun as with one.
			return source.replace(TIME_ANCHOR, HELPERS + TIME_ANCHOR.replace("#if SHADOW_QUALITY == -1", "#if SHADOW_QUALITY == -1 && !defined CUBISM"))
				.replace(SUN_ANGLE, "float tAmin     = fract(cubismSunAngle() - 0.033333333);");
		}
		if (name.endsWith(AURORA)) {
			String header = "vec3 GetAuroraBorealis(vec3 viewPos, float VdotU, float dither) {";
			if (!source.contains(header)) {
				return source;
			}
			return source.replace(header, "vec3 GetAuroraBorealisFlat(vec3 viewPos, float VdotU, float dither) {") + CUBE_AURORA;
		}
		if (name.endsWith("/lib/colors/skyColors.glsl")) {
			// On a cube face at local sunrise/sunset, Iris's global vanilla skyColor can drop to 0 while sunFactor > 0,
			// turning Complementary's sunsetUpSkyColor / sunsetMiddleSkyColor pitch black. Use the face-local cubismSkyColor().
			source = source
				.replace("        vec3 skyColorSqrt = sqrt(skyColor);",
					"""
					        #ifdef CUBISM
					            vec3 cubismSkyC = cubismSkyColor();
					        #else
					            vec3 cubismSkyC = skyColor;
					        #endif
					        vec3 skyColorSqrt = sqrt(cubismSkyC);""")
				.replace("max(skyColor, sunFactor", "max(cubismSkyC, sunFactor")
				.replace(", skyColor, invRainStrength2", ", cubismSkyC, invRainStrength2")
				.replace("+ skyColor;", "+ cubismSkyC;");
		}
		if (name.endsWith("/lib/atmospherics/sky.glsl")) {
			// Suppress nighttime moon glare (no planet has a moon) while keeping daytime sun glare.
			source = source.replace(
				"            if (0.0 < VdotSML) {\n",
				"""
				            #ifdef CUBISM
				                if (0.0 < VdotSML && (cubism_active == 0 || sunVisibility > 0.5)) {
				            #else
				                if (0.0 < VdotSML) {
				            #endif
				"""
			).replace(
				"        finalSky *= 1.0 + mix(nightFactor, 0.5 + 0.7 * noonFactor, VdotS * 0.5 + 0.5) * pow2(pow2(pow2(VdotS)));\n",
				"""
				        #ifdef CUBISM
				            float cubismGlareDot = cubism_active != 0 ? max(VdotS, 0.0) : VdotS;
				            finalSky *= 1.0 + mix(cubism_active != 0 ? 0.0 : nightFactor, 0.5 + 0.7 * noonFactor, cubismGlareDot * 0.5 + 0.5) * pow2(pow2(pow2(cubismGlareDot)));
				        #else
				            finalSky *= 1.0 + mix(nightFactor, 0.5 + 0.7 * noonFactor, VdotS * 0.5 + 0.5) * pow2(pow2(pow2(VdotS)));
				        #endif
				"""
			);
			// Above the air the sky is black. The fog toward the sky and the sky in reflections take this color too.
			source = source.replace("        return finalSky;\n",
				"""
				        #ifdef CUBISM
				            if (cubism_gasGiant > 0.5) {
				                float cubismSkyLuma = max(dot(finalSky, vec3(0.299, 0.587, 0.114)), 0.25);
				                finalSky = mix(finalSky, vec3(0.76, 0.42, 0.16) * cubismSkyLuma * 1.35, 0.78);
				            }
				        #endif
				        finalSky *= 1.0 - cubismSpace();
				        return finalSky;
				""");
		}
		if (name.endsWith("/lib/atmospherics/nightNebula.glsl")) {
			source = source.replace("float nebulaFactor = pow2(max0(VdotU) * min1(nightFactor * 2.0))",
				"float nebulaFactor = mix(pow2(max0(VdotU) * min1(nightFactor * 2.0)), cubismSpace() > 0.0 ? cubismPlanetMiss(viewPos) : 1.0, smoothstep(0.25, 0.85, cubismSpace()))")
				.replace("    return max(nebulaTexture.rgb * nebulaTexture.a, vec3(0.0));",
					"""
					    vec3 cubismNebula = max(nebulaTexture.rgb * nebulaTexture.a, vec3(0.0));
					    #if defined CUBISM && !defined VOXY_PATCH
					        float cubismSpaceSky = cubism_interplanetary != 0 ? 1.0 : smoothstep(0.65, 1.0, cubismSpace());
					        if (cubismSpaceSky > 0.001) {
					            cubismNebula = pow(cubismNebula, vec3(mix(1.0, 0.90, cubismSpaceSky))) * mix(1.0, 1.50, cubismSpaceSky);
					        }
					    #endif
					    return cubismNebula;""");
		}
		if (name.endsWith(STARS)) {
			// In orbit the stars show by day and below the horizon of the ground under the camera. The planet hides them.
			source = source.replace("    if (VdotU < 0.0) return vec3(0.0);\n", "    if (VdotU < 0.0 && cubismSpace() == 0.0) return vec3(0.0);\n")
				.replace("    star *= min1(VdotU * 3.0) * max0(", "    star *= mix(min1(max0(VdotU) * 3.0), 1.0, smoothstep(0.25, 0.85, cubismSpace())) * max0(")
				.replace("    star *= invRainFactor * pow2(pow2(invNoonFactor2)) * (1.0 - 0.5 * sunVisibility);\n",
					"    star *= mix(invRainFactor * pow2(pow2(invNoonFactor2)) * (1.0 - 0.5 * sunVisibility), 1.0, smoothstep(0.25, 0.85, cubismSpace()));\n")
				.replace("    return 40.0 * star * vec3(0.38, 0.4, 0.5);",
					"""
					    vec3 cubismStarCol = vec3(0.38, 0.4, 0.5);
					    #if defined CUBISM && !defined VOXY_PATCH
					        float cubismSpaceSky = cubism_interplanetary != 0 ? 1.0 : smoothstep(0.65, 1.0, cubismSpace());
					        if (cubismSpaceSky > 0.001) {
					            float cubismTemp = GetStarNoise(starCoord.xy + 0.57);
					            vec3 cubismTint = cubismTemp < 0.35
					                ? mix(vec3(0.58, 0.48, 0.32), vec3(0.46, 0.47, 0.52), cubismTemp / 0.35)
					                : mix(vec3(0.46, 0.47, 0.52), vec3(0.34, 0.44, 0.62), (cubismTemp - 0.35) / 0.65);
					            cubismStarCol = mix(cubismStarCol, cubismTint * 1.65, cubismSpaceSky);
					        }
					    #endif
					    return 40.0 * star * cubismStarCol;""");
			// The stars keep their place on the sky, which turns with the sun. Its pole is the axis of the sun, and the
			// half of the sky past the equator shows the mirror of the other half, as the projection needs y above 0.
			return source.replace(
				"    vec3 wpos = normalize((gbufferModelViewInverse * vec4(viewPos * 1000.0, 1.0)).xyz);\n",
				"""
				    vec3 wpos = normalize((gbufferModelViewInverse * vec4(viewPos * 1000.0, 1.0)).xyz);
				    if (cubism_active != 0) {
				        wpos = normalize(cubism_celestialFrame * viewPos);
				        wpos.y = abs(wpos.y);
				    }
				""");
		}
		if (name.endsWith("/lib/voxelization/lightVoxelization.glsl")) {
			// The light volume of colored lighting, and the block volume of the reflections, are laid out in the frame of the
			// camera face. A folded face draws, and writes its blocks in the shadow pass, in its own frame, so its positions
			// are turned into the one of the camera face. The volumes stay one grid, since the turn takes blocks to blocks.
			return source.replace("return scenePos + cameraPositionBestFract", VOXEL_FALLBACK + "return cubismTurn(scenePos) + cameraPositionBestFract");
		}
		if (name.endsWith("/program/shadowcomp.glsl")) {
			// The flood fill of colored lighting spreads the light of the last frame. At a crossing that volume is laid out in the
			// frame of the old face, so its cells are found with the turn back, about the center of each cell. Without it the
			// light builds up from nothing over the next frames.
			return source.replace("\tivec3 previousPos = pos - ivec3(posOffset);\n", """
					\tivec3 previousPos = pos - ivec3(posOffset);
					#ifdef CUBISM
					\tpreviousPos = ivec3(floor(cubism_crossTurn * (vec3(previousPos - voxelVolumeSize / 2) + 0.5))) + voxelVolumeSize / 2;
					#endif
					""");
		}
		if (name.endsWith("/lib/voxelization/reflectionVoxelization.glsl")) {
			return source.replace("return playerPos + cameraPositionBestFract", VOXEL_FALLBACK + "return cubismTurn(playerPos) + cameraPositionBestFract")
				.replace("return previousPlayerPos + previousCameraPositionBestFract", VOXEL_FALLBACK + "return cubismTurn(previousPlayerPos) + previousCameraPositionBestFract");
		}
		if (name.endsWith("/lib/voxelization/puddleVoxelization.glsl")) {
			// The puddle map is a map of columns, and a folded face stands on its side in it. Its puddles skip the map.
			return source.replace("return scenePos + fract(cameraPosition)", VOXEL_FALLBACK + "if (cubismFolded()) return vec3(-1.0);\n\treturn scenePos + fract(cameraPosition)");
		}
		if (name.endsWith("/program/shadow.glsl")) {
			// The faces of the blocks for the reflections are stored by their normal in the frame of the camera face. The
			// normal matrix of Iris lacks the fold of a folded face, which the matrix of the draw has.
			source = source.replace("vec3 normal = mat3(shadowModelViewInverse) * gl_NormalMatrix * gl_Normal;\n                UpdateSceneVoxelMap",
				VOXEL_FALLBACK + "vec3 normal = cubismTurn(mat3(shadowModelViewInverse) * mat3(gl_ModelViewMatrix) * gl_Normal);\n                UpdateSceneVoxelMap")
				.replace(
					"                if (mat == 32000) { // Water\n",
					"""
					                if (mat == 32000) { // Water
					                    #ifdef CUBISM
					                        if (cubism_gasGiant > 0.5) discard;
					                    #endif
					"""
				);
		}
		if (name.endsWith("/lib/colors/lightAndAmbientColors.glsl")) {
			// The light of the sky on the ground. Seen from a face at night, the ground of a face in day would get the dark
			// sky of the camera, and all of it out of the sun would be black.
			source = source.replace("vec3 noonClearAmbientColor = pow(skyColor, vec3(0.75)) * 0.85;",
				"\n#ifndef cubismSkyColor\n#define cubismSkyColor() skyColor\n#endif\n        vec3 noonClearAmbientColor = pow(cubismSkyColor(), vec3(0.75)) * 0.85;");
		}
		if (name.endsWith(MAIN_LIGHTING)) {
			source = source.replace("voxelPos = voxelPos + worldGeoNormal * 0.55;", VOXEL_FALLBACK + "voxelPos = voxelPos + cubismTurn(worldGeoNormal) * 0.55;");
			// There is one shadow map, cast from the sun or the moon after the time at the camera. A point lit by the
			// other one would read the shadows of the wrong side, so it takes the light of the pack past the shadow
			// distance. At the line where the light turns over, the shadows are faded out in any case.
			source = source.replace("    float NdotL = dot(normalM, lightVec);\n", """
				#ifdef CUBISM
				    vec3 cubismLightBent = cubismBendLight(lightVec, viewPos);
				#else
				    vec3 cubismLightBent = lightVec;
				#endif
				    float NdotL = dot(normalM, cubismLightBent);
				""").replace("float geoNdotL = dot(geoNormal, lightVec);", "float geoNdotL = dot(geoNormal, cubismLightBent);")
				.replace("        if (shadowMult.r > 0.00001) {\n", """
				        #ifdef CUBISM
				            if (cubism_interplanetary != 0) {
				                vec3 cubismWorldPos = playerPos + cubism_spaceCam;
				                float cubismSunDist = length(cubismWorldPos);
				                vec3 cubismSunWorld = cubismSunDist > 1.0 ? -cubismWorldPos / cubismSunDist : normalize(cubism_spaceSun);
				                shadowMult *= cubismSpacePlanetShadow(cubismWorldPos, cubismSunWorld, cubismSunDist);
				            }
				        #endif
				        if (shadowMult.r > 0.00001) {
				""");
			return source.replace(
				"    vec3 sceneLighting = lightColorM * shadowLightMult + ambientColorM * ambientMult;",
				"""
				    #if defined CUBISM && !defined VOXY_PATCH
				        float cubismSpaceWeight = cubism_interplanetary != 0 ? 1.0 : smoothstep(0.75, 1.0, cubismSpace());
				        float cubismPlanetLit = 1.0;
				        vec3 cubismSpaceLightVec = lightVec;
				        if (cubismSpaceWeight > 0.001) {
				            if (cubism_interplanetary != 0) {
				                vec3 cubismWorldPos = playerPos + cubism_spaceCam;
				                float cubismSunDist = length(cubismWorldPos);
				                vec3 cubismSunWorld = cubismSunDist > 1.0 ? -cubismWorldPos / cubismSunDist : normalize(cubism_spaceSun);
				                cubismPlanetLit = cubismSpacePlanetShadow(cubismWorldPos, cubismSunWorld, cubismSunDist);
				                cubismSpaceLightVec = normalize(mat3(gbufferModelView) * cubismSunWorld);
				            }
				            directionShade = mix(directionShade, 0.90 + 0.10 * directionShade, cubismSpaceWeight);
				            float cubismDirect = max(dot(normalM, cubismSpaceLightVec), 0.0);
				            shadowLightMult = mix(shadowLightMult, vec3((0.03 + 0.97 * cubismDirect) * cubismPlanetLit * skyLightShadowMult), cubismSpaceWeight);
				            lightColorM = mix(lightColorM, lightColorM * vec3(1.38, 1.26, 1.08), cubismSpaceWeight);
				            ambientColorM = mix(ambientColorM, vec3(0.11, 0.14, 0.21), cubismSpaceWeight);
				            ambientMult = mix(ambientMult, max(ambientMult, 0.88 * skyLightShadowMult), cubismSpaceWeight);
				        }
				    #endif
				    vec3 sceneLighting = lightColorM * shadowLightMult + ambientColorM * ambientMult;
				    #if defined CUBISM && !defined VOXY_PATCH
				        if (cubismSpaceWeight > 0.001 && cubism_spaceRimStrength > 0.001) {
				            float cubismRimFresnel = pow(1.0 - clamp(dot(normalM, -nViewPos), 0.0, 1.0), 3.2);
				            float cubismSunFacing = smoothstep(-0.25, 0.50, dot(normalM, cubismSpaceLightVec));
				            float cubismBackScatter = pow(max(dot(nViewPos, cubismSpaceLightVec), 0.0), 3.5);
				            float cubismRimMask = cubismRimFresnel * (0.75 * cubismSunFacing + 0.25 * cubismBackScatter) * cubismPlanetLit * skyLightShadowMult * cubismSpaceWeight * cubism_spaceRimStrength;
				            sceneLighting += vec3(1.05, 0.82, 0.46) * (cubismRimMask * 0.32);
				        }
				    #endif"""
			).replace(
				"    color.rgb += lightHighlight;",
				"""
				    #if defined CUBISM && !defined VOXY_PATCH
				        if (cubismSpaceWeight > 0.001) {
				            vec3 cubismHalfRaw = cubismSpaceLightVec - nViewPos;
				            float cubismHalfLen = dot(cubismHalfRaw, cubismHalfRaw);
				            float cubismNdotH = cubismHalfLen > 1e-6 ? max(dot(normalM, cubismHalfRaw * inversesqrt(cubismHalfLen)), 0.0) : 0.0;
				            float cubismSpecPow = mix(40.0, 88.0, clamp(smoothnessG, 0.0, 1.0));
				            float cubismSpec = pow(cubismNdotH, cubismSpecPow) * max(dot(normalM, cubismSpaceLightVec), 0.0);
				            float cubismRimGlint = pow(1.0 - clamp(dot(normalM, -nViewPos), 0.0, 1.0), 3.8) * smoothstep(-0.15, 0.55, dot(normalM, cubismSpaceLightVec));
				            float cubismMatBoost = 0.35 + 0.90 * clamp(smoothnessG, 0.0, 1.0);
				            lightHighlight += vec3(1.25, 1.06, 0.72) * (cubismSpec * 0.28 * cubismMatBoost + cubismRimGlint * 0.10 * cubism_spaceRimStrength) * cubismPlanetLit * skyLightShadowMult * cubismSpaceWeight;
				        }
				    #endif
				    color.rgb += lightHighlight;"""
			).replace(
				"float shadowLength = shadowDistance * 0.9166667 - lViewPos;",
				"""
				float shadowLength = shadowDistance * 0.9166667 - lViewPos;
				                    #ifdef CUBISM
				                        if (cubism_interplanetary != 0 || (cubism_active != 0 && dot(lightVec, cubism_shadowLight) < 0.0)) shadowLength = 0.0;
				                    #endif""");
		}
		if (name.endsWith("/program/gbuffers_skybasic.glsl") || name.endsWith("/program/gbuffers_skytextured.glsl")) {
			// The sun and moon set at the horizon of the ground under the camera. In orbit they set behind the planet,
			// which draws over them. Hide the 2D shader sun and moon when Cubism renders its 3D sun cube (and no moon).
			source = source.replace("GetHorizonFactor(SdotU)", "mix(GetHorizonFactor(SdotU), 1.0, cubismSpace())")
				.replace("GetHorizonFactor(-SdotU)", "mix(GetHorizonFactor(-SdotU), 1.0, cubismSpace())")
				.replace("GetHorizonFactor(VdotU)", "mix(GetHorizonFactor(VdotU), 1.0, cubismSpace())")
				.replace("            if (absVdotS > sunSizeFactor1) {\n", "            if (absVdotS > sunSizeFactor1 && cubism_active == 0) {\n")
				.replace("        if (isSun || isMoon) {\n", "        if (isSun || isMoon) {\n            if (cubism_active != 0) discard;\n");
		}
		if (name.endsWith("/lib/atmospherics/volumetricLight/volumetricLight.glsl")) {
			// The light shafts are traced from the camera through the air around it, and past the shadow map they count all
			// of it as lit. In orbit there is no air around the camera, and the planet counts as sky to them.
			source = source.replace("    if (vlMult < 0.0001) return vec4(0.0);\n", "    vlMult *= 1.0 - cubismSpace();\n    if (vlMult < 0.0001) return vec4(0.0);\n");
		}
		if (name.endsWith(MAIN_FOG)) {
			// From orbit the planet is seen through little air, and the far ground ends at the edge of the planet, not in
			// the sky. Without this the haze and the fog at the end of the view cover the whole planet.
			source = source.replace("        fog *= altitudeFactor;\n", "        fog *= altitudeFactor * (1.0 - cubismSpace());\n")
				.replace("        #ifdef IRIS_FEATURE_FADE_VARIABLE\n", "        fog *= 1.0 - cubismSpace();\n\n        #ifdef IRIS_FEATURE_FADE_VARIABLE\n")
				.replace(
					"    if (isEyeInWater == 1) DoWaterFog(color, lViewPos);\n",
					"""
					    #ifdef CUBISM
					        float cubismPlanetFog = max(cubism_coldFog, cubism_gasGiant);
					        if (cubismPlanetFog > 0.5 && isEyeInWater == 0) {
					            float cubismFogStrength = cubism_gasGiant > 0.5 ? 0.0085 : 0.011;
					            float cubismFogCap = cubism_gasGiant > 0.5 ? 0.68 : 0.85;
					            float cubismFogFade = cubism_gasGiant > 0.5 ? (1.0 - smoothstep(0.0, 0.65, cubism_orbit)) : (1.0 - cubismSpace());
					            float cubismColdDist = clamp(1.0 - exp(-lViewPos * cubismFogStrength), 0.0, cubismFogCap) * cubismPlanetFog * cubismFogFade;
					            vec3 cubismFogRgb = cubism_gasGiant > 0.5
					                ? mix(fogColor * 1.15, vec3(0.72, 0.36, 0.12), 0.60)
					                : fogColor * 1.15;
					            color.rgb = mix(color.rgb, cubismFogRgb, cubismColdDist);
					        }
					    #endif

					    if (isEyeInWater == 1) DoWaterFog(color, lViewPos);
					    #ifdef CUBISM
					        if (cubism_gasGiant > 0.5 && isEyeInWater == 1) {
					            float cubismGasFog = clamp(1.0 - exp(-lViewPos * 0.085), 0.0, 0.92);
					            color.rgb = mix(color.rgb, vec3(0.46, 0.25, 0.11), cubismGasFog);
					        }
					    #endif
					"""
				);
		}
		if (name.endsWith("/program/composite1.glsl")) {
			source = source
				.replace(
					"#ifdef NETHER_STORM\n    #include \"/lib/atmospherics/netherStorm.glsl\"\n#endif",
					"#if defined NETHER_STORM || defined CUBISM\n    #include \"/lib/atmospherics/netherStorm.glsl\"\n#endif"
				)
				.replace(
					"#if defined LIGHTSHAFTS_ACTIVE || defined COLORED_LIGHT_FOG || defined NETHER_STORM",
					"#if defined LIGHTSHAFTS_ACTIVE || defined COLORED_LIGHT_FOG || defined NETHER_STORM || defined CUBISM"
				)
				.replace(
					"#if defined NETHER_STORM || defined COLORED_LIGHT_FOG",
					"#if defined NETHER_STORM || defined COLORED_LIGHT_FOG || defined CUBISM"
				)
				.replace(
					"        lViewPos1 = min(lViewPos1, length(viewPos1Lod.xyz));\n    #endif",
					"""
					        lViewPos1 = min(lViewPos1, length(viewPos1Lod.xyz));
					    #endif
					    #if defined CUBISM && defined DISTANT_HORIZONS
					        if (cubism_active != 0 && z0 < 1.0 && z1 == 1.0 && z1lod >= 1.0) {
					            lViewPos1 = min(lViewPos1, lViewPos + 24.0);
					            z1lod = 0.9999;
					        }
					    #endif""")
				.replace(
					"    #ifdef NETHER_STORM\n        color = mix(color, volumetricEffect.rgb, volumetricEffect.a);\n    #endif",
					"""
					    #ifdef NETHER_STORM
					        color = mix(color, volumetricEffect.rgb, volumetricEffect.a);
					    #endif
					    #if defined CUBISM && !defined NETHER_STORM
					        float cubismStorm = max(cubism_coldFog, cubism_gasGiant);
					        if (cubismStorm > 0.5) {
					            vec4 cubismColdStorm = GetNetherStorm(color, translucentMult, nPlayerPos, playerPos, lViewPos, lViewPos1, dither, entityLinearDepthM);
					            color = mix(color, cubismColdStorm.rgb, clamp(cubismColdStorm.a * 1.35, 0.0, 1.0) * cubismStorm * (1.0 - cubismSpace()));
					        }
					    #endif
					"""
				);
		}
		if (name.endsWith(NETHER_STORM)) {
			return patchNetherStorm(source);
		}
		if (name.endsWith("/lib/atmospherics/fog/caveFactor.glsl")) {
			// In orbit or cubism:space (including below Y=62 on the inclined ecliptic), never apply underground cave fog.
			source = source.replace(
				"        return caveFactor;\n",
				"""
				        #ifdef CUBISM
				            caveFactor *= 1.0 - cubismSpace();
				        #endif
				        return caveFactor;
				""");
		}
		if (name.endsWith("/lib/atmospherics/fog/bloomFog.glsl")) {
			return source.replace("    return 1.0 + bloomFog * bloomFogMult;\n",
				"""
				    #ifdef CUBISM
				        bloomFog *= 1.0 - cubismSpace();
				    #endif

				    return 1.0 + bloomFog * bloomFogMult;
				""");
		}
		if (name.endsWith("/program/composite5.glsl")) {
			return source.replace("            bloomStrength = mix(bloomStrength * 0.7, bloomStrength * 1.8, netherBloom);\n",
				"""
				            #ifdef CUBISM
				                netherBloom *= 1.0 - cubismSpace();
				            #endif
				            bloomStrength = mix(bloomStrength * 0.7, bloomStrength * 1.8, netherBloom);
				""");
		}
		if (name.endsWith(MAIN_FOG) || name.endsWith("/program/gbuffers_terrain.glsl") || name.endsWith("/program/gbuffers_water.glsl")) {
			source = source.replace("max(length(playerPos.xz), abs(playerPos.y))", "cubismBorderDist(playerPos)");
		}
		if (name.endsWith("/program/dh_terrain.glsl")) {
			source = source.replace("max(length(playerPosAlt.xz), abs(playerPosAlt.y))", "cubismBorderDist(playerPosAlt)")
				.replace("    float lViewPos = length(playerPos);\n",
					"""
					    if (cubism_dhActive != 0) {
					        vec3 cubismCube = (cubism_cubeFromView * vec4(viewPos, 1.0)).xyz;
					        vec3 cubismFaceUp = mat3(cubism_cubeFromFeet) * cubismTurn(vec3(0.0, 1.0, 0.0));
					        vec3 cubismLat = abs(cubismCube) * (vec3(1.0) - abs(cubismFaceUp));
					        if (max(abs(cubismCube.x), max(abs(cubismCube.y), abs(cubismCube.z))) > cubism_dhLimit
					            || dot(cubismCube, cubismFaceUp) < max(cubismLat.x, max(cubismLat.y, cubismLat.z))) discard;
					    }
					    float lViewPos = length(playerPos);
					""");
		}
		if (name.endsWith("/program/dh_water.glsl")) {
			source = source.replace("    if (texture2D(depthtex0, screenPos.xy).r < 1.0) discard;\n", "")
				.replace("max(length(playerPos.xz), abs(playerPos.y) * 2.0)", "cubismBorderDist(playerPos)")
				.replace("dhDepthTex, dither, skyLightFactor", "dhDepthTex1, dither, skyLightFactor")
				.replace("    vec3 nViewPos = normalize(viewPos);\n",
					"""
					    if (cubism_dhActive != 0) {
					        vec3 cubismCube = (cubism_cubeFromView * vec4(viewPos, 1.0)).xyz;
					        vec3 cubismFaceUp = mat3(cubism_cubeFromFeet) * cubismTurn(vec3(0.0, 1.0, 0.0));
					        vec3 cubismLat = abs(cubismCube) * (vec3(1.0) - abs(cubismFaceUp));
					        if (max(abs(cubismCube.x), max(abs(cubismCube.y), abs(cubismCube.z))) > cubism_dhLimit
					            || dot(cubismCube, cubismFaceUp) < max(cubismLat.x, max(cubismLat.y, cubismLat.z))) discard;
					        float cubismMcDepth = texture2D(depthtex0, screenPos.xy).r;
					        if (cubismMcDepth < 1.0) {
					            float cubismFar = max(cubism_mcFar, far * 4.0);
					            float cubismMcLinZ = (2.0 * near * cubismFar) / (cubismFar + near - (cubismMcDepth * 2.0 - 1.0) * (cubismFar - near));
					            vec3 cubismMcView = viewPos * (cubismMcLinZ / max(-viewPos.z, 0.001));
					            vec3 cubismMcCube = (cubism_cubeFromView * vec4(cubismMcView, 1.0)).xyz;
					            vec3 cubismMcLat = abs(cubismMcCube) * (vec3(1.0) - abs(cubismFaceUp));
					            bool cubismMcSameFace = dot(cubismMcCube, cubismFaceUp) >= max(cubismMcLat.x, max(cubismMcLat.y, cubismMcLat.z)) - 1.0;
					            if (cubismMcSameFace || cubismMcLinZ < -viewPos.z - 0.5) discard;
					        }
					    } else if (texture2D(depthtex0, screenPos.xy).r < 1.0) {
					        discard;
					    }
					    vec3 nViewPos = normalize(viewPos);
					""");
		}
		if (name.endsWith(MAIN_FOG) || name.endsWith("/program/deferred1.glsl")) {
			// The fog thickens toward the ground. Its height must follow the cube, or the ground of the camera face
			// cuts the sky along a plane that turns at each crossing.
			source = source.replace("GetAtmFogAltitudeFactor(playerPos.y + cameraPosition.y)", "GetAtmFogAltitudeFactor(cubismFeetAlt(playerPos))")
				.replace("GetAtmFogAltitudeFactor(cameraPosition.y + ", "GetAtmFogAltitudeFactor(cubismCameraAlt() + ");
		}
		if (name.endsWith("/program/deferred1.glsl")) {
			// The aurora also shows in front of the ground, up to the ground that the ray meets. A camera over the band sees it
			// below, over the ground, before it is in orbit.
			source = source.replace("DoFog(color, skyFade, lViewPos, playerPos, VdotU, VdotS, dither, false, 0.0);\n",
				"""
				DoFog(color, skyFade, lViewPos, playerPos, VdotU, VdotS, dither, false, 0.0);
				        #if AURORA_STYLE > 0 && defined OVERWORLD && defined CUBISM_CUBE_AURORA
				            if (cubism_active != 0) color.rgb += GetAuroraBorealisCube(viewPos.xyz, VdotU, dither, lViewPos);
				        #endif
				""");
			// In cubism:space, DH depth contains planet occluders and asteroids already lit radially in mainLighting; skip directional LOD self-shadows.
			source = source.replace(
				"                        color.rgb *= 0.5 + 0.5 * GetLODShadows(viewPosLod.xyz, nViewPos, dhDepthTex, dhProjection, dhProjectionInverse, dither);\n",
				"""
				                        #ifdef CUBISM
				                            if (cubism_interplanetary == 0)
				                        #endif
				                        color.rgb *= 0.5 + 0.5 * GetLODShadows(viewPosLod.xyz, nViewPos, dhDepthTex, dhProjection, dhProjectionInverse, dither);
				""");
			// In the Nether and End, Complementary overwrites color.rgb with the dimension sky color; fade it out in orbit
			// so the stars and planet mesh rendered in colortex0 show through smoothly.
			source = source.replace(
				"""
				            #ifdef NETHER
				                color.rgb = netherColor * (1.0 - maxBlindnessDarkness);

				                #ifdef ATM_COLOR_MULTS
				                    color.rgb *= atmColorMult;
				                #endif
				            #endif
				""",
				"""
				            #ifdef NETHER
				                vec3 cubismNetherSky = netherColor * (1.0 - maxBlindnessDarkness);

				                #ifdef ATM_COLOR_MULTS
				                    cubismNetherSky *= atmColorMult;
				                #endif
				                #ifdef CUBISM
				                    color.rgb = mix(cubismNetherSky, color.rgb, cubismSpace());
				                #else
				                    color.rgb = cubismNetherSky;
				                #endif
				            #endif
				""");
			source = source.replace(
				"""
				            #ifdef END
				                color.rgb = endSkyColor;
				                color.rgb += GetEnderStars(viewPos.xyz, VdotU);
				                color.rgb *= 1.0 - maxBlindnessDarkness;

				                #ifdef ATM_COLOR_MULTS
				                    color.rgb *= atmColorMult;
				                #endif
				            #endif
				""",
				"""
				            #ifdef END
				                vec3 cubismEndSky = endSkyColor;
				                cubismEndSky += GetEnderStars(viewPos.xyz, VdotU);
				                cubismEndSky *= 1.0 - maxBlindnessDarkness;

				                #ifdef ATM_COLOR_MULTS
				                    cubismEndSky *= atmColorMult;
				                #endif
				                #ifdef CUBISM
				                    color.rgb = mix(cubismEndSky, color.rgb, cubismSpace());
				                #else
				                    color.rgb = cubismEndSky;
				                #endif
				            #endif
				""");
			// Store the real rendered skybox (3D asteroid belt, 3D planets, 3D sun, stars, clouds) in waterRefColor (colortex5/gaux2)
			// for sky pixels so water and PBR shaders can sample real screen-space skybox reflections instead of procedural approximations.
			source = source.replace(
				"    waterRefColor = sqrt(waterRefColor) * 0.5;\n",
				"""
				    #ifdef CUBISM
				        if (cubism_active != 0 && skyFade > 0.999) {
				            waterRefColor = max(color.rgb, vec3(0.0));
				        }
				    #endif
				    waterRefColor = sqrt(waterRefColor) * 0.5;
				""");
		}
		if (name.endsWith("/lib/lighting/cloudShadows.glsl")) {
			source = source.replace("    float GetCloudShadow(vec3 playerPos, vec3 worldGeoNormal) {\n", CLOUD_SHADOW_LAYER + "    float GetCloudShadow(vec3 playerPos, vec3 worldGeoNormal) {\n"
				+ "        #ifdef CUBISM\n            if (cubism_interplanetary != 0) return 1.0;\n        #endif\n")
				.replace("        vec3 worldPos = playerPos + cameraPosition;\n", "        vec3 worldPos = playerPos + cameraPosition;\n" + CLOUD_SHADOW_CUBE);
		}
		if (name.endsWith(MAIN_CLOUDS)) {
			return patchMainClouds(source);
		}
		if (name.endsWith(UNBOUND_CLOUDS)) {
			return patchUnboundClouds(source);
		}
		if (name.endsWith("/lib/atmospherics/clouds/reimaginedClouds.glsl")) {
			return patchReimaginedClouds(source);
		}
		if (name.endsWith("/lib/materials/materialMethods/reflectionBackground.glsl")) {
			// The clouds in a reflection are traced from the feet of the camera face. A folded face draws its water with
			// its own matrices, so the directions and the position must be turned into the frame of the camera face first.
			source = source
				.replace("normalize(mat3(gbufferModelViewInverse) * normalMR)", "normalize(cubism_normalOut(normalMR))")
				.replace("dot(playerPos, worldNormalMR)", "dot(cubism_normalOut(mat3(gbufferModelView) * playerPos), worldNormalMR)")
				.replace("normalize(mat3(gbufferModelViewInverse) * nViewPosR)", "normalize(cubism_normalOut(nViewPosR))")
				.replace(
					"void AddBackgroundReflection(",
					"""
					#if defined CUBISM && !defined VOXY_PATCH
					    vec4 cubismSampleSkyAtlas(vec3 dir) {
					        vec3 a = abs(dir);
					        vec2 tile;
					        vec2 ndc;
					        if (a.x >= a.y && a.x >= a.z) {
					            if (dir.x >= 0.0) { tile = vec2(0.0, 0.0); ndc = vec2( dir.z,  dir.y) / a.x; }
					            else              { tile = vec2(1.0, 0.0); ndc = vec2(-dir.z,  dir.y) / a.x; }
					        } else if (a.y >= a.z) {
					            if (dir.y >= 0.0) { tile = vec2(2.0, 0.0); ndc = vec2(-dir.x, -dir.z) / a.y; }
					            else              { tile = vec2(0.0, 1.0); ndc = vec2(-dir.x,  dir.z) / a.y; }
					        } else {
					            if (dir.z >= 0.0) { tile = vec2(1.0, 1.0); ndc = vec2(-dir.x,  dir.y) / a.z; }
					            else              { tile = vec2(2.0, 1.0); ndc = vec2( dir.x,  dir.y) / a.z; }
					        }
					        vec2 uv = clamp(ndc * 0.5 + 0.5, vec2(0.0015), vec2(0.9985));
					        return texture2D(cubism_skyReflTex, (tile + uv) / vec2(3.0, 2.0));
					    }
					    void cubismApplyRealSkyReflection(inout vec3 skyReflection, vec3 nViewPosR, float RVdotU, float RVdotS, float smoothness, vec3 extraSpec) {
					        if (cubism_active == 0) return;
					        float cubismRealMask = 0.0;
					        vec3 cubismRealSky = vec3(0.0);
					        vec4 cubismSkyClip = gbufferProjection * vec4(nViewPosR, 0.0);
					        if (cubismSkyClip.w > 0.001) {
					            vec2 cubismSkyUv = cubismSkyClip.xy / cubismSkyClip.w * 0.5 + 0.5;
					            if (cubismSkyUv.x > 0.0 && cubismSkyUv.x < 1.0 && cubismSkyUv.y > 0.0 && cubismSkyUv.y < 1.0) {
					                #ifdef DH_WATER
					                    bool cubismIsSky = texture2D(depthtex0, cubismSkyUv).r >= 0.9999;
					                #else
					                    bool cubismIsSky = texture2D(depthtex1, cubismSkyUv).r >= 0.9999;
					                #endif
					                #ifdef DISTANT_HORIZONS
					                    cubismIsSky = cubismIsSky && texture2D(dhDepthTex1, cubismSkyUv).r >= 0.9999;
					                #endif
					                if (cubismIsSky) {
					                    vec2 cubismEdge = smoothstep(vec2(0.0), vec2(0.03), cubismSkyUv) * smoothstep(vec2(1.0), vec2(0.97), cubismSkyUv);
					                    cubismRealMask = cubismEdge.x * cubismEdge.y;
					                    #ifdef COMPOSITE
					                        float cubismLod = max((1.0 - smoothness) * 3.0, 0.0);
					                        cubismRealSky = pow2(texture2DLod(colortex5, cubismSkyUv, cubismLod).rgb * 2.0);
					                    #else
					                        cubismRealSky = pow2(texture2D(gaux2, cubismSkyUv).rgb * 2.0);
					                    #endif
					                }
					            }
					        }
					        // Off-screen real sky reflection from Cubism's 6-face offscreen atlas (real 3D planets, asteroid belt, and 3D Sun).
					        if (cubismRealMask < 0.999) {
					            vec3 cubismFaceDir = normalize(cubism_viewToFeet * nViewPosR);
					            vec4 cubismAtlas = cubismSampleSkyAtlas(cubismFaceDir);
					            float cubismHVis = mix(smoothstep(-0.02, 0.06, RVdotU), 1.0, cubismSpace());
					            skyReflection = skyReflection * (1.0 - clamp(cubismAtlas.a, 0.0, 1.0) * cubismHVis) + cubismAtlas.rgb * cubismHVis;
					        }
					        if (cubismRealMask > 0.001) {
					            skyReflection = mix(skyReflection, cubismRealSky + extraSpec, cubismRealMask);
					        }
					    }
					#endif
					void AddBackgroundReflection(""")
				.replace(
					"            skyReflection *= skyLightFactor;\n",
					"""
					            #if defined CUBISM && !defined VOXY_PATCH
					                cubismApplyRealSkyReflection(skyReflection, nViewPosR, RVdotU, RVdotS, smoothness, vec3(0.0));
					            #endif
					            skyReflection *= skyLightFactor;
					""")
				.replace(
					"                skyReflection = mix(color * 0.5, skyReflection, skyLightFactor);\n",
					"""
					                #if defined CUBISM && !defined VOXY_PATCH
					                    cubismApplyRealSkyReflection(skyReflection, nViewPosR, RVdotU, RVdotS, smoothness, specularHighlight * highlightColor * shadowMult * highlightMult * invRainFactor);
					                #endif
					                skyReflection = mix(color * 0.5, skyReflection, skyLightFactor);
					""");
		}
		if (name.endsWith("/lib/materials/materialMethods/refraction.glsl")) {
			// The refraction is drawn once for the whole view, in the frame of the camera face. There the water of a folded
			// face stands on edge, so its noise stretched into streaks and changed at a crossing. The noise lies on the face
			// that the point of the cube is on, which does not depend on the face of the camera.
			source = source.replace("    vec3 worldPos = playerPos.xyz + cameraPosition.xyz;\n",
				"""
				    vec3 worldPos = playerPos.xyz + cameraPosition.xyz;
				    #ifdef CUBISM
				        if (cubism_active != 0) {
				            vec3 cubePos = (cubism_cubeFromView * vec4(viewPos.xyz, 1.0)).xyz;
				            vec3 a = abs(cubePos);
				            worldPos = a.y >= a.x && a.y >= a.z ? cubePos.xyz : a.x >= a.z ? cubePos.zxy : cubePos.xzy;
				        }
				    #endif
				""");
		}
		if (name.endsWith("/lib/materials/materialMethods/reflections.glsl")) {
			// Water is flat, so its sky reflection is measured from the up of its own face. The rounded up of the pack is
			// tilted near an edge, and a folded face has to use the matrix it draws with.
			// Use rfragpos (already unprojected with dhProjectionInverse for DH hits) for possibleReflection and require DH hits
			// to sit clearly above the water surface (> 1.25 blocks) so DH ocean LODs (y=63.0 vs vanilla water 62.88) and
			// underwater seabed never self-reflect dark gaux2 bars at grazing angles near planet edges.
			source = source.replace("    float RVdotU = dot(nViewPosR, upVec);",
				"""
				    #if defined GBUFFERS_WATER && defined CUBISM
				        float RVdotU = dot(nViewPosR, cubism_active != 0 ? normalize(gbufferModelView[1].xyz) : upVec);
				    #else
				        float RVdotU = dot(nViewPosR, upVec);
				    #endif""")
				.replace("float sampleDepth = 1.0;", "float sampleDepth = 1.0; bool cubismHitDh = false;")
				.replace("sampleDepth = texture2D(depthtex, refPos.xy).r;", "cubismHitDh = false; sampleDepth = texture2D(depthtex, refPos.xy).r;")
				.replace("rfragpos = nvec3(dhProjectionInverse * vec4(vec3(refPos.xy, sampleDepth) * 2.0 - 1.0, 1.0));",
					"cubismHitDh = true; rfragpos = nvec3(dhProjectionInverse * vec4(vec3(refPos.xy, sampleDepth) * 2.0 - 1.0, 1.0));")
				.replace("vec3 viewRefPos = ScreenToView(refPos);", "vec3 viewRefPos = rfragpos;")
				.replace("bool possibleReflection = dot(normalize(viewRefPos - start), geoNormal) > 0.0;",
					"bool possibleReflection = cubismHitDh ? dot(viewRefPos - start, geoNormal) > 1.25 : dot(normalize(viewRefPos - start), geoNormal) > 0.0;")
				.replace("float lViewPosR = length(viewPosR);", "float lViewPosR = length(viewPosR); float cubismMinReflY = 0.0;")
				.replace("float z1RDH = texture2D(dhDepthTex, screenPosR.xy).x;", "float z1RDH = texture2D(dhDepthTex1, screenPosR.xy).x;")
				.replace("lViewPosR = min(lViewPosR, length(viewPos1DH.xyz));",
					"float lViewPos1DH = length(viewPos1DH.xyz); if (z1RDH < 1.0 && (z1R >= 1.0 || lViewPos1DH < lViewPosR)) { lViewPosR = lViewPos1DH; viewPosR = viewPos1DH.xyz; cubismMinReflY = 1.25; }")
				.replace("if (z1R < 0.9999 && lViewPos <= 2.0 + lViewPosR) {",
					"if (z1R < 0.9999 && lViewPos <= 2.0 + lViewPosR && dot(viewPosR - viewPos, geoNormal) > cubismMinReflY) {");
		}
		if (name.endsWith("/program/gbuffers_water.glsl") || name.endsWith("/program/gbuffers_terrain.glsl")
			|| name.endsWith("/program/dh_water.glsl") || name.endsWith("/program/dh_terrain.glsl")) {
			// The normal matrix of the pack comes from the global model view matrix of Iris, which is the one of the camera
			// face. The model view matrix of the draw carries the fold of a face next to it, so the normals follow it.
			source = source.replace("gl_NormalMatrix", "mat3(gl_ModelViewMatrix)");
		}
		if (name.endsWith("/program/gbuffers_water.glsl")) {
			// The up of the face in view space, from the matrix of the draw. The foam on the edge of the water needs the
			// flat up of the face it is on, not the rounded up of the pack that tilts near an edge.
			source = source.replace("\nin vec3 playerPos;\n", "\nin vec3 playerPos;\nflat in vec3 cwFaceUp;\n")
				.replace("\nout vec3 playerPos;\n", "\nout vec3 playerPos;\nflat out vec3 cwFaceUp;\n")
				.replace("    normal = normalize(mat3(gl_ModelViewMatrix) * gl_Normal);\n",
					"    normal = normalize(mat3(gl_ModelViewMatrix) * gl_Normal);\n    cwFaceUp = normalize(mat3(gl_ModelViewMatrix) * vec3(0.0, 1.0, 0.0));\n")
				.replace(
					"        if (pow2(cloudLinearDepth + OSIEBCA * dither) * renderDistance < min(lViewPos, renderDistance)) discard;\n",
					"        if (cubism_gasGiant < 0.5 && pow2(cloudLinearDepth + OSIEBCA * dither) * renderDistance < min(lViewPos, renderDistance)) discard;\n"
				)
				.replace("    gl_FragData[0] = color;\n",
					"""
					    #ifdef CUBISM
					        if (cubism_gasGiant > 0.5 && isEyeInWater != 1) {
					            color.a = 1.0;
					        }
					    #endif
					    gl_FragData[0] = color;
					""");
		}
		if (name.endsWith("/lib/materials/specificMaterials/translucents/water.glsl")) {
			// The height of the world of a folded face is not the one of the camera face, so its fraction says nothing.
			source = source.replace("// ============================== End of Step 1 ============================== //",
				"""
				// ============================== End of Step 1 ============================== //
				#ifdef CUBISM
				    if (cubism_gasGiant > 0.5) {
				        color.rgb = mix(color.rgb, vec3(0.68, 0.36, 0.14), 0.72);
				        #ifdef GBUFFERS_WATER
				            translucentMult.rgb = mix(translucentMult.rgb, vec3(0.82, 0.52, 0.28), 0.72);
				        #endif
				    }
				#endif
				""");
			source = source.replace(
				"                float waterFog = max0(1.0 - exp(lViewPosDifM * 0.075));\n                color.a *= 0.25 + 0.75 * waterFog;",
				"""
				                float waterFog = max0(1.0 - exp(lViewPosDifM * 0.075));
				                color.a *= 0.25 + 0.75 * waterFog;
				                #if defined CUBISM && defined GBUFFERS_WATER
				                    // Near a cube edge, the 45-degree wedge clips the local seabed so depthT == 1.0 even 15m away.
				                    // Make deep edge ocean opaque to both background sky/DH and behind-water volumetric shafts so DH's
				                    // moving near-plane clip never draws a hard horizontal line across the sea.
				                    if (cubism_active != 0 && depthT == 1.0) {
				                        float cubismDeepBlend = smoothstep(far * 0.92, far * 0.78, lViewPos);
				                        color.a = mix(color.a, 0.99, cubismDeepBlend);
				                        translucentMult.rgb = mix(translucentMult.rgb, vec3(0.0), cubismDeepBlend);
				                    }
				                #endif""");
			source = source.replace("// ============================== End of Step 4 ============================== //",
				"""
				#ifdef CUBISM
				    if (cubism_gasGiant > 0.5 && isEyeInWater != 1) {
				        color.a = max(color.a, 0.96);
				    }
				#endif
				// ============================== End of Step 4 ============================== //
				""");
			source = source.replace("foam *= clamp((fract(worldPos.y) - 0.7) * 10.0, 0.0, 1.0);",
				"if (cubism_active == 0) foam *= clamp((fract(worldPos.y) - 0.7) * 10.0, 0.0, 1.0);");
			source = source.replace("                if (NdotU > 0.99) {", "                if (dot(normal, cwFaceUp) > 0.99) {")
				.replace("""
                    vec3 matrixM = vec3(
                        gbufferModelViewInverse[0].y,
                        gbufferModelViewInverse[1].y,
                        gbufferModelViewInverse[2].y
                    );
                    float playerPosTY = dot(matrixM, viewPosT) + gbufferModelViewInverse[3].y;
                    float yPosDif = playerPosTY - playerPos.y;
""", "                    float yPosDif = dot(viewPosT - viewPos, cwFaceUp);\n");
		}
		if (name.contains("/program/")) {
			source = source.replace("mat3(gbufferModelViewInverse) * normalM", "cubism_normalOut(normalM)");
		}
		if (name.endsWith("/program/voxy.json")) {
			// The uniforms of the cube that the helpers read in the program of Voxy, which declares only the listed ones.
			source = source.replace("        \"shadowProjectionInverse\",\n", """
				        "shadowProjectionInverse",
				        "cubism_active", "cubism_sunPosition", "cubism_upPosition", "cubism_cubeFromFeet", "cubism_cubeFromView",
				        "cubism_core", "cubism_centerY", "cubism_shadowLight", "cubism_daySkyColor", "cubism_orbit",
				        "cubism_voxyTurn0", "cubism_voxyTurn1", "cubism_voxyTurn2", "cubism_voxyTurn3", "cubism_voxyTurn4", "cubism_voxyTurn5",
				""");
		}
		if (name.endsWith("/program/voxy_opaque.glsl") || name.endsWith("/program/voxy_translucent.glsl")) {
			source = source.replace("mat4 gbufferPreviousProjection = vxProjPrev;\n", "mat4 gbufferPreviousProjection = vxProjPrev;\n" + VOXY_FACE_VALUES)
				.replace("void voxy_emitFragment(VoxyFragmentParameters parameters) {\n",
					VOXY_FACE_SETUP + "void voxy_emitFragment(VoxyFragmentParameters parameters) {\n    cubismVoxyFace();\n");
		}
		for (String program : POINT_UP_PROGRAMS) {
			if (name.endsWith("/program/" + program + ".glsl")) {
				String defines = program.startsWith("dh_") ? "#define CUBISM_POINT_UP\n#define CUBISM_DH\n" : "#define CUBISM_POINT_UP\n";
				String patched = replaceUp(source, "cubismPointUp()");
				if (!program.startsWith("voxy_")) {
					// Interpolate per-vertex rounded upVec smoothly across large greedy-meshed quads instead of flat-shading by provoking vertex.
					patched = patched
						.replace("flat in vec3 upVec, ", "in vec3 upVec;\nflat in vec3 ")
						.replace("flat out vec3 upVec, ", "out vec3 upVec;\nflat out vec3 ")
						.replace(
							"float SdotU = dot(sunVec, upVec);",
							"#ifdef CUBISM\nfloat SdotU = cubism_interplanetary != 0 ? 1.0 : dot(sunVec, normalize(upVec));\n#else\nfloat SdotU = dot(sunVec, upVec);\n#endif"
						);
				}
				return prependDefines(patched, defines);
			}
		}
		for (String program : CAMERA_UP_PROGRAMS) {
			if (name.endsWith("/program/" + program + ".glsl")) {
				return prependDefines(replaceUp(source, "CUBISM_UP_VEC"), "#define CUBISM_CAMERA_UP\n");
			}
		}
		return source;
	}

	private static final Pattern UP_LINE = Pattern.compile("(?m)^([ \\t]*)(vec3\\s+)?" + Pattern.quote(UP));

	private static String replaceUp(String source, String expr) {
		Matcher m = UP_LINE.matcher(source);
		StringBuilder sb = new StringBuilder();
		while (m.find()) {
			String indent = m.group(1);
			String type = m.group(2) != null ? "vec3 " : "";
			String rep = "#ifdef CUBISM\n" + indent + type + "upVec = " + expr + ";\n#else\n" + indent + type + UP + "\n#endif";
			m.appendReplacement(sb, Matcher.quoteReplacement(rep));
		}
		m.appendTail(sb);
		return sb.toString();
	}

	/** Inserts {@code defines} after a leading {@code #version} directive if present, else at the start. */
	private static String prependDefines(String source, String defines) {
		int version = source.indexOf("#version");
		if (version >= 0 && source.substring(0, version).isBlank()) {
			int newline = source.indexOf('\n', version);
			if (newline >= 0) {
				return source.substring(0, newline + 1) + defines + source.substring(newline + 1);
			}
		}
		return defines + source;
	}

	private static String patchMainClouds(String source) {
		source = source.replace(
			"vec3 wpos = PlayerToShadow(tracePos - cameraPos);",
			"""
			#if defined CLOUDS_UNBOUND || defined CLOUDS_REIMAGINED
			        vec3 wpos = PlayerToShadow(cubismToFeet(tracePos - cameraPos));
			#else
			        vec3 wpos = PlayerToShadow(tracePos - cameraPos);
			#endif""");
		// The two layers of the reimagined clouds: the one nearer to the camera is traced first.
		source = source.replace("if (abs(cameraPos.y - minCloudAlt) < abs(cameraPos.y - maxCloudAlt)) {",
			"if (abs(cubismAlt(cameraPos) - minCloudAlt) < abs(cubismAlt(cameraPos) - maxCloudAlt)) {");
		return source.replace(
			"    cameraPos += cameraPosOffset;\n",
			"""
			    cameraPos += cameraPosOffset;
			#if defined CLOUDS_UNBOUND || defined CLOUDS_REIMAGINED
			    if (cubism_active != 0) cameraPos = (cubism_cubeFromFeet * vec4(cameraPosOffset, 1.0)).xyz;
			#endif
			""");
	}

	/**
	 * The shadow of a layer of the reimagined clouds: where the ray from a point to the light crosses the height of the
	 * layer, the map of the clouds there, on the plane of the face under it as the clouds of the cube read it.
	 */
	private static final String CLOUD_SHADOW_LAYER = """
		    #if defined CUBISM && defined CLOUDS_REIMAGINED
		        float cubismCloudShadowLayer(vec3 p, float pAlt, vec3 l, float s, int cloudAltitude) {
		            float dist = float(cloudAltitude) - pAlt;
		            vec3 q = p + l * dist / max(s, 0.1);
		            vec3 a = abs(q);
		            vec3 planar = a.y >= a.x && a.y >= a.z ? q : a.x >= a.z ? q.zxy : q.xzy;
		            vec2 coord = GetRoundedCloudCoord(ModifyTracePos(vec3(planar.x, float(cloudAltitude), planar.z), cloudAltitude).xz, 0.35);
		            #ifndef COMPOSITE
		                float value = texture2D(gaux4, coord).b;
		            #else
		                float value = texture2D(cloudWaterTex, coord).b;
		            #endif
		            return value * clamp(dist * 0.1, 0.0, 1.0);
		        }
		    #endif
		""";

	/**
	 * The shadows of the clouds of the pack lie on the flat world, with the height and the light of the camera face. On
	 * the cube they take the height over the rounded cube, the light at the point, and the plane of the face under it.
	 */
	private static final String CLOUD_SHADOW_CUBE = """
		        #ifdef CUBISM
		        if (cubism_active != 0) {
		            vec3 cubismP = (cubism_cubeFromView * vec4(mat3(gbufferModelView) * playerPos, 1.0)).xyz;
		            float cubismPAlt = cubismAlt(cubismP);
		            #ifdef CLOUDS_REIMAGINED
		                vec3 cubismL = normalize(mat3(cubism_cubeFromView) * lightVec);
		                float cubismS = clamp(dot(cubismL, cubismNormal(cubismP)), 0.0, 1.0);
		                float cubismShade = cubismCloudShadowLayer(cubismP, cubismPAlt, cubismL, cubismS, cloudAlt1i);
		                #ifdef DOUBLE_REIM_CLOUDS
		                    float cubismShade2 = cubismCloudShadowLayer(cubismP, cubismPAlt, cubismL, cubismS, cloudAlt2i);
		                    cubismShade = 1.0 - (1.0 - cubismShade) * (1.0 - cubismShade2);
		                #endif
		                // The pack fades the shadows as the light goes down to the horizon.
		                cubismShade *= sqrt3(1.0 - sqrt(1.0 - cubismS * cubismS));
		                return 1.0 - 0.85 * cubismShade;
		            #else
		                vec3 cubismA = abs(cubismP);
		                vec3 cubismFlat = cubismA.y >= cubismA.x && cubismA.y >= cubismA.z ? cubismP : cubismA.x >= cubismA.z ? cubismP.zxy : cubismP.xzy;
		                worldPos = vec3(cubismFlat.x, cubismPAlt, cubismFlat.z);
		            #endif
		        }
		        #endif
		""";

	/**
	 * The clouds that read a flat map take it on the plane of the face that a point of the cube is over: the axis of the
	 * point that is largest in size becomes y, the up of that face. The map then lies flat over each face, and changes
	 * plane at the diagonal over an edge.
	 */
	private static final String CLOUD_PLANE = """

		#ifndef CUBISM_CLOUD_PLANE
		#define CUBISM_CLOUD_PLANE
		vec3 cubismPlanar(vec3 v, vec3 p) {
		    if (cubism_active == 0) return v;
		    vec3 a = abs(p);
		    return a.y >= a.x && a.y >= a.z ? v : a.x >= a.z ? v.zxy : v.xzy;
		}

		// The distance along the ray from t on to where it comes into the band of the clouds, or -1. It steps by the gap to
		// the band. A ray that skims the shell closes the gap slowly, and a floor on the step keeps it from running out of
		// steps. The floor is held to what crosses less than the depth of the band, so it never steps over the band.
		// Below the floor height the ray is in the planet, and the clouds past it are hidden.
		float cubismBandEntry(vec3 origin, vec3 dir, float t, float cloudAlt, float floorAlt, float maxT, int steps) {
		    float tOut = t;
		    bool hit = false;
		    for (int j = 0; j < steps; j++) {
		        vec3 p = origin + t * dir;
		        float alt = cubismAlt(p);
		        float gap = abs(alt - cloudAlt) - cloudStretch;
		        if (gap <= 0.0) { hit = true; break; }
		        if (alt < floorAlt) return -1.0;
		        tOut = t;
		        t += max(gap, min(max(2.0, t * 0.01), 1.8 * cloudStretch / max(abs(dot(dir, cubismNormal(p))), 0.01)));
		        if (t > maxT) return -1.0;
		    }
		    if (!hit) return -1.0;
		    // The step lands up to a step deep in the band, by a depth that changes with the distance. The clouds start
		    // their march there, which drew dark rings about the camera. Find the edge of the band.
		    for (int j = 0; j < 8; j++) {
		        float mid = 0.5 * (tOut + t);
		        if (abs(cubismAlt(origin + mid * dir) - cloudAlt) <= cloudStretch) t = mid;
		        else tOut = mid;
		    }
		    return t;
		}

		// The colors of the clouds follow the time at the camera. A cloud over a part of the cube with another time, and
		// every cloud seen from orbit, takes the light of the sun at its own place, as the planet mesh does.
		vec3 cubismCloudColor(vec3 colorSample, vec3 tracePos, float cloudShading) {
		    if (cubism_active == 0) return colorSample;
		    vec3 gasTint = cubism_gasGiant > 0.5 ? vec3(1.12, 0.66, 0.30) : vec3(1.0);
		    vec3 tinted = colorSample * gasTint;
		    vec3 sunCube = normalize(mat3(cubism_cubeFromView) * cubism_sunPosition);
		    vec3 upCube = normalize(mat3(cubism_cubeFromView) * cubism_upPosition);
		    float sunHere = dot(cubismNormal(tracePos), sunCube);
		    float local = max(cubismSpace(), smoothstep(0.05, 0.3, abs(sunHere - dot(upCube, sunCube))));
		    if (local <= 0.0) return tinted;
		    vec3 lit = (0.35 + 0.65 * cloudShading) * mix(vec3(0.03, 0.035, 0.05), vec3(1.1, 1.05, 1.0), smoothstep(-0.15, 0.35, sunHere)) * gasTint;
		    return mix(tinted, lit, local);
		}
		#endif
		""";

	private static String patchReimaginedClouds(String source) {
		source = source.replace("const float cloudRoundness = 0.125;\n", "const float cloudRoundness = 0.125;\n" + CLOUD_PLANE)
			.replace("tracePosM = ModifyTracePos(tracePos, cloudAltitude);",
				"tracePosM = ModifyTracePos(cubism_active != 0 ? vec3(cubismPlanar(tracePos, tracePos).x, cubismAlt(tracePos), cubismPlanar(tracePos, tracePos).z) : tracePos, cloudAltitude);")
			.replace("vec3 cLightPosAdd = normalize(ViewToPlayer(lightVec * 1000000000.0)) * vec3(0.08);",
				"vec3 cLightPosAdd = normalize(ViewToPlayer(lightVec * 1000000000.0)) * vec3(0.08);\n"
					+ "                if (cubism_active != 0) cLightPosAdd = cubismPlanar(mat3(cubism_cubeFromFeet) * cLightPosAdd, tracePos);")
			.replace("float aboveClouds = clamp01((cameraPos.y - lowerPlaneAltitude) * 0.05);",
				"float aboveClouds = clamp01((cubismAlt(cameraPos) - lowerPlaneAltitude) * 0.05);");
		// The band of these clouds is thin, and they take one step per block of it. On the cube the march is cut to the
		// length that a ray at its angle to the shell stays in the band, so a ray along the shell does not take thousands.
		source = patchCloudShell(source,
			"min(max(distanceThreshold - cubismT, 0.0), cloudTallness / max(abs(dot(nPlayerPos, cubismNormal(cameraPos + cubismT * nPlayerPos))), 0.02))");
		// The march has a fixed number of steps over that length, and the shell curves away under it. A step out of the band
		// read the map anyway, and above the band it lit the cloud by more than full light, the bright spots along the rim of
		// the planet. A ray that leaves the band looks for the next entry, past an edge or on the far side of the planet,
		// and marches the band again from there.
		source = source.replace("    for (int i = 0; i < sampleCount; i++) {\n        tracePos += traceAdd;\n\n        vec3 cloudPlayerPos = tracePos - cameraPos;\n", """
			    int cubismCount = cubism_active != 0 ? sampleCount * 3 : sampleCount;
			    for (int i = 0; i < cubismCount; i++) {
			        tracePos += traceAdd;

			        if (cubism_active != 0 && abs(cubismAlt(tracePos) - cloudAltitude) > cloudStretch) {
			            float cubismT2 = cubismBandEntry(cameraPos, nPlayerPos, length(tracePos - cameraPos), float(cloudAltitude), cubismFloor, cubismStop, 64);
			            if (cubismT2 < 0.0) break;
			            float cubismLength = min(max(distanceThreshold - cubismT2, 0.0), cloudTallness / max(abs(dot(nPlayerPos, cubismNormal(cameraPos + cubismT2 * nPlayerPos))), 0.02));
			            traceAdd = nPlayerPos * (cubismLength / float(sampleCount));
			            tracePos = cameraPos + cubismT2 * nPlayerPos + traceAdd * dither;
			        }

			        vec3 cloudPlayerPos = tracePos - cameraPos;
			""");
		source = source.replace(
			"            vec3 colorSample = cloudAmbientColor * 0.95 * (1.0 - 0.35 * cloudShading) + cloudLightColor * 0.9 * (0.1 + cloudShading);\n",
			"            vec3 colorSample = cubismCloudColor(cloudAmbientColor * 0.95 * (1.0 - 0.35 * cloudShading) + cloudLightColor * 0.9 * (0.1 + cloudShading), tracePos, cloudShading);\n")
			.replace("            colorSample = mix(cloudSkyColor, colorSample, cloudFogFactor * 0.707);\n",
				"            colorSample = mix(cloudSkyColor, colorSample, mix(cloudFogFactor * 0.707, 1.0, cubismSpace()));\n");
		return source;
	}

	/** The march of the volumetric clouds over the rounded shell of the cube. The length is how far it marches from the entry. */
	private static String patchCloudShell(String source, String length) {
		source = source.replace(
			"float threshold = clamp(abs(cloudAltitude - tracePos.y) / cloudStretch, 0.001, 0.999);",
			"float threshold = clamp(abs(cloudAltitude - cubismAlt(tracePos)) / cloudStretch, 0.001, 0.999);");
		// Over the cube the band of the clouds is a rounded shell. Step along the ray to it by the gap to the band,
		// which never steps over it.
		source = replaceBetween(source,
			"    float lowerPlaneDistance  = (lowerPlaneAltitude - cameraPos.y) / nPlayerPos.y;",
			"    float planeDistanceDif = maxPlaneDistance - minPlaneDistance;\n",
			original -> """
				    float minPlaneDistance;
				    float planeDistanceDif;
				    // Under the sea the ray is in the planet. A band set lower than the sea, or a camera under it, moves that down.
				    float cubismFloor = min(min(oceanAltitude, float(cloudAltitude) - cloudStretch), cubismAlt(cameraPos));
				    // The planet mesh, which draws from orbit where the terrain does not, writes no depth. The march stops at it.
				    float cubismStop = distanceThreshold;
				    if (cubism_active != 0) {
				        if (cubism_interplanetary != 0) return vec4(0.0);
				        nPlayerPos = normalize(mat3(cubism_cubeFromFeet) * nPlayerPos);
				        #ifdef CUBISM_PLANET
				            if (cubismSpace() > 0.0) cubismStop = cubismPlanetHit(cameraPos, nPlayerPos, distanceThreshold);
				        #endif
				        float cubismT = cubismBandEntry(cameraPos, nPlayerPos, 0.0, float(cloudAltitude), cubismFloor, cubismStop, 160);
				        if (cubismT < 0.0) return vec4(0.0);
				        minPlaneDistance = cubismT;
				        planeDistanceDif = LENGTH;
				    } else {
				""".replace("LENGTH", length) + original.replace("    float minPlaneDistance = ", "    minPlaneDistance = ")
					.replace("    float planeDistanceDif = ", "    planeDistanceDif = ") + "    }\n");
		source = source.replace(
			"    tracePos.y -= traceAdd.y;\n",
			"    if (cubism_active != 0) tracePos -= traceAdd; else tracePos.y -= traceAdd.y;\n");
		// The haze and the end of the march read the distance on the ground. A ray that bends over an edge covers little of it
		// while it travels far, so on the cube they read the true distance.
		source = source.replace("float lTracePosXZ = length(cloudPlayerPos.xz);", "float lTracePosXZ = cubism_active != 0 ? lTracePos : length(cloudPlayerPos.xz);");
		source = source.replace("if (lTracePosXZ > distanceThreshold) break;", "if (lTracePosXZ > distanceThreshold || (cubism_active != 0 && lTracePos > cubismStop)) break;");
		return source.replace(
			"float cloudShading = 1.0 - (higherPlaneAltitude - tracePos.y) / cloudTallness;",
			"float cloudShading = 1.0 - (higherPlaneAltitude - cubismAlt(tracePos)) / cloudTallness;");
	}

	private static String patchUnboundClouds(String source) {
		// The march stops where the ray leaves the band. A ray can follow the shell around an edge onto the next face, so no
		// estimate of the length from the slope at the entry holds.
		source = patchCloudShell(source, "max(distanceThreshold - cubismT, 0.0)");
		// The low cloud quality reads a flat map of noise.
		source = source.replace("noise += texture2DLod(noisetex, tracePosM.xz - vec2(0.0, wind), 0.0).b * currentPersist;",
			"noise += texture2DLod(noisetex, cubismPlanar(tracePosM, tracePos).xz - vec2(0.0, wind), 0.0).b * currentPersist;")
			.replace("const float cloudTallness = cloudStretch * 2.0;\n", "const float cloudTallness = cloudStretch * 2.0;\n" + CLOUD_PLANE);
		// The closed area check reads the shadow map at points far from the camera. On the cube the body of the planet shades
		// the far side from the sun, so the check would remove the clouds there.
		source = source.replace("if (shadowLength < lTracePos)", "if (cubism_active == 0 && shadowLength < lTracePos)");
		source = source.replace(
			"float aboveClouds = clamp01((cameraPos.y - lowerPlaneAltitude) * 0.01);",
			"float aboveClouds = clamp01((cubismAlt(cameraPos) - lowerPlaneAltitude) * 0.01);");
		source = source.replace(
			"if (abs(tracePos.y - cloudAltitude) > cloudStretch) break;",
			"if (abs(cubismAlt(tracePos) - cloudAltitude) > cloudStretch) {\n    if (cubism_active == 0) break;\n    // Over the edge of the cube the ray can come back into the shell farther on, so look for the next entry.\n    float cubismT2 = cubismBandEntry(cameraPos, nPlayerPos, length(tracePos - cameraPos), float(cloudAltitude), cubismFloor, cubismStop, 64);\n    if (cubismT2 < 0.0) break;\n    // The offset by the dither of each pixel keeps the slices of neighbouring pixels apart, as at the first entry.\n    tracePos = cameraPos + (cubismT2 + stepMult * (dither - 1.0)) * nPlayerPos;\n}\n");
		// The light at the place of each cloud, and in orbit no fade toward the sky, which is black there.
		source = source.replace(
			"            vec3 colorSample = cloudAmbientColor * (0.4 + 0.6 * cloudShading) + cloudLightColor * cloudShading;\n",
			"            vec3 colorSample = cubismCloudColor(cloudAmbientColor * (0.4 + 0.6 * cloudShading) + cloudLightColor * cloudShading, tracePos, cloudShading);\n")
			.replace("            colorSample = mix(cloudSkyColor, colorSample, cloudFogFactor * 0.69);\n",
				"            colorSample = mix(cloudSkyColor, colorSample, mix(cloudFogFactor * 0.69, 1.0, cubismSpace()));\n");
		source = source.replace(
			"GetCloudNoise(tracePos, cloudAltitude, lTracePosXZ, cloudPlayerPos.y)",
			"GetCloudNoise(tracePos, cloudAltitude, lTracePosXZ, cubismAlt(tracePos) - cubismAlt(cameraPos))");
		return source;
	}

	/**
	 * Marches Complementary's volumetric Nether storm in canonical cube coordinates so the fog shell wraps the rounded
	 * Nether planet and stays identical across face crossings.
	 */
	private static String patchNetherStorm(String source) {
		source = source.replace(
			"    #ifndef LOW_QUALITY_NETHER_STORM\n",
			"""
			    vec3 cubismOrigin = cameraPosition;
			    #ifdef CUBISM
			        if (cubism_dhActive != 0) {
			            cubismOrigin = cubism_cubeFromFeet[3].xyz;
			            nPlayerPos = normalize(mat3(cubism_cubeFromFeet) * nPlayerPos);
			        }
			    #endif

			    #ifndef LOW_QUALITY_NETHER_STORM
			""");
		source = source.replace("vec3 tracePos = cameraPosition;", "vec3 tracePos = cubismOrigin;")
			.replace("vec3 tracedPlayerPos = tracePos - cameraPosition;", "vec3 tracedPlayerPos = tracePos - cubismOrigin;")
			.replace("    netherStorm.rgb *= netherColor * 3.0 * (1.0 - maxBlindnessDarkness);\n",
				"""
				    #ifdef NETHER
				        netherStorm.rgb *= netherColor * 3.0 * (1.0 - maxBlindnessDarkness);
				    #else
				        vec3 cubismStormTint = cubism_gasGiant > 0.5
				            ? mix(fogColor * 1.5, vec3(0.84, 0.44, 0.15), 0.60)
				            : fogColor * 1.45;
				        netherStorm.rgb *= cubismStormTint * (1.0 - maxBlindnessDarkness);
				    #endif
				""")
			.replace("    return netherStorm;\n",
				"""
				    #ifdef CUBISM
				        netherStorm.a *= 1.0 - cubismSpace();
				    #endif

				    return netherStorm;
				""");
		return source.replace(
			"""
			        tracePosM = tracePosM * vec3(2.0, 0.5, 2.0);

			        float traceAltitudeM = abs(tracePos.y - NETHER_STORM_LOWER_ALT);
			        if (tracePos.y < NETHER_STORM_LOWER_ALT) traceAltitudeM *= 10.0;
			""",
			"""
			        #ifdef CUBISM
			            if (cubism_dhActive != 0) {
			                vec3 cubismN = dot(tracePos, tracePos) > 1e-6 ? cubismNormal(tracePos) : vec3(0.0, 1.0, 0.0);
			                tracePosM = 2.0 * tracePosM - 1.5 * dot(tracePosM, cubismN) * cubismN;
			            } else {
			                tracePosM = tracePosM * vec3(2.0, 0.5, 2.0);
			            }
			            float cubismTraceAlt = cubism_dhActive != 0
			                ? cubism_centerY + cubism_core + length(max(abs(tracePos) - cubism_core, 0.0))
			                : tracePos.y;
			        #else
			            tracePosM = tracePosM * vec3(2.0, 0.5, 2.0);
			            float cubismTraceAlt = tracePos.y;
			        #endif

			        float traceAltitudeM = abs(cubismTraceAlt - NETHER_STORM_LOWER_ALT);
			        if (cubismTraceAlt < NETHER_STORM_LOWER_ALT) traceAltitudeM *= 10.0;
			""");
	}

	private static String replaceBetween(String source, String start, String end, java.util.function.UnaryOperator<String> edit) {
		int from = source.indexOf(start);
		int to = from < 0 ? -1 : source.indexOf(end, from);
		if (to < 0) {
			return source;
		}
		to += end.length();
		return source.substring(0, from) + edit.apply(source.substring(from, to)) + source.substring(to);
	}

	private static final Matrix4f DH_CUBE_FROM_FEET = new Matrix4f();

	private static Matrix4f cubeFromFeet() {
		if (CubeSky.active()) {
			return CubeSky.cubeFromFeet();
		}
		SeamLayout layout = SeamClient.layout;
		if (layout == null) {
			return CubeSky.cubeFromFeet();
		}
		net.minecraft.world.phys.Vec3 camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
		int face = layout.regionOfX(net.minecraft.util.Mth.floor(camera.x));
		int[] m = layout.rotation(face);
		DH_CUBE_FROM_FEET.identity();
		for (int row = 0; row < 3; row++) {
			for (int column = 0; column < 3; column++) {
				DH_CUBE_FROM_FEET.setRowColumn(row, column, m[row * 3 + column]);
			}
		}
		double x = camera.x - layout.offsetX(face) - 0.5;
		double y = camera.y - layout.centerY - 0.5;
		double z = camera.z - 0.5;
		DH_CUBE_FROM_FEET.setColumn(3, new org.joml.Vector4f(
			(float) (m[0] * x + m[1] * y + m[2] * z),
			(float) (m[3] * x + m[4] * y + m[5] * z),
			(float) (m[6] * x + m[7] * y + m[8] * z),
			1.0F
		));
		return DH_CUBE_FROM_FEET;
	}

	public static void addUniforms(UniformHolder uniforms) {
		uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "cubism_active", () -> CubeSky.active() && CubeSky.celestial() != null ? 1 : 0);
		uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "cubism_interplanetary", () -> CubeSky.interplanetary() ? 1 : 0);
		uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "cubism_dhActive", () -> SeamClient.layout != null && !CubeSky.interplanetary() ? 1 : 0);
		uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "cubism_coldFog", () -> {
			Minecraft mc = Minecraft.getInstance();
			return mc.level != null && dev.cubism.suits.EnvironmentHazardHandler.isCold(mc.level) && !CubeSky.interplanetary() ? 1.0F : 0.0F;
		});
		uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "cubism_gasGiant", () -> {
			Minecraft mc = Minecraft.getInstance();
			if (mc.level == null || CubeSky.interplanetary()) {
				return 0.0F;
			}
			var planet = dev.cubism.space.PlanetRegistry.byDimension(mc.level.dimension(), true);
			return planet != null && planet.gasGiant() ? 1.0F : 0.0F;
		});
		uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "cubism_dhLimit", () -> SeamClient.layout != null ? (float) (SeamClient.layout.radius + SeamClient.layout.openHeight) : 0.0F);
		uniforms.uniform3f(UniformUpdateFrequency.PER_FRAME, "cubism_sunPosition", () -> {
			Matrix3f celestial = CubeSky.celestial();
			Vector3f sun = celestial == null ? new Vector3f(0.0F, 100.0F, 0.0F) : celestial.getColumn(1, new Vector3f()).mul(100.0F);
			return new Matrix4f(CapturedRenderingState.INSTANCE.getGbufferModelView()).transformDirection(sun);
		});
		uniforms.uniform3f(UniformUpdateFrequency.PER_FRAME, "cubism_upPosition",
			() -> new Matrix4f(CapturedRenderingState.INSTANCE.getGbufferModelView()).transformDirection(new Vector3f(CubeSky.surfaceUp())));
		uniforms.uniformMatrix(UniformUpdateFrequency.PER_FRAME, "cubism_cubeFromFeet", CubeShaderPatch::cubeFromFeet);
		uniforms.uniformMatrix(UniformUpdateFrequency.PER_FRAME, "cubism_cubeFromView", () -> {
			// View to feet is the transpose of the rotation of the model view. Its translation is only view bobbing.
			Matrix4f feetFromView = new Matrix4f().set3x3(new Matrix4f(CapturedRenderingState.INSTANCE.getGbufferModelView())).transpose3x3();
			return new Matrix4f(cubeFromFeet()).mul(feetFromView);
		});
		uniforms.uniformMatrix(UniformUpdateFrequency.PER_FRAME, "cubism_celestialFrameMat4", () -> {
			Matrix3f viewToStorage = new Matrix3f().set(new Matrix4f(CapturedRenderingState.INSTANCE.getGbufferModelView())).transpose();
			if (CubeSky.interplanetary()) {
				return new Matrix4f(viewToStorage);
			}
			Matrix3f starRot = CubeSky.starRotation();
			if (starRot != null) {
				// starRot maps Solar -> CameraFace; its transpose maps CameraFace -> Solar so stars stay fixed in space.
				return new Matrix4f(new Matrix3f(starRot).transpose().mul(viewToStorage));
			}
			Matrix3f celestial = CubeSky.celestial();
			Matrix3f rows = celestial == null ? new Matrix3f() : new Matrix3f(celestial).transpose();
			Vector3f axis = rows.getRow(2, new Vector3f());
			Vector3f sun = rows.getRow(1, new Vector3f());
			rows.setRow(1, axis).setRow(2, sun);
			return new Matrix4f(rows.mul(viewToStorage));
		});
		uniforms.uniformMatrix(UniformUpdateFrequency.PER_FRAME, "cubism_viewToFeetMat4",
			() -> new Matrix4f(new Matrix3f().set(new Matrix4f(CapturedRenderingState.INSTANCE.getGbufferModelView())).transpose()));
		uniforms.uniform3f(UniformUpdateFrequency.PER_FRAME, "cubism_shadowLight", () -> {
			// The light that the shadow map is cast from, as IrisShadowMatricesMixin picks it.
			Matrix3f celestial = CubeSky.celestial();
			if (celestial == null) {
				return new Vector3f(0.0F, 1.0F, 0.0F);
			}
			Vector3f light = celestial.getColumn(1, new Vector3f()).mul(CubeSky.shadowLightSign());
			return new Matrix4f(CapturedRenderingState.INSTANCE.getGbufferModelView()).transformDirection(light);
		});
		// IrisFaceUniforms writes the turn of a folded face while it draws, and puts the identity back.
		Matrix4f identity = new Matrix4f();
		uniforms.uniformMatrix(UniformUpdateFrequency.PER_FRAME, "cubism_faceTurnMat4", () -> identity);
		uniforms.uniformMatrix(UniformUpdateFrequency.PER_FRAME, "cubism_crossTurnMat4", () -> new Matrix4f(FrameCrossing.backTurn()));
		uniforms.uniform3f(UniformUpdateFrequency.PER_FRAME, "cubism_daySkyColor", () -> new Vector3f(CubeSky.daySky()));
		// The turn of each face into the frame of the camera face, for the program of Voxy, which takes no arrays and no 3 by 3 matrices.
		for (int face = 0; face < SeamLayout.FACES.length; face++) {
			int f = face;
			uniforms.uniformMatrix(UniformUpdateFrequency.PER_FRAME, "cubism_voxyTurn" + f, () -> {
				SeamLayout layout = SeamClient.layout;
				if (layout == null) {
					return identity;
				}
				int camFace = layout.regionOfX(net.minecraft.util.Mth.floor(Minecraft.getInstance().gameRenderer.getMainCamera().getPosition().x));
				int[] m = layout.motion(f, camFace);
				return new Matrix4f(m[0], m[3], m[6], 0, m[1], m[4], m[7], 0, m[2], m[5], m[8], 0, m[9], m[10], m[11], 1);
			});
		}
		uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "cubism_core",
			() -> CubeSky.active() ? CubeSky.core() : SeamClient.layout != null ? Math.max(0.0F, SeamClient.layout.radius - SeamClient.layout.edgeRounding()) : 0.0F);
		uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "cubism_centerY",
			() -> CubeSky.active() ? CubeSky.centerY() : SeamClient.layout != null ? (float) SeamClient.layout.centerY : 0.0F);
		uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "cubism_orbit", CubeSky::orbit);
		uniforms.uniform3f(UniformUpdateFrequency.PER_FRAME, "cubism_spaceSun", () -> new Vector3f(CubeSky.sun()));
		uniforms.uniform3f(UniformUpdateFrequency.PER_FRAME, "cubism_spaceCam", () -> new Vector3f(CubeSky.interplanetaryCam()));
		uniforms.uniform3f(UniformUpdateFrequency.PER_FRAME, "cubism_planetCenter", CubeSky::closestPlanetCenter);
		uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "cubism_planetRadius", CubeSky::closestPlanetRadius);
		uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "cubism_spaceRimStrength", () -> dev.cubism.client.ClientConfig.spaceRimLightStrength);
		uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "cubism_mcFar", () -> Minecraft.getInstance().gameRenderer.getDepthFar());
	}
}
