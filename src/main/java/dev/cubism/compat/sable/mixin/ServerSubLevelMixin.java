package dev.cubism.compat.sable.mixin;

import dev.cubism.compat.sable.CubismSubLevelGravity;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Stores the previous substep's local-up direction on each {@link ServerSubLevel}. */
@Mixin(value = ServerSubLevel.class, remap = false)
public abstract class ServerSubLevelMixin implements CubismSubLevelGravity {
	@Unique private final Vector3d cubism$prevLocalUp = new Vector3d();
	@Unique private final Vector3d cubism$prevTransportOmega = new Vector3d();
	@Unique private boolean cubism$hasPrevLocalUp;

	@Override
	public boolean cubism$hasPrevLocalUp() {
		return this.cubism$hasPrevLocalUp;
	}

	@Override
	public Vector3d cubism$prevLocalUp() {
		return this.cubism$prevLocalUp;
	}

	@Override
	public void cubism$setPrevLocalUp(double x, double y, double z) {
		this.cubism$prevLocalUp.set(x, y, z);
		this.cubism$hasPrevLocalUp = true;
	}

	@Override
	public void cubism$clearPrevLocalUp() {
		this.cubism$hasPrevLocalUp = false;
	}

	@Override
	public Vector3d cubism$prevTransportOmega() {
		return this.cubism$prevTransportOmega;
	}
}
