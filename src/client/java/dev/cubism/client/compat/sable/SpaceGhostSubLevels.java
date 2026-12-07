package dev.cubism.client.compat.sable;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.cubism.network.CubeNetworking;
import dev.cubism.space.PlanetRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.joml.Quaternionf;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Renders ghost snapshots of the closest planet's local {@code SPACE} contraptions while the player is in
 * {@code cubism:space}.
 */
public final class SpaceGhostSubLevels {
	private record GhostBlock(int dx, int dy, int dz, BlockState state) {}

	private static final class GhostContraption {
		final List<GhostBlock> blocks;
		final Vector3d prevPos = new Vector3d();
		final Vector3d currPos = new Vector3d();
		final Quaternionf prevRot = new Quaternionf();
		final Quaternionf currRot = new Quaternionf();

		GhostContraption(List<GhostBlock> blocks, double x, double y, double z, float qx, float qy, float qz, float qw) {
			this.blocks = blocks;
			this.prevPos.set(x, y, z);
			this.currPos.set(x, y, z);
			this.prevRot.set(qx, qy, qz, qw);
			this.currRot.set(qx, qy, qz, qw);
		}

		void updatePose(double x, double y, double z, float qx, float qy, float qz, float qw) {
			this.prevPos.set(this.currPos);
			this.prevRot.set(this.currRot);
			this.currPos.set(x, y, z);
			this.currRot.set(qx, qy, qz, qw);
		}
	}

	private static final Map<UUID, GhostContraption> GHOSTS = new ConcurrentHashMap<>();

	private SpaceGhostSubLevels() {}

	public static void clear() {
		GHOSTS.clear();
	}

	public static void handleSync(CubeNetworking.SpaceGhostSyncPayload payload) {
		int[] raw = payload.packedBlocks();
		List<GhostBlock> blocks = new ArrayList<>(raw.length / 4);
		for (int i = 0; i + 3 < raw.length; i += 4) {
			BlockState state = Block.stateById(raw[i + 3]);
			if (!state.isAir()) {
				blocks.add(new GhostBlock(raw[i], raw[i + 1], raw[i + 2], state));
			}
		}
		GHOSTS.put(payload.subLevelId(), new GhostContraption(
			blocks, payload.x(), payload.y(), payload.z(), payload.qx(), payload.qy(), payload.qz(), payload.qw()
		));
	}

	public static void handlePose(CubeNetworking.SpaceGhostPosePayload payload) {
		GhostContraption ghost = GHOSTS.get(payload.subLevelId());
		if (ghost != null) {
			ghost.updatePose(payload.x(), payload.y(), payload.z(), payload.qx(), payload.qy(), payload.qz(), payload.qw());
		}
	}

	public static void handleRemove(CubeNetworking.SpaceGhostRemovePayload payload) {
		GHOSTS.remove(payload.subLevelId());
	}

	public static void onRenderStage(RenderLevelStageEvent event) {
		if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES || GHOSTS.isEmpty()) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		if (!PlanetRegistry.isSpace(mc.level)) {
			return;
		}
		PoseStack poseStack = event.getPoseStack();
		Vec3 cam = event.getCamera().getPosition();
		float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(true);
		BlockRenderDispatcher dispatcher = mc.getBlockRenderer();
		MultiBufferSource.BufferSource bufferSource = mc.renderBuffers().bufferSource();

		Vector3d interpPos = new Vector3d();
		Quaternionf interpRot = new Quaternionf();
		for (GhostContraption ghost : GHOSTS.values()) {
			ghost.prevPos.lerp(ghost.currPos, partialTick, interpPos);
			ghost.prevRot.slerp(ghost.currRot, partialTick, interpRot);

			poseStack.pushPose();
			poseStack.translate(interpPos.x - cam.x, interpPos.y - cam.y, interpPos.z - cam.z);
			poseStack.mulPose(interpRot);
			for (GhostBlock block : ghost.blocks) {
				poseStack.pushPose();
				poseStack.translate(block.dx - 0.5, block.dy - 0.5, block.dz - 0.5);
				dispatcher.renderSingleBlock(
					block.state, poseStack, bufferSource, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, ModelData.EMPTY, null
				);
				poseStack.popPose();
			}
			poseStack.popPose();
		}
		bufferSource.endBatch();
	}
}
