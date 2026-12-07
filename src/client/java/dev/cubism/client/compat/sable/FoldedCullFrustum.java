package dev.cubism.client.compat.sable;

import foundry.veil.api.client.render.CullFrustum;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector4fc;

/**
 * Wraps the primary camera's Veil {@link CullFrustum} so sublevel AABBs in a secondary face are folded into the primary frame.
 */
public final class FoldedCullFrustum implements CullFrustum {
	private final CullFrustum real;
	private final int[] m;
	private final Vector3d foldedPos;
	private final Vector3f foldedView;

	public FoldedCullFrustum(CullFrustum real, int[] motion) {
		this.real = real;
		this.m = motion;
		Vector3dc p = real.getPosition();
		double dx = p.x() - motion[9], dy = p.y() - motion[10], dz = p.z() - motion[11];
		this.foldedPos = new Vector3d(
			motion[0] * dx + motion[3] * dy + motion[6] * dz,
			motion[1] * dx + motion[4] * dy + motion[7] * dz,
			motion[2] * dx + motion[5] * dy + motion[8] * dz
		);
		Vector3fc v = real.getViewVector();
		this.foldedView = new Vector3f(
			motion[0] * v.x() + motion[3] * v.y() + motion[6] * v.z(),
			motion[1] * v.x() + motion[4] * v.y() + motion[7] * v.z(),
			motion[2] * v.x() + motion[5] * v.y() + motion[8] * v.z()
		);
	}

	private double mx(double x, double y, double z) {
		return m[0] * x + m[1] * y + m[2] * z + m[9];
	}

	private double my(double x, double y, double z) {
		return m[3] * x + m[4] * y + m[5] * z + m[10];
	}

	private double mz(double x, double y, double z) {
		return m[6] * x + m[7] * y + m[8] * z + m[11];
	}

	@Override
	public boolean testPoint(double x, double y, double z) {
		return this.real.testPoint(mx(x, y, z), my(x, y, z), mz(x, y, z));
	}

	@Override
	public boolean testSphere(double x, double y, double z, float radius) {
		return this.real.testSphere(mx(x, y, z), my(x, y, z), mz(x, y, z), radius);
	}

	@Override
	public boolean testAab(AABB box) {
		return this.testAab(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
	}

	@Override
	public boolean testAab(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
		double ax = mx(minX, minY, minZ), ay = my(minX, minY, minZ), az = mz(minX, minY, minZ);
		double bx = mx(maxX, maxY, maxZ), by = my(maxX, maxY, maxZ), bz = mz(maxX, maxY, maxZ);
		return this.real.testAab(Math.min(ax, bx), Math.min(ay, by), Math.min(az, bz), Math.max(ax, bx), Math.max(ay, by), Math.max(az, bz));
	}

	@Override
	public boolean testPlaneXY(double minX, double minY, double maxX, double maxY) {
		return true;
	}

	@Override
	public boolean testPlaneXZ(double minX, double minZ, double maxX, double maxZ) {
		return true;
	}

	@Override
	public boolean testLineSegment(double x1, double y1, double z1, double x2, double y2, double z2) {
		return this.real.testLineSegment(mx(x1, y1, z1), my(x1, y1, z1), mz(x1, y1, z1), mx(x2, y2, z2), my(x2, y2, z2), mz(x2, y2, z2));
	}

	@Override
	public Vector4fc[] getPlanes() {
		return this.real.getPlanes();
	}

	@Override
	public Matrix4fc getModelViewProjectionMatrix() {
		return this.real.getModelViewProjectionMatrix();
	}

	@Override
	public Vector3fc getViewVector() {
		return this.foldedView;
	}

	@Override
	public Vector3dc getPosition() {
		return this.foldedPos;
	}

	@Override
	public Frustum toFrustum() {
		return this.real.toFrustum();
	}
}
