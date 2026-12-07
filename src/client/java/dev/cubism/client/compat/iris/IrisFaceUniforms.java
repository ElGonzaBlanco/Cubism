package dev.cubism.client.compat.iris;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.nio.FloatBuffer;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL41C;

/**
 * Shader packs read the world through one frame per frame: the gbuffer and shadow model view matrices and the camera
 * position. A face drawn folded next to the camera face keeps its own up in its storage frame, but in the frame of the
 * camera face its ground faces sideways, and a pack lights it as a wall. While a folded face draws, the program of the
 * pack gets the matrices and camera position of that face, so its ground is up. View space does not change, so the sun,
 * the shadow lookup and the screen position stay the same. Only load this class when Iris is present.
 */
public final class IrisFaceUniforms {
	private static final String[] MATRICES = {"gbufferModelView", "gbufferPreviousModelView", "shadowModelView"};
	private static final String[] INVERSES = {"gbufferModelViewInverse", "shadowModelViewInverse"};
	private static final String[] POSITIONS = {"cameraPosition", "previousCameraPosition"};

	private static final FloatBuffer SCRATCH_FLOATS = BufferUtils.createFloatBuffer(16);
	private static final Matrix4f IDENTITY = new Matrix4f();
	private static final Matrix4f SCRATCH_TURN = new Matrix4f();
	private static final Matrix4f SCRATCH_MAT4 = new Matrix4f();
	private static final Matrix3f SCRATCH_TURN3 = new Matrix3f();
	private static final Matrix3f SCRATCH_MAT3 = new Matrix3f();

	/** The motion {@code s_camera = R s_face + t} of the face that draws, or null outside a folded face. */
	private static int @Nullable [] motion;
	/** Cached uniform locations per GL program (cleared on shader pack reload). */
	private static final Int2ObjectOpenHashMap<Saved> CACHE = new Int2ObjectOpenHashMap<>();
	/** Programs whose camera-face values were snapshotted and modified during the current draw pass. */
	private static final Int2ObjectOpenHashMap<Saved> ACTIVE = new Int2ObjectOpenHashMap<>();
	/** The program that Iris set up last, which stays bound until the pipeline changes. */
	private static int lastProgram = -1;

	private IrisFaceUniforms() {}

	public static int @Nullable [] activeMotion() {
		return motion;
	}

	/** Clears cached program uniform locations (called on shader pack reload). */
	public static void clearCache() {
		CACHE.clear();
		ACTIVE.clear();
		lastProgram = -1;
		motion = null;
	}

	private static @Nullable Saved acquire(int program) {
		if (program <= 0 || !GL20C.glIsProgram(program)) {
			return null;
		}
		Saved saved = ACTIVE.get(program);
		if (saved == null) {
			saved = CACHE.computeIfAbsent(program, Saved::new);
			saved.snapshot();
			ACTIVE.put(program, saved);
		}
		return saved;
	}

	public static void beginFace(int[] faceMotion) {
		if (!CubeShaderPatch.packInUse()) {
			return;
		}
		motion = faceMotion;
		// The backend binds a pipeline, and Iris sets up its program, only when the pipeline changes. Sodium draws the
		// camera face first, and the translucent pass of every face uses the same pipeline, so no setup runs for the
		// folded faces after it. The values go straight into the program that is bound and every one set up so far.
		if (lastProgram > 0) {
			acquire(lastProgram);
		}
		for (Saved saved : ACTIVE.values()) {
			saved.apply(faceMotion);
		}
	}

	public static void endFaces() {
		motion = null;
		for (Saved saved : ACTIVE.values()) {
			saved.restore();
		}
		ACTIVE.clear();
		lastProgram = -1;
	}

	/** Iris sets up the program for every draw, so this runs after Iris has written the values of the camera face. */
	public static void onSetup(int program) {
		if (!CubeShaderPatch.packInUse()) {
			return;
		}
		lastProgram = program;
		int[] m = motion;
		if (m != null) {
			Saved saved = acquire(program);
			if (saved != null) {
				saved.apply(m);
			}
		}
	}

	private static final class Saved {
		private final int program;
		private final int[] matrixAt = new int[MATRICES.length];
		private final Matrix4f[] matrices = new Matrix4f[MATRICES.length];
		private final int[] inverseAt = new int[INVERSES.length];
		private final Matrix4f[] inverses = new Matrix4f[INVERSES.length];
		private final int normalAt;
		private final @Nullable Matrix3f normalMatrix;
		private final int faceTurnAt;
		private final int[] positionAt = new int[POSITIONS.length];
		private final float[][] positions = new float[POSITIONS.length][3];

		Saved(int program) {
			this.program = program;
			for (int i = 0; i < MATRICES.length; i++) {
				this.matrixAt[i] = GL20C.glGetUniformLocation(program, MATRICES[i]);
				if (this.matrixAt[i] >= 0) {
					this.matrices[i] = new Matrix4f();
				}
			}
			for (int i = 0; i < INVERSES.length; i++) {
				this.inverseAt[i] = GL20C.glGetUniformLocation(program, INVERSES[i]);
				if (this.inverseAt[i] >= 0) {
					this.inverses[i] = new Matrix4f();
				}
			}
			this.normalAt = GL20C.glGetUniformLocation(program, "iris_NormalMat");
			this.normalMatrix = this.normalAt >= 0 ? new Matrix3f() : null;
			// The patched pack lays out its voxel volumes in the frame of the camera face with it. Iris keeps it at the identity.
			this.faceTurnAt = GL20C.glGetUniformLocation(program, "cubism_faceTurnMat4");
			for (int i = 0; i < POSITIONS.length; i++) {
				this.positionAt[i] = GL20C.glGetUniformLocation(program, POSITIONS[i]);
			}
		}

		void snapshot() {
			for (int i = 0; i < MATRICES.length; i++) {
				if (this.matrices[i] != null) {
					SCRATCH_FLOATS.clear();
					GL20C.glGetUniformfv(this.program, this.matrixAt[i], SCRATCH_FLOATS);
					this.matrices[i].set(SCRATCH_FLOATS);
				}
			}
			for (int i = 0; i < INVERSES.length; i++) {
				if (this.inverses[i] != null) {
					SCRATCH_FLOATS.clear();
					GL20C.glGetUniformfv(this.program, this.inverseAt[i], SCRATCH_FLOATS);
					this.inverses[i].set(SCRATCH_FLOATS);
				}
			}
			if (this.normalMatrix != null) {
				SCRATCH_FLOATS.clear();
				GL20C.glGetUniformfv(this.program, this.normalAt, SCRATCH_FLOATS);
				this.normalMatrix.set(SCRATCH_FLOATS);
			}
			for (int i = 0; i < POSITIONS.length; i++) {
				if (this.positionAt[i] >= 0) {
					SCRATCH_FLOATS.clear();
					GL20C.glGetUniformfv(this.program, this.positionAt[i], SCRATCH_FLOATS);
					SCRATCH_FLOATS.get(0, this.positions[i]);
				}
			}
		}

		void apply(int[] m) {
			// Columns of the turn are the columns of R, the same turn that folds the face into the camera face.
			SCRATCH_TURN.set(m[0], m[3], m[6], 0, m[1], m[4], m[7], 0, m[2], m[5], m[8], 0, 0, 0, 0, 1);
			for (int i = 0; i < MATRICES.length; i++) {
				if (this.matrices[i] != null) {
					this.writeMatrix(this.matrixAt[i], SCRATCH_MAT4.set(this.matrices[i]).mul(SCRATCH_TURN));
				}
			}
			for (int i = 0; i < INVERSES.length; i++) {
				if (this.inverses[i] != null) {
					this.writeMatrix(this.inverseAt[i], SCRATCH_MAT4.set(SCRATCH_TURN).transpose().mul(this.inverses[i]));
				}
			}
			if (this.normalMatrix != null) {
				// The program takes the normal matrix from the camera face, as it does not read the matrix of the draw.
				SCRATCH_TURN3.set(SCRATCH_TURN);
				this.writeNormal(SCRATCH_MAT3.set(this.normalMatrix).mul(SCRATCH_TURN3));
			}
			if (this.faceTurnAt >= 0) {
				this.writeMatrix(this.faceTurnAt, SCRATCH_TURN);
			}
			for (int i = 0; i < POSITIONS.length; i++) {
				if (this.positionAt[i] >= 0) {
					float[] p = this.positions[i];
					float x = p[0] - m[9], y = p[1] - m[10], z = p[2] - m[11];
					GL41C.glProgramUniform3f(this.program, this.positionAt[i],
						m[0] * x + m[3] * y + m[6] * z, m[1] * x + m[4] * y + m[7] * z, m[2] * x + m[5] * y + m[8] * z);
				}
			}
		}

		void restore() {
			if (this.normalMatrix != null) {
				this.writeNormal(this.normalMatrix);
			}
			if (this.faceTurnAt >= 0) {
				this.writeMatrix(this.faceTurnAt, IDENTITY);
			}
			for (int i = 0; i < MATRICES.length; i++) {
				if (this.matrices[i] != null) {
					this.writeMatrix(this.matrixAt[i], this.matrices[i]);
				}
			}
			for (int i = 0; i < INVERSES.length; i++) {
				if (this.inverses[i] != null) {
					this.writeMatrix(this.inverseAt[i], this.inverses[i]);
				}
			}
			for (int i = 0; i < POSITIONS.length; i++) {
				if (this.positionAt[i] >= 0) {
					float[] p = this.positions[i];
					GL41C.glProgramUniform3f(this.program, this.positionAt[i], p[0], p[1], p[2]);
				}
			}
		}

		private void writeNormal(Matrix3f value) {
			this.writeMatrix3(this.normalAt, value);
		}

		private void writeMatrix3(int location, Matrix3f value) {
			SCRATCH_FLOATS.clear();
			value.get(SCRATCH_FLOATS);
			GL41C.glProgramUniformMatrix3fv(this.program, location, false, SCRATCH_FLOATS);
		}

		private void writeMatrix(int location, Matrix4f value) {
			SCRATCH_FLOATS.clear();
			value.get(SCRATCH_FLOATS);
			GL41C.glProgramUniformMatrix4fv(this.program, location, false, SCRATCH_FLOATS);
		}
	}
}
