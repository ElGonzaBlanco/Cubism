package dev.cubism.client.compat.sodium;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.cubism.client.SeamClient;
import dev.cubism.client.compat.iris.IrisFaceUniforms;
import dev.cubism.client.compat.iris.IrisLink;
import dev.cubism.client.compat.sodium.mixin.ViewportAccessor;
import dev.cubism.cube.SeamLayout;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.caffeinemc.mods.sodium.client.gl.device.CommandList;
import net.caffeinemc.mods.sodium.client.gl.device.RenderDevice;
import net.caffeinemc.mods.sodium.client.render.chunk.ChunkRenderMatrices;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.ChunkRenderList;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses;
import net.caffeinemc.mods.sodium.client.render.chunk.translucent_sorting.SortBehavior;
import net.caffeinemc.mods.sodium.client.render.chunk.translucent_sorting.trigger.CameraMovement;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.caffeinemc.mods.sodium.client.render.viewport.frustum.Frustum;
import net.caffeinemc.mods.sodium.client.util.iterator.ByteIterator;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderBuffers;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.BlockDestructionProgress;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import java.util.SortedSet;
import java.util.function.Consumer;

/**
 * One Sodium section manager per face region. Sodium draws the sections around one camera, and the face regions lie
 * far apart in storage. The manager of the face that holds the camera is Sodium's own. Every other manager draws
 * from the position that the camera would have in its face, with the fold that turns its face to the camera face.
 */
public final class SeamFaces {
	/** The faces and space, whose chunks are empty but hold the entities and blocks around a camera there. */
	private static final int FACES = SeamLayout.SPACE + 1;
	private static final RenderSectionManager[] managers = new RenderSectionManager[FACES];
	private static final Vector3d[] position = new Vector3d[FACES];
	private static final int[][] motion = new int[FACES][];
	private static final boolean[] drawn = new boolean[FACES];
	// Index 1 is the Iris shadow pass, which draws with another frustum and cull matrix than the main pass.
	private static final Vector3d[][] seen = new Vector3d[2][FACES];
	private static final float[][] lastPitch = new float[2][FACES];
	private static final float[][] lastYaw = new float[2][FACES];
	private static final boolean[] lastShadow = new boolean[FACES];
	private static final Matrix4f[] TURNS = new Matrix4f[FACES];
	private static final Matrix4f FOLDED_MV = new Matrix4f();
	private static int turnsPrimary = -1;

	private static @Nullable ClientLevel level;
	private static int renderDistance;
	private static SortBehavior sortBehavior = SortBehavior.OFF;
	private static int primary = -1;
	/** The face whose manager runs or draws right now, or -1 while Sodium's own manager does. */
	private static int working = -1;
	/** The face currently constructing a RenderSectionManager, or -1 outside {@link #manager(int)}. */
	private static int creatingFace = -1;

	private SeamFaces() {}

	public static int creatingFace() {
		return creatingFace;
	}

	public static void setWorking(int face) {
		working = face;
	}

	public static boolean active() {
		return primary >= 0;
	}

	public static int primary() {
		return primary;
	}

	public static boolean isDrawn(int face) {
		return face >= 0 && face < FACES && drawn[face];
	}

	public static int[] faceMotion(int face) {
		return motion[face];
	}

	public static Vector3d facePosition(int face) {
		return position[face];
	}

	public static Matrix4f turnMatrixFor(int face, int[] m) {
		return turnMatrix(face, m);
	}

	public static void start(ClientLevel newLevel, int distance, SortBehavior sort, int face) {
		level = newLevel;
		renderDistance = distance;
		sortBehavior = sort;
		primary = face;
	}

	public static boolean isSecondary() {
		return working >= 0;
	}

	/** The face whose sections Sodium handles right now: a folded face inside {@link #drive} and {@link #draw}, else the camera face. */
	public static int currentFace() {
		return working >= 0 ? working : primary;
	}

	/** Camera position in {@code face}'s storage frame for the active draw, or the main camera if none. */
	public static Vec3 cameraPos(int face) {
		if (working >= 0 && face >= 0 && face < FACES && position[face] != null) {
			Vector3d p = position[face];
			return new Vec3(p.x, p.y, p.z);
		}
		return Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
	}

	public static void setPrimary(int face) {
		primary = face;
	}

	public static int faceOfChunk(int chunkX) {
		SeamLayout layout = SeamClient.layout;
		return layout == null ? 0 : layout.regionOfX((chunkX << 4) + 8);
	}

	public static int faceOfCamera(Camera camera) {
		SeamLayout layout = SeamClient.layout;
		return layout == null ? 0 : layout.regionOfX((int) Math.floor(camera.getPosition().x));
	}

	public static RenderSectionManager manager(int face) {
		if (managers[face] == null) {
			creatingFace = face;
			try (CommandList commandList = RenderDevice.INSTANCE.createCommandList()) {
				managers[face] = new RenderSectionManager(level, renderDistance, sortBehavior, commandList);
			} catch (IllegalStateException unmanaged) {
				RenderDevice.enterManagedCode();
				try (CommandList commandList = RenderDevice.INSTANCE.createCommandList()) {
					managers[face] = new RenderSectionManager(level, renderDistance, sortBehavior, commandList);
				} finally {
					RenderDevice.exitManagedCode();
				}
			} finally {
				creatingFace = -1;
			}
		}
		return managers[face];
	}

	public static @Nullable RenderSectionManager existing(int face) {
		return managers[face];
	}

	/** Destroys every manager but the one that Sodium destroys itself, and forgets all of them. */
	public static void destroyAllBut(@Nullable RenderSectionManager keep) {
		for (int f = 0; f < FACES; f++) {
			if (managers[f] != null && managers[f] != keep) {
				try {
					managers[f].destroy();
				} catch (IllegalStateException ignored) {
					// ChunkBuilder worker threads may already be stopped on dimension/level unload.
				}
			}
			managers[f] = null;
			drawn[f] = false;
			lastShadow[f] = false;
			position[f] = null;
			motion[f] = null;
			for (int s = 0; s < 2; s++) {
				seen[s][f] = null;
				lastPitch[s][f] = Float.NaN;
				lastYaw[s][f] = Float.NaN;
			}
		}
		primary = -1;
		working = -1;
		level = null;
	}

	public static void forEachManager(Consumer<RenderSectionManager> action) {
		for (RenderSectionManager manager : managers) {
			if (manager != null) {
				action.accept(manager);
			}
		}
	}

	/** The camera as it would stand in face {@code face}: the inverse of the motion that carries the face to the camera face. */
	private static Vector3d foldedCamera(int[] m, Vec3 camera) {
		double cx = camera.x - m[9], cy = camera.y - m[10], cz = camera.z - m[11];
		return new Vector3d(
			m[0] * cx + m[3] * cy + m[6] * cz,
			m[1] * cx + m[4] * cy + m[7] * cz,
			m[2] * cx + m[5] * cy + m[8] * cz);
	}

	/** Runs the frame of Sodium for every face but the primary one, from the position that the camera has there. */
	public static void drive(Camera camera, Viewport viewport, boolean spectator, boolean immediately, int maxUpdates) {
		RenderDevice.enterManagedCode();
		try {
			driveInner(camera, viewport, spectator, immediately, maxUpdates);
		} finally {
			RenderDevice.exitManagedCode();
		}
	}

	private static void driveInner(Camera camera, Viewport viewport, boolean spectator, boolean immediately, int maxUpdates) {
		SeamLayout layout = SeamClient.layout;
		boolean shadow = SeamClient.IRIS && IrisLink.shadowsActive();
		int s = shadow ? 1 : 0;
		try {
			for (int f = 0; f < FACES; f++) {
				drawn[f] = false;
				RenderSectionManager manager = managers[f];
				if (layout == null || manager == null || f == primary) {
					continue;
				}
				int[] m = layout.motion(f, primary);
				if (m[4] == -1 && !SeamClient.seesOpposite(layout, camera.getPosition(), renderDistance * 16.0) || SeamClient.faceHidden(layout, camera.getPosition(), f)) {
					continue;
				}
				Vector3d p = foldedCamera(m, camera.getPosition());
				double reach = (f == SeamLayout.SPACE ? SeamLayout.SPACE_HALF : layout.spacing / 2.0) + renderDistance * 16.0;
				if (!(SeamClient.VOXY && SeamClient.faceFarView(layout, camera.getPosition())) && (Math.abs(p.x - layout.offsetX(f)) > reach || Math.abs(p.z) > reach)) {
					continue;
				}
				working = f;
				Frustum frustum = new FoldedFrustum(((ViewportAccessor) (Object) viewport).cubism$frustum(), m);
				Viewport folded = new Viewport(frustum, p);

				Vector3d last = seen[s][f];
				boolean moved = last == null || !last.equals(p);
				float pitch = camera.getXRot();
				float yaw = camera.getYRot();
				boolean graphChanged = last == null || immediately
					|| last.distanceSquared(p) > 0.25
					|| Math.abs(pitch - lastPitch[s][f]) > 0.5F
					|| Math.abs(yaw - lastYaw[s][f]) > 0.5F
					|| shadow != lastShadow[f];
				if (graphChanged) {
					manager.markGraphDirty();
					lastShadow[f] = shadow;
					lastPitch[s][f] = pitch;
					lastYaw[s][f] = yaw;
					seen[s][f] = p;
				}
				manager.prepareFrame(p);
				if (moved && last != null && f != SeamLayout.SPACE) {
					manager.processGFNIMovement(new CameraMovement(last, p));
				}
				position[f] = p;
				motion[f] = m;

				for (int i = 0; i < maxUpdates; i++) {
					if (manager.needsUpdate()) {
						manager.update(camera, folded, spectator);
					}
					manager.cleanupAndFlip();
					manager.updateChunks(immediately);
					manager.uploadChunks();
					if (!manager.needsUpdate()) {
						break;
					}
				}
				manager.finalizeRenderLists(folded);
				manager.tickVisibleRenders();
				drawn[f] = true;
			}
		} finally {
			working = -1;
		}
	}

	private static Matrix4f turnMatrix(int face, int[] m) {
		if (turnsPrimary != primary) {
			java.util.Arrays.fill(TURNS, null);
			turnsPrimary = primary;
		}
		Matrix4f turn = TURNS[face];
		if (turn == null) {
			turn = new Matrix4f(m[0], m[3], m[6], 0, m[1], m[4], m[7], 0, m[2], m[5], m[8], 0, 0, 0, 0, 1);
			TURNS[face] = turn;
		}
		return turn;
	}

	private static ChunkRenderMatrices folded(int face, ChunkRenderMatrices matrices, int[] m) {
		return new ChunkRenderMatrices(matrices.projection(), FOLDED_MV.set(matrices.modelView()).mul(turnMatrix(face, m)));
	}

	public static void draw(RenderType renderLayer, ChunkRenderMatrices matrices) {
		boolean solid = renderLayer == RenderType.solid();
		boolean translucent = renderLayer == RenderType.translucent();
		if (!solid && !translucent) {
			return;
		}
		boolean faceUniforms = SeamClient.IRIS && dev.cubism.client.compat.iris.CubeShaderPatch.packInUse();
		try {
			for (int f = 0; f < FACES; f++) {
				if (!drawn[f]) {
					continue;
				}
				if (faceUniforms) {
					IrisFaceUniforms.beginFace(motion[f]);
				}
				working = f;
				ChunkRenderMatrices turned = folded(f, matrices, motion[f]);
				Vector3d p = position[f];
				RenderSectionManager manager = managers[f];
				if (solid) {
					manager.renderLayer(turned, DefaultTerrainRenderPasses.SOLID, p.x, p.y, p.z);
					manager.renderLayer(turned, DefaultTerrainRenderPasses.CUTOUT, p.x, p.y, p.z);
				} else {
					manager.renderLayer(turned, DefaultTerrainRenderPasses.TRANSLUCENT, p.x, p.y, p.z);
				}
			}
		} finally {
			working = -1;
			if (faceUniforms) {
				IrisFaceUniforms.endFaces();
			} else {
				FaceLightBlend.restoreLightTexture();
			}
		}
	}

	public static void renderBlockEntities(
		PoseStack poseStack, RenderBuffers bufferBuilders, Long2ObjectMap<SortedSet<BlockDestructionProgress>> blockBreakingProgressions,
		Camera camera, float tickDelta
	) {
		BlockEntityRenderDispatcher dispatcher = Minecraft.getInstance().getBlockEntityRenderDispatcher();
		MultiBufferSource.BufferSource bufferSource = bufferBuilders.bufferSource();
		dispatcher.prepare(level, camera, Minecraft.getInstance().hitResult);
		for (int f = 0; f < FACES; f++) {
			if (!drawn[f]) {
				continue;
			}
			Vector3d p = position[f];
			Matrix4f turn = turnMatrix(f, motion[f]);
			RenderSectionManager manager = managers[f];
			var lists = manager.getRenderLists().iterator(false);
			while (lists.hasNext()) {
				ChunkRenderList renderList = lists.next();
				RenderRegion region = renderList.getRegion();
				if (region == null) {
					continue;
				}
				ByteIterator ids = renderList.sectionsWithEntitiesIterator();
				while (ids != null && ids.hasNext()) {
					RenderSection section = region.getSection(ids.nextByteAsInt());
					if (section == null) {
						continue;
					}
					BlockEntity[] blockEntities = section.getCulledBlockEntities();
					if (blockEntities != null) {
						for (BlockEntity blockEntity : blockEntities) {
							renderBlockEntity(dispatcher, blockEntity, tickDelta, poseStack, bufferSource, turn, p);
						}
					}
				}
			}
			for (RenderSection section : manager.getSectionsWithGlobalEntities()) {
				BlockEntity[] blockEntities = section.getGlobalBlockEntities();
				if (blockEntities != null) {
					for (BlockEntity blockEntity : blockEntities) {
						renderBlockEntity(dispatcher, blockEntity, tickDelta, poseStack, bufferSource, turn, p);
					}
				}
			}
		}
	}

	private static void renderBlockEntity(
		BlockEntityRenderDispatcher dispatcher, BlockEntity blockEntity, float tickDelta,
		PoseStack poseStack, MultiBufferSource bufferSource, Matrix4f turn, Vector3d p
	) {
		BlockPos pos = blockEntity.getBlockPos();
		poseStack.pushPose();
		poseStack.mulPose(turn);
		poseStack.translate(pos.getX() - p.x, pos.getY() - p.y, pos.getZ() - p.z);
		dispatcher.render(blockEntity, tickDelta, poseStack, bufferSource);
		poseStack.popPose();
	}
}
