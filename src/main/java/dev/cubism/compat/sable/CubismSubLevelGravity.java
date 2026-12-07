package dev.cubism.compat.sable;

import org.joml.Vector3d;

/** Tracks the previous physics-step local-up vector on a {@code ServerSubLevel} for parallel transport. */
public interface CubismSubLevelGravity {
	boolean cubism$hasPrevLocalUp();

	Vector3d cubism$prevLocalUp();

	void cubism$setPrevLocalUp(double x, double y, double z);

	void cubism$clearPrevLocalUp();

	Vector3d cubism$prevTransportOmega();
}
