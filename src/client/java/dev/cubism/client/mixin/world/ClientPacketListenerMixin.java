package dev.cubism.client.mixin.world;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.cubism.client.CrossingCarts;
import dev.cubism.client.CubeFlight;
import dev.cubism.client.debug.LoadTraceClient;
import dev.cubism.debug.LoadTrace;
import dev.cubism.seam.SeamCrossing;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.phys.Vec3;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A move across a seam is too far to interpolate, so vanilla puts the old position on the new one. The entity then
 * stands still until the next tick, a skip of a frame or two. Here the old position goes through the same face
 * motion, and the entity moves on smoothly in the new region.
 */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {
	/** A seam crossing moves the entity less than this far from where the face motion puts it, in blocks. */
	@Unique private static final double MAX_CROSSING_JUMP = 8.0;

	@Inject(method = "handleLogin", at = @At("TAIL"))
	private void cubism$traceLogin(CallbackInfo ci) {
		LoadTrace.event("client: login packet handled");
	}

	@Inject(method = "handleRespawn", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/util/thread/BlockableEventLoop;)V", shift = At.Shift.AFTER))
	private void cubism$detectOrbitalSwap(net.minecraft.network.protocol.game.ClientboundRespawnPacket packet, CallbackInfo ci) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level != null && dev.cubism.client.SeamlessSpaceTransition.isOrbitalSwap(mc.level.dimension(), packet.commonPlayerSpawnInfo().dimension())) {
			dev.cubism.client.SeamlessSpaceTransition.begin();
		}
	}

	/** Vanilla runs the handler again on the main thread. The first run, on the network thread, does not reach the end. */
	@Inject(method = "handleLevelChunkWithLight", at = @At("TAIL"))
	private void cubism$countChunk(CallbackInfo ci) {
		LoadTraceClient.CHUNK_PACKETS.incrementAndGet();
	}

	@Inject(method = "handleMovePlayer", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/util/thread/BlockableEventLoop;)V", shift = At.Shift.AFTER))
	private void cubism$traceMovePlayer(net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket packet, CallbackInfo ci) {
		if (LoadTrace.active()) {
			LoadTrace.event("client: player position packet " + packet.getX() + "," + packet.getY() + "," + packet.getZ() + " passenger=" + net.minecraft.client.Minecraft.getInstance().player.isPassenger());
		}
	}

	@Inject(method = "handleTeleportEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/util/thread/BlockableEventLoop;)V", shift = At.Shift.AFTER))
	private void cubism$traceTeleportEntity(net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket packet, CallbackInfo ci) {
		if (LoadTrace.active()) {
			LoadTrace.event("client: teleport entity " + packet.getId() + " to " + packet.getX() + "," + packet.getY() + "," + packet.getZ());
		}
	}

	@WrapOperation(method = "handleMovePlayer", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;setPos(DDD)V"))
	private void cubism$carryOldPositionOnMove(
		net.minecraft.world.entity.player.Player player, double x, double y, double z, Operation<Void> original
	) {
		Vec3 before = player.position();
		Vec3 oldBefore = new Vec3(player.xo, player.yo, player.zo);
		original.call(player, x, y, z);
		CrossingCarts.Carried carried = cubism$carried(player, before, player.position(), oldBefore);
		if (carried != null) {
			cubism$easeFrom(player, carried, player.getYRot(), player.getXRot(), false);
		}
		if (player instanceof LocalPlayer lp && !lp.isPassenger()) {
			SeamLayout layout = SeamLayout.of(player.level());
			int[] m = layout == null ? null : SeamInteraction.regionMotion(layout, before.x, before.z, player.getX(), player.getZ());
			if (m != null) {
				CubeFlight.crossedByPacket(lp, m);
			}
		}
	}

	@WrapOperation(method = "handleTeleportEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;lerpTo(DDDFFI)V"))
	private void cubism$carryTeleportEntity(
		Entity entity, double x, double y, double z, float yRot, float xRot, int steps, Operation<Void> original
	) {
		Vec3 before = entity.position();
		Vec3 oldBefore = new Vec3(entity.xo, entity.yo, entity.zo);
		CrossingCarts.Carried carried = cubism$carried(entity, before, new Vec3(x, y, z), oldBefore);
		if (carried != null) {
			cubism$easeFrom(entity, carried, yRot, xRot, false);
		}
		original.call(entity, x, y, z, yRot, xRot, steps);
	}

	/**
	 * Puts an entity back where it was, carried into the new region, and eases it to where the server put it, as vanilla
	 * eases an ordinary move. A minecart goes from the rail before an edge to the rail across it, a block or two along
	 * the curve, and its client lags behind the server: the snap moved the rider and turned the edge camera at once.
	 */
	@Unique
	private static void cubism$easeFrom(Entity entity, CrossingCarts.Carried carried, float yRot, float xRot, boolean startLerp) {
		if (entity == Minecraft.getInstance().player || entity.isControlledByLocalInstance()) {
			entity.xo = carried.old().x;
			entity.yo = carried.old().y;
			entity.zo = carried.old().z;
			entity.xOld = carried.old().x;
			entity.yOld = carried.old().y;
			entity.zOld = carried.old().z;
			entity.yRotO = yRot;
			entity.xRotO = xRot;
			return;
		}
		Vec3 target = entity.position();
		entity.setPos(carried.position());
		entity.xo = carried.old().x;
		entity.yo = carried.old().y;
		entity.zo = carried.old().z;
		entity.yRotO = yRot;
		entity.xRotO = xRot;
		if (entity instanceof AbstractMinecart cart) {
			CrossingCarts.easing(cart, carried.railWay());
		}
		if (startLerp) {
			entity.lerpTo(target.x, target.y, target.z, entity.getYRot(), entity.getXRot(), 3);
		}
	}

	/**
	 * The server turns the look of a rider, but the client ignores the position and look the server sends a player who
	 * rides. The rider then kept the look and the last positions of the old region: the view turned 90 degrees at once
	 * and the camera went through the void between the regions for a tick.
	 */
	@Unique
	private static void cubism$carryRider(Entity vehicle, int from, int to, double pivotY) {
		LocalPlayer player = Minecraft.getInstance().player;
		if (player != null && vehicle.hasIndirectPassenger(player)) {
			CubeFlight.carriedAcross(player, from, to, pivotY);
		}
	}

	// shortcut: 1.21.1 handleMovePlayer uses absMoveTo instead of setOldPosAndRot().

	@Unique
	private static CrossingCarts.@Nullable Carried cubism$carried(Entity entity, Vec3 before, Vec3 target, Vec3 oldBefore) {
		SeamLayout layout = SeamLayout.of(entity.level());
		int[] m = layout == null ? null : SeamInteraction.regionMotion(layout, before.x, before.z, target.x, target.z);
		if (m != null) {
			cubism$carryRider(entity, SeamInteraction.regionFace(layout, before.x, before.z), SeamInteraction.regionFace(layout, target.x, target.z), before.y + entity.getBbHeight() / 2.0);
		}
		double maxSqr = MAX_CROSSING_JUMP * MAX_CROSSING_JUMP;
		// A new entity has no old position yet: it is at the origin.
		double halfHeight = entity.getBbHeight() / 2.0;
		Vec3 turned = m == null ? null : SeamInteraction.move(m, before.add(0.0, halfHeight, 0.0)).subtract(0.0, halfHeight, 0.0);
		if (turned == null || turned.distanceToSqr(target) > maxSqr || oldBefore.distanceToSqr(before) > maxSqr) {
			return null;
		}
		Vec3 turnedOld = SeamInteraction.move(m, oldBefore.add(0.0, halfHeight, 0.0)).subtract(0.0, halfHeight, 0.0);
		return new CrossingCarts.Carried(turned, turnedOld, cubism$turnedRail(m, entity, before));
	}

	/**
	 * The way along the rail that a cart of the old physics left, turned into the new region, or null. The cart stands
	 * still for a few ticks after a crossing while the client waits for the server, and without a way it drew flat.
	 */
	@Unique
	private static @Nullable Vec3 cubism$turnedRail(int[] m, Entity entity, Vec3 before) {
		if (!(entity instanceof AbstractMinecart cart)) {
			return null;
		}
		// The way of vanilla, from the front to the back, but by the shape: a point 0.3 blocks along can be past the rail.
		BlockPos pos = BlockPos.containing(before);
		BlockState state = cart.level().getBlockState(pos.below()).is(BlockTags.RAILS) ? cart.level().getBlockState(pos.below()) : cart.level().getBlockState(pos);
		if (!BaseRailBlock.isRail(state)) {
			return null;
		}
		return SeamInteraction.rotate(m, SeamCrossing.railWay(SeamCrossing.railShape(state)));
	}
}
