package dev.cubism.client;

import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamCrossing;
import dev.cubism.seam.SeamInteraction;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Minecarts that go from the rail before an edge to the rail across it, where no rail is under them. A cart of the old
 * physics eases there and points along its way, as on a slope: vanilla drew it flat in the frame of the new face. A cart
 * of the experimental physics crosses on the client when it gets to the diagonal, see {@link #crossWhenThere}.
 */
public final class CrossingCarts {
	/**
	 * An entity that crossed on the server, carried into the new region: where it was, its old position, and for a
	 * cart of the old physics the way along the rail it left, turned (see {@link #easing}).
	 */
	public record Carried(Vec3 position, Vec3 old, @Nullable Vec3 railWay) {}

	/** The carts that crossed, with the tick of the crossing and the last pose, yaw and pitch. */
	private static final Map<AbstractMinecart, Easing> EASING = new WeakHashMap<>();
	/**
	 * A crossing cart that finds no rail in this many ticks is off the track, and is drawn as vanilla draws it. It coasts
	 * for as long. A slow cart takes about 3 s over the gap at an edge, and at 2 s it went flat on the way.
	 */
	private static final int MAX_TICKS = 200;
	/** A crossing cart moves on by its last step for at most this many ticks without an update of the server. */
	private static final int MAX_COAST = 2;

	/** The client draws a cart about three ticks behind the server, and some more after a slow update. */
	private static final int MAX_HELD_TICKS = 40;

	/** A crossing from region {@code from} to {@code to}. One that does not get there in {@link #MAX_HELD_TICKS} crosses where it is. */
	private record Held(int from, int to, int since) {}

	/** Carts of the experimental physics that crossed on the server and not yet here, see {@link #crossWhenThere}. */
	private static final Map<AbstractMinecart, Held> HELD = new WeakHashMap<>();
	/** Carts of the experimental physics that crossed here and have not found a rail since, with the tick of the crossing. */
	private static final Map<AbstractMinecart, Integer> OVER_GAP = new WeakHashMap<>();

	private CrossingCarts() {}

	/**
	 * Whether a cart of the experimental physics is on its way over the gap at an edge, where it has no rail. Vanilla
	 * stops the sound of such a cart off its rail, and takes the speed of the sound from the horizontal move, which is
	 * none where the cart goes straight up or down: the sound cut out at each crossing.
	 */
	public static boolean overGap(AbstractMinecart cart) {
		if (HELD.containsKey(cart)) {
			return true;
		}
		Integer since = OVER_GAP.get(cart);
		if (since == null) {
			return false;
		}
		if (cart.isOnRails() || cart.tickCount - since > MAX_HELD_TICKS) {
			OVER_GAP.remove(cart);
			return false;
		}
		return true;
	}

	/**
	 * Holds the crossing of a cart of the experimental physics from region {@code from} to {@code to}. A crossing back
	 * before the cart got there cancels the held one.
	 */
	public static void holdCrossing(AbstractMinecart cart, int from, int to) {
		Held held = HELD.get(cart);
		if (held == null) {
			HELD.put(cart, new Held(from, to, cart.tickCount));
		} else if (held.from == to && held.to == from) {
			HELD.remove(cart);
		}
	}

	/** The face motion from the region a held cart goes to back to the one it is in, or null when it is not held. */
	public static int @Nullable [] heldMotionBack(AbstractMinecart cart, SeamLayout layout) {
		Held held = HELD.get(cart);
		return held == null ? null : layout.motion(held.to, held.from);
	}

	/**
	 * Where a cart of the experimental physics, or one who rides it, is drawn in addition to vanilla, or null. A
	 * crossing turns the cart about the middle of its box, as on the server, and vanilla hangs the model below that
	 * middle along the up of the face. That up turns by 90 degrees at the diagonal, so the model and its rider jumped
	 * half a block back along the way at each crossing. Over the curve of an edge the model hangs along the up of the
	 * curve instead, which is the same in both regions at the diagonal and the up of the face where the face is flat.
	 */
	public static @Nullable Vec3 curveOffset(Entity entity, float partialTicks) {
		return null;
	}

	public static void crossWhenThere(AbstractMinecart cart) {
		HELD.remove(cart);
	}

	private static final class Easing {
		private final int since;
		private float yRot = Float.NaN;
		private float xRot;
		private Vec3 step = Vec3.ZERO;
		private int coasted;
		private Vec3 beforeCoast = Vec3.ZERO;
		/** The cart went back to where it stopped, and coasts again only after an update of the server. */
		private boolean stopped;
		private boolean onRail;
		/** The unit way that the pose points along, or null before the first. */
		private @Nullable Vec3 way;

		private Easing(int since) {
			this.since = since;
		}

		/** Vanilla points a cart on a rail the same, by its unit way. */
		private void point(Vec3 way) {
			this.way = way;
			this.yRot = (float) Math.toDegrees(Math.atan2(way.z, way.x));
			// Vanilla takes atan(y) * 73, which is close to the true angle up to the 45 degrees of a rail and stops at 57.
			// Over the curve the way gets upright, and a cart there lay 33 degrees off the face it was on.
			this.xRot = (float) Math.toDegrees(Math.asin(Mth.clamp(way.y, -1.0, 1.0)));
		}
	}

	/** Starts the pose of a crossing cart along {@code way}, the rail it left turned into the new region, if known. */
	public static void easing(AbstractMinecart cart, @Nullable Vec3 way) {
		Easing easing = new Easing(cart.tickCount);
		if (way != null && way.lengthSqr() >= 1.0E-6) {
			easing.point(way.normalize());
		}
		EASING.put(cart, easing);
	}

	public static void coast(AbstractMinecart cart) {
		Easing easing = EASING.get(cart);
		if (easing != null && cart.tickCount - easing.since > MAX_TICKS) {
			EASING.remove(cart);
		}
	}

	/** Points a cart that crossed, until it is on a rail again, along its way; vanilla tilts it on a rail the same. */
	public static void pose(AbstractMinecart cart) {
		Easing easing = EASING.get(cart);
		if (easing == null) {
			return;
		}
		easing.onRail |= net.minecraft.world.level.block.BaseRailBlock.isRail(cart.level().getBlockState(cart.blockPosition()));
		if (easing.onRail || cart.tickCount - easing.since > MAX_TICKS) {
			return;
		}
		Vec3 way = cart.position().subtract(new Vec3(cart.xo, cart.yo, cart.zo));
		if (way.lengthSqr() >= 1.0E-6) {
			way = way.normalize();
			if (easing.way != null && way.dot(easing.way) < 0.0) {
				way = way.scale(-1.0);
			}
			easing.point(way);
		}
		if (!Float.isNaN(easing.yRot)) {
			cart.setYRot(easing.yRot);
			cart.setXRot(easing.xRot);
		}
	}
}
