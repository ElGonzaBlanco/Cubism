package dev.cubism.client.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import dev.cubism.client.SeamClient;
import dev.cubism.client.debug.LoadTraceClient;
import dev.cubism.cube.SeamLayout;
import dev.cubism.seam.SeamInteraction;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Draws the chunks of neighbor faces that the server sends across seams. Each neighbor face G is drawn with the
 * rigid motion that maps the storage frame of G onto the storage frame of the camera face F, so G appears folded
 * over the shared cube edge.
 */
public final class SeamRenderer {
	private static final int COMPILES_PER_FRAME = 16;

	private static final LongOpenHashSet chunks = new LongOpenHashSet();
	private static final LongOpenHashSet pendingChunks = new LongOpenHashSet();
	private static final Long2ObjectMap<SeamSection> sections = new Long2ObjectOpenHashMap<>();
	private static final LongLinkedOpenHashSet dirtySections = new LongLinkedOpenHashSet();
	private static final Long2ObjectMap<SeamSection> handover = new Long2ObjectOpenHashMap<>();
	private static final Long2ObjectMap<SeamSection> adopted = new Long2ObjectOpenHashMap<>();
	private static final int KEEP_FRAMES = 200;
	// shortcut: pooled SeamSections capped at 4096, raise if view distance > 32
	private static final int MAX_POOL_SIZE = 4096;
	private static final Deque<SeamSection> sectionPool = new ArrayDeque<>();
	private static int frame;
	private static int lastCameraFace = -1;
	private static int bridgingCleanedFrame = -1;
	private static int cullFrame = -1;
	private static @Nullable Frustum cullFrustum;
	private static final Map<SectionRenderDispatcher.RenderSection, Integer> bridging = new IdentityHashMap<>();
	private static final ObjectArrayList<SectionRenderDispatcher.RenderSection> savedVisible = new ObjectArrayList<>();
	private static final List<SeamSection> touchedSections = new ArrayList<>();
	@SuppressWarnings("unchecked")
	private static final List<SeamSection>[] faceVisible = new List[SeamLayout.SPACE + 1];
	private static final @Nullable FaceTransform[] faceTransforms = new FaceTransform[SeamLayout.SPACE + 1];
	private static final Long2ByteOpenHashMap chunkMissingCache = new Long2ByteOpenHashMap();
	private static @Nullable SectionRenderDispatcher dispatcher;

	static {
		for (int i = 0; i < faceVisible.length; i++) {
			faceVisible[i] = new ArrayList<>();
		}
	}

	/**
	 * The section position each compiled mesh was made for. Weak keys, so a mesh leaves the map when it is released.
	 */
	public static final Map<SectionRenderDispatcher.CompiledSection, Long> COMPILED_FOR = Collections.synchronizedMap(new WeakHashMap<>());

	private SeamRenderer() {}

	public static void onChunkLoaded(ChunkPos pos) {
		if (SeamClient.SODIUM) {
			return;
		}
		chunks.add(pos.toLong());
		pendingChunks.add(pos.toLong());
		markChunkDirty(pos.x - 1, pos.z);
		markChunkDirty(pos.x + 1, pos.z);
		markChunkDirty(pos.x, pos.z - 1);
		markChunkDirty(pos.x, pos.z + 1);
	}

	/**
	 * Marks the sections across the seams of a chunk dirty, in every face that touches it.
	 */
	public static void markAcrossSeamsDirty(ChunkPos pos) {
		SeamLayout layout = SeamClient.layout;
		ClientLevel level = Minecraft.getInstance().level;
		if (layout == null || level == null || !layout.inRegion(pos.getMiddleBlockX(), pos.getMiddleBlockZ())) {
			return;
		}
		int offset = layout.offsetX(layout.regionOfX(pos.getMiddleBlockX()));
		int[] owner = new int[3];
		LongOpenHashSet targets = new LongOpenHashSet();
		for (int x = pos.getMinBlockX(); x <= pos.getMaxBlockX(); x++) {
			for (int z = pos.getMinBlockZ(); z <= pos.getMaxBlockZ(); z++) {
				int y = layout.centerY + Math.max(Math.abs(x - offset), Math.abs(z)) - 1;
				if (y >= level.getMinBuildHeight() && y < level.getMaxBuildHeight() && layout.ownerStorage(x, y, z, owner)) {
					targets.add(SectionPos.asLong(
						SectionPos.blockToSectionCoord(owner[0]),
						SectionPos.blockToSectionCoord(owner[1]),
						SectionPos.blockToSectionCoord(owner[2])
					));
				}
			}
		}
		LongIterator iterator = targets.iterator();
		while (iterator.hasNext()) {
			long node = iterator.nextLong();
			Minecraft.getInstance().levelRenderer.setSectionDirtyWithNeighbors(
				SectionPos.x(node), SectionPos.y(node), SectionPos.z(node)
			);
		}
	}

	private static boolean markingAcross;
	private static final int[][] NO_RANGES = new int[0][];
	private static final Long2ObjectMap<int[][]> acrossRanges = new Long2ObjectOpenHashMap<>();

	public static void markAcrossSeamDirty(int sectionX, int sectionY, int sectionZ, boolean playerChanged) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null || markingAcross) {
			return;
		}
		int[][] ranges = acrossRanges.computeIfAbsent(
			SectionPos.asLong(sectionX, sectionY, sectionZ),
			node -> rangesAcross(layout, sectionX, sectionY, sectionZ)
		);
		if (ranges.length == 0) {
			return;
		}
		markingAcross = true;
		try {
			LevelRenderer levelRenderer = Minecraft.getInstance().levelRenderer;
			for (int[] range : ranges) {
				if (range == null) {
					continue;
				}
				for (int x = range[0]; x <= range[3]; x++) {
					for (int y = range[1]; y <= range[4]; y++) {
						for (int z = range[2]; z <= range[5]; z++) {
							levelRenderer.setSectionDirty(x, y, z, playerChanged);
						}
					}
				}
			}
		} finally {
			markingAcross = false;
		}
	}

	private static int[][] rangesAcross(SeamLayout layout, int sectionX, int sectionY, int sectionZ) {
		int minX = SectionPos.sectionToBlockCoord(sectionX) - 1;
		int minY = SectionPos.sectionToBlockCoord(sectionY) - 1;
		int minZ = SectionPos.sectionToBlockCoord(sectionZ) - 1;
		int[] owner = new int[3];
		int outsideCorners = 0;
		for (int corner = 0; corner < 8; corner++) {
			if (outside(layout, minX + ((corner & 1) != 0 ? 17 : 0), minY + ((corner & 2) != 0 ? 17 : 0), minZ + ((corner & 4) != 0 ? 17 : 0), owner)) {
				outsideCorners++;
			}
		}
		if (outsideCorners == 0 || outsideCorners == 8 && outside(layout, minX + 9, minY + 9, minZ + 9, owner)) {
			return NO_RANGES;
		}
		int[][] ranges = new int[SeamLayout.FACES.length][];
		for (int dx = 0; dx <= 17; dx++) {
			for (int dy = 0; dy <= 17; dy++) {
				boolean side = dx == 0 || dx == 17 || dy == 0 || dy == 17;
				for (int dz = 0; dz <= 17; dz += side ? 1 : 17) {
					if (!outside(layout, minX + dx, minY + dy, minZ + dz, owner)) {
						continue;
					}
					int face = layout.regionOfX(owner[0]);
					int[] range = ranges[face];
					if (range == null) {
						range = ranges[face] = new int[] {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
					}
					for (int axis = 0; axis < 3; axis++) {
						int section = SectionPos.blockToSectionCoord(owner[axis]);
						range[axis] = Math.min(range[axis], section);
						range[axis + 3] = Math.max(range[axis + 3], section);
					}
				}
			}
		}
		return ranges;
	}

	private static boolean outside(SeamLayout layout, int x, int y, int z, int[] owner) {
		return layout.ownerStorage(x, y, z, owner) && (owner[0] != x || owner[1] != y || owner[2] != z);
	}

	public static void onChunkUnloaded(ChunkPos pos) {
		LoadTraceClient.count("seamChunk.unloaded");
		if (SeamClient.SODIUM) {
			return;
		}
		chunks.remove(pos.toLong());
		pendingChunks.remove(pos.toLong());
		for (long node : sectionNodes(pos.x, pos.z)) {
			SeamSection section = sections.remove(node);
			if (section != null) {
				recycle(section);
				dirtySections.remove(node);
			}
		}
	}

	private static long[] sectionNodes(int chunkX, int chunkZ) {
		ClientLevel level = Minecraft.getInstance().level;
		if (level == null) {
			return new long[0];
		}
		long[] nodes = new long[level.getSectionsCount()];
		for (int i = 0; i < nodes.length; i++) {
			nodes[i] = SectionPos.asLong(chunkX, level.getMinSection() + i, chunkZ);
		}
		return nodes;
	}

	public static void onChunkMovedToVanilla(ChunkPos pos) {
		if (SeamClient.SODIUM) {
			return;
		}
		chunks.remove(pos.toLong());
		pendingChunks.remove(pos.toLong());
		ViewArea viewArea = Minecraft.getInstance().levelRenderer.viewArea;
		for (long node : sectionNodes(pos.x, pos.z)) {
			SeamSection section = sections.remove(node);
			if (section == null) {
				continue;
			}
			dirtySections.remove(node);
			SectionRenderDispatcher.RenderSection target = viewArea == null ? null : viewArea.getRenderSectionAt(section.storageOrigin);
			SectionRenderDispatcher.CompiledSection compiled = section.getCompiled();
			if (compiled == SectionRenderDispatcher.CompiledSection.UNCOMPILED || compiled.hasNoRenderableLayers()) {
				LoadTraceClient.count("toVanilla.noMesh");
				recycle(section);
			} else if (target != null && SectionPos.asLong(target.getOrigin()) == node && target.getCompiled() == SectionRenderDispatcher.CompiledSection.UNCOMPILED) {
				LoadTraceClient.count("toVanilla.meshMoved");
				moveMesh(section, target);
				bridging.put(target, frame);
				recycle(section);
			} else {
				LoadTraceClient.count("toVanilla.meshKept");
				keep(handover, node, section);
			}
		}
	}

	public static void onChunkMovedToSeam(ChunkPos pos) {
		if (SeamClient.SODIUM) {
			return;
		}
		LevelRenderer levelRenderer = Minecraft.getInstance().levelRenderer;
		ViewArea viewArea = levelRenderer.viewArea;
		ClientLevel level = Minecraft.getInstance().level;
		SectionRenderDispatcher current = levelRenderer.sectionRenderDispatcher;
		if (viewArea == null || level == null || current == null) {
			return;
		}
		for (int y = level.getMinSection(); y < level.getMaxSection(); y++) {
			long node = SectionPos.asLong(pos.x, y, pos.z);
			BlockPos origin = SectionPos.of(node).origin();
			SectionRenderDispatcher.RenderSection section = viewArea.getRenderSectionAt(origin);
			if (section != null && SectionPos.asLong(section.getOrigin()) == node && !sections.containsKey(node)) {
				SectionRenderDispatcher.CompiledSection compiled = section.getCompiled();
				if (compiled != SectionRenderDispatcher.CompiledSection.UNCOMPILED && !compiled.hasNoRenderableLayers()) {
					SeamSection holder = allocSeamSection(current, origin);
					LoadTraceClient.count("toSeam.meshAdopted");
					moveMesh(section, holder);
					keep(adopted, node, holder);
				}
			}
		}
	}

	private static void adoptOtherFaceSections(@Nullable ViewArea viewArea, @Nullable SectionRenderDispatcher current, SeamLayout layout, Camera camera, int cameraFace) {
		if (viewArea == null || current == null) {
			return;
		}
		SectionPos center = SectionPos.of(camera.getBlockPosition());
		int radius = viewArea.getViewDistance();
		for (int x = center.x() - radius; x <= center.x() + radius; x++) {
			if (layout.regionOfX(SectionPos.sectionToBlockCoord(x)) == cameraFace) {
				continue;
			}
			for (int z = center.z() - radius; z <= center.z() + radius; z++) {
				onChunkMovedToSeam(new ChunkPos(x, z));
			}
		}
	}

	public static void onVanillaSectionMoving(SectionRenderDispatcher.RenderSection section, long newNode) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null || section instanceof SeamSection) {
			return;
		}
		SectionRenderDispatcher.CompiledSection compiled = section.getCompiled();
		if (compiled == SectionRenderDispatcher.CompiledSection.UNCOMPILED || compiled.hasNoRenderableLayers()) {
			return;
		}
		BlockPos oldOrigin = section.getOrigin();
		long oldNode = SectionPos.asLong(oldOrigin);
		int oldFace = layout.regionOfX(oldOrigin.getX());
		if (oldFace == layout.regionOfX(SectionPos.sectionToBlockCoord(SectionPos.x(newNode)))
			&& oldFace == layout.regionOfX(Minecraft.getInstance().gameRenderer.getMainCamera().getBlockPosition().getX())) {
			return;
		}
		SeamSection seam = sections.get(oldNode);
		if (seam != null) {
			if (seam.getCompiled() == SectionRenderDispatcher.CompiledSection.UNCOMPILED) {
				moveMesh(section, seam);
			}
			return;
		}
		SectionRenderDispatcher current = Minecraft.getInstance().levelRenderer.sectionRenderDispatcher;
		if (current == null) {
			return;
		}
		LoadTraceClient.count("vanillaMoving.meshAdopted");
		SeamSection holder = allocSeamSection(current, oldOrigin);
		moveMesh(section, holder);
		keep(adopted, oldNode, holder);
	}

	public static void onVanillaSectionMoved(SectionRenderDispatcher.RenderSection section) {
		if (section instanceof SeamSection || handover.isEmpty()) {
			return;
		}
		SeamSection kept = handover.remove(SectionPos.asLong(section.getOrigin()));
		if (kept != null) {
			if (section.getCompiled() == SectionRenderDispatcher.CompiledSection.UNCOMPILED) {
				LoadTraceClient.count("vanillaMoved.handoverUsed");
				moveMesh(kept, section);
				bridging.put(section, frame);
			}
			recycle(kept);
		}
	}

	private static void moveMesh(SectionRenderDispatcher.RenderSection from, SectionRenderDispatcher.RenderSection to) {
		to.compiled.set(from.compiled.getAndSet(SectionRenderDispatcher.CompiledSection.UNCOMPILED));
		for (RenderType layer : RenderType.chunkBufferLayers()) {
			VertexBuffer fromBuf = from.buffers.get(layer);
			VertexBuffer toBuf = to.buffers.get(layer);
			if (fromBuf != null && toBuf != null && fromBuf != toBuf) {
				from.buffers.put(layer, toBuf);
				to.buffers.put(layer, fromBuf);
			}
		}
	}

	private static void keep(Long2ObjectMap<SeamSection> store, long node, SeamSection section) {
		section.keptSince = frame;
		SeamSection previous = store.put(node, section);
		if (previous != null && previous != section) {
			recycle(previous);
		}
	}

	private static void releaseKept(boolean all) {
		for (Long2ObjectMap<SeamSection> store : List.of(handover, adopted)) {
			var iterator = store.values().iterator();
			while (iterator.hasNext()) {
				SeamSection section = iterator.next();
				if (all || frame - section.keptSince > KEEP_FRAMES) {
					LoadTraceClient.count(all ? "released.all" : "released.timeout");
					if (all) {
						section.releaseBuffers();
					} else {
						recycle(section);
					}
					iterator.remove();
				}
			}
		}
	}

	public static void markDirty(int sectionX, int sectionY, int sectionZ, boolean urgent) {
		if (SeamClient.SODIUM) {
			return;
		}
		long node = SectionPos.asLong(sectionX, sectionY, sectionZ);
		if (sections.containsKey(node)) {
			if (urgent) {
				dirtySections.addAndMoveToFirst(node);
			} else {
				dirtySections.add(node);
			}
		} else if (chunks.contains(ChunkPos.asLong(sectionX, sectionZ))) {
			pendingChunks.add(ChunkPos.asLong(sectionX, sectionZ));
		}
	}

	private static void markChunkDirty(int chunkX, int chunkZ) {
		if (chunks.contains(ChunkPos.asLong(chunkX, chunkZ))) {
			for (long node : sectionNodes(chunkX, chunkZ)) {
				if (sections.containsKey(node)) {
					dirtySections.add(node);
				}
			}
		}
	}

	public static void reset() {
		for (SeamSection section : sections.values()) {
			section.releaseBuffers();
		}
		sections.clear();
		dirtySections.clear();
		releaseKept(true);
		for (SeamSection pooled : sectionPool) {
			pooled.releaseBuffers();
		}
		sectionPool.clear();
		bridging.clear();
		pendingChunks.clear();
		pendingChunks.addAll(chunks);
		cullFrame = -1;
		cullFrustum = null;
		chunkMissingCache.clear();
		for (List<SeamSection> list : faceVisible) {
			list.clear();
		}
		dispatcher = null;
	}

	public static void clear() {
		reset();
		acrossRanges.clear();
		chunks.clear();
		pendingChunks.clear();
	}

	public static void hideOtherFacesFromVanilla(ObjectArrayList<SectionRenderDispatcher.RenderSection> visible, Vec3 cameraPos) {
		SeamLayout layout = SeamClient.layout;
		if (layout != null) {
			int cameraFace = layout.regionOfX(Mth.floor(cameraPos.x));
			visible.removeIf(section -> layout.regionOfX(section.getOrigin().getX()) != cameraFace);
		}
	}

	public static void tickFrame(
		LevelRenderer levelRenderer, @Nullable ClientLevel level, @Nullable ViewArea viewArea,
		@Nullable SectionRenderDispatcher current, Camera camera
	) {
		if (SeamClient.SODIUM) {
			return;
		}
		SeamLayout layout = SeamClient.layout;
		if (layout == null || level == null || current == null) {
			return;
		}
		if (current != dispatcher) {
			reset();
			dispatcher = current;
		}
		frame++;
		releaseKept(false);
		createPendingSections(level, current);
		compileDirtySections(level, current);
		int cameraFace = layout.regionOfX(camera.getBlockPosition().getX());
		if (cameraFace != lastCameraFace) {
			lastCameraFace = cameraFace;
			adoptOtherFaceSections(viewArea, current, layout, camera, cameraFace);
		}
	}

	public static void renderSeamLayer(
		LevelRenderer levelRenderer, ObjectArrayList<SectionRenderDispatcher.RenderSection> visible,
		@Nullable ClientLevel level, @Nullable Frustum frustum, RenderType renderType,
		double camX, double camY, double camZ, Matrix4f frustumMatrix, Matrix4f projectionMatrix,
		LayerRenderer layerRenderer
	) {
		if (SeamClient.SODIUM || level == null || frustum == null) {
			return;
		}
		SeamLayout layout = SeamClient.layout;
		if (layout == null || sections.isEmpty() && adopted.isEmpty() && bridging.isEmpty()) {
			return;
		}
		Vec3 cameraPos = new Vec3(camX, camY, camZ);
		BlockPos cameraBlock = BlockPos.containing(cameraPos);
		int cameraFace = layout.regionOfX(cameraBlock.getX());
		savedVisible.clear();
		savedVisible.addAll(visible);
		if (!bridging.isEmpty() && bridgingCleanedFrame != frame) {
			bridgingCleanedFrame = frame;
			for (int i = 0; i < savedVisible.size(); i++) {
				bridging.remove(savedVisible.get(i));
			}
			bridging.entrySet().removeIf(entry -> frame - entry.getValue() > KEEP_FRAMES
				|| layout.regionOfX(entry.getKey().getOrigin().getX()) != cameraFace);
		}
		if (cullFrame != frame || cullFrustum != frustum) {
			cullFrame = frame;
			cullFrustum = frustum;
			cullSeamSections(level, layout, frustum, cameraPos, cameraBlock, cameraFace);
		}
		touchedSections.clear();
		try {
			for (int face = 0; face < faceVisible.length; face++) {
				FaceTransform transform = faceTransforms[face];
				if (transform == null) {
					continue;
				}
				List<SeamSection> culled = faceVisible[face];
				if (culled.isEmpty() && (face != cameraFace || bridging.isEmpty())) {
					continue;
				}
				visible.clear();
				if (face == cameraFace && !bridging.isEmpty()) {
					for (SectionRenderDispatcher.RenderSection section : bridging.keySet()) {
						if (!section.getCompiled().isEmpty(renderType) && section.getBuffer(renderType).getFormat() != null) {
							visible.add(section);
						}
					}
				}
				for (int i = 0; i < culled.size(); i++) {
					SeamSection section = culled.get(i);
					if (!section.getCompiled().isEmpty(renderType) && section.getBuffer(renderType).getFormat() != null) {
						section.virtualOrigin = section.cachedVirtualOrigin;
						touchedSections.add(section);
						visible.add(section);
					}
				}
				if (!visible.isEmpty()) {
					layerRenderer.render(renderType, camX, camY, camZ, new Matrix4f(frustumMatrix).mul(transform.matrix), projectionMatrix);
				}
				for (int i = 0; i < touchedSections.size(); i++) {
					touchedSections.get(i).virtualOrigin = null;
				}
				touchedSections.clear();
			}
		} finally {
			for (int i = 0; i < touchedSections.size(); i++) {
				touchedSections.get(i).virtualOrigin = null;
			}
			touchedSections.clear();
			visible.clear();
			visible.addAll(savedVisible);
		}
	}

	private static void cullSeamSections(
		ClientLevel level, SeamLayout layout, Frustum frustum, Vec3 cameraPos, BlockPos cameraBlock, int cameraFace
	) {
		chunkMissingCache.clear();
		double viewDistance = Minecraft.getInstance().options.getEffectiveRenderDistance() * 16.0;
		for (int face = 0; face < faceVisible.length; face++) {
			faceVisible[face].clear();
			int[] shown = layout.motion(face, cameraFace);
			if (shown[4] == -1 && !SeamClient.seesOpposite(layout, cameraPos, viewDistance)
				|| (face < SeamLayout.FACES.length && SeamClient.faceHidden(layout, cameraPos, face))) {
				faceTransforms[face] = null;
			} else {
				faceTransforms[face] = FaceTransform.of(layout, cameraFace, face, cameraBlock, cameraPos);
			}
		}
		cullStore(sections, level, layout, frustum, cameraFace, cameraBlock, false);
		cullStore(adopted, level, layout, frustum, cameraFace, cameraBlock, true);
	}

	private static void cullStore(
		Long2ObjectMap<SeamSection> store, ClientLevel level, SeamLayout layout, Frustum frustum,
		int cameraFace, BlockPos cameraBlock, boolean isAdopted
	) {
		if (store.isEmpty()) {
			return;
		}
		for (SeamSection section : store.values()) {
			if (section.getCompiled() == SectionRenderDispatcher.CompiledSection.UNCOMPILED) {
				continue;
			}
			int face = layout.regionOfX(section.storageOrigin.getX());
			if (face < 0 || face >= faceTransforms.length) {
				continue;
			}
			FaceTransform transform = faceTransforms[face];
			if (transform == null) {
				continue;
			}
			AABB box = section.shownBox(layout.motion(face, cameraFace), cameraFace);
			if (frustum.isVisible(box) && (isAdopted || face == cameraFace || !groundMissing(level, layout, cameraFace, box))) {
				section.cachedVirtualOrigin.set(
					section.storageOrigin.getX() - transform.cameraInFace.getX() + cameraBlock.getX(),
					section.storageOrigin.getY() - transform.cameraInFace.getY() + cameraBlock.getY(),
					section.storageOrigin.getZ() - transform.cameraInFace.getZ() + cameraBlock.getZ()
				);
				faceVisible[face].add(section);
			}
		}
	}

	private static boolean groundMissing(ClientLevel level, SeamLayout layout, int cameraFace, AABB box) {
		int radius = Math.clamp(Minecraft.getInstance().options.renderDistance().get(), 2, Math.max(2, SeamClient.serverViewRadius)) - 1;
		int minX = SectionPos.blockToSectionCoord(Mth.floor(box.minX + 0.5));
		int maxX = SectionPos.blockToSectionCoord(Mth.floor(box.maxX - 0.5));
		int minZ = SectionPos.blockToSectionCoord(Mth.floor(box.minZ + 0.5));
		int maxZ = SectionPos.blockToSectionCoord(Mth.floor(box.maxZ - 0.5));
		for (int x = minX; x <= maxX; x++) {
			if (layout.regionOfX(SectionPos.sectionToBlockCoord(x, 8)) != cameraFace) {
				continue;
			}
			for (int z = minZ; z <= maxZ; z++) {
				if (!ChunkTrackingView.isInViewDistance(SeamClient.viewCenterX, SeamClient.viewCenterZ, radius, x, z)) {
					continue;
				}
				long key = ChunkPos.asLong(x, z);
				byte cached = chunkMissingCache.get(key);
				if (cached == 0) {
					cached = level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false) == null ? (byte) 2 : (byte) 1;
					chunkMissingCache.put(key, cached);
				}
				if (cached == 2) {
					return true;
				}
			}
		}
		return false;
	}

	private static AABB shownBox(int[] m, BlockPos origin) {
		Vec3 min = Vec3.atLowerCornerOf(origin);
		return new AABB(SeamInteraction.move(m, min), SeamInteraction.move(m, min.add(16.0, 16.0, 16.0)));
	}

	/** True when a seam section at {@code pos} (or an adopted section) has been compiled. */
	public static boolean isSeamSectionCompiled(BlockPos pos) {
		long node = SectionPos.asLong(pos);
		SeamSection section = sections.get(node);
		if (section == null) {
			section = adopted.get(node);
		}
		return section != null && section.getCompiled() != SectionRenderDispatcher.CompiledSection.UNCOMPILED;
	}

	/** Returns true when an entity in another face region should render at its shown seam position. */
	public static boolean shouldRenderEntityAcrossSeam(Entity entity, double camX, double camY, double camZ) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null) {
			return false;
		}
		int cameraFace = SeamInteraction.regionFace(layout, camX, camZ);
		int face = SeamInteraction.regionFace(layout, entity.getX(), entity.getZ());
		if (cameraFace < 0 || face < 0 || face == cameraFace || SeamClient.faceHidden(layout, new Vec3(camX, camY, camZ), face)) {
			return false;
		}
		Vec3 camera = SeamInteraction.move(layout.motion(cameraFace, face), new Vec3(camX, camY, camZ));
		return entity.shouldRender(camera.x, camera.y, camera.z);
	}

	/** True when an entity jumped across a seam in the last tick so its old position should snap before lerping. */
	public static boolean torn(Entity entity) {
		double dx = entity.getX() - entity.xOld;
		double dy = entity.getY() - entity.yOld;
		double dz = entity.getZ() - entity.zOld;
		return dx * dx + dy * dy + dz * dz > 16.0 * 16.0;
	}

	/** Renders block entities stored in seam/bridging sections on neighbor faces. */
	public static void renderSeamBlockEntities(
		BlockEntityRenderDispatcher dispatcher, Vec3 cameraPos, float partialTicks, PoseStack poseStack, MultiBufferSource bufferSource
	) {
		if (SeamClient.SODIUM) {
			return;
		}
		SeamLayout layout = SeamClient.layout;
		if (layout == null || sections.isEmpty() && adopted.isEmpty() && bridging.isEmpty()) {
			return;
		}
		int cameraFace = layout.regionOfX(Mth.floor(cameraPos.x));
		for (SectionRenderDispatcher.RenderSection section : bridging.keySet()) {
			for (BlockEntity blockEntity : section.getCompiled().getRenderableBlockEntities()) {
				BlockPos pos = blockEntity.getBlockPos();
				poseStack.pushPose();
				poseStack.translate(pos.getX() - cameraPos.x, pos.getY() - cameraPos.y, pos.getZ() - cameraPos.z);
				keepOwnLight(poseStack, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
				dispatcher.render(blockEntity, partialTicks, poseStack, bufferSource);
				poseStack.popPose();
			}
		}
		Camera camera = dispatcher.camera;
		if (camera == null) {
			return;
		}
		Vec3 originalCamPos = camera.position;
		try {
			for (int face = 0; face < faceVisible.length; face++) {
				if (face == cameraFace || (face < SeamLayout.FACES.length && SeamClient.faceHidden(layout, cameraPos, face))) {
					continue;
				}
				int[] toCamera = layout.motion(face, cameraFace);
				camera.position = SeamInteraction.move(layout.motion(cameraFace, face), cameraPos);
				List<SeamSection> visibleFace = faceVisible[face];
				for (int i = 0; i < visibleFace.size(); i++) {
					SeamSection section = visibleFace.get(i);
					List<BlockEntity> blockEntities = section.getCompiled().getRenderableBlockEntities();
					if (blockEntities.isEmpty()) {
						continue;
					}
					for (BlockEntity blockEntity : blockEntities) {
						BlockPos pos = blockEntity.getBlockPos();
						poseStack.pushPose();
						applyMotion(poseStack, toCamera, cameraPos, true);
						poseStack.translate(pos.getX(), pos.getY(), pos.getZ());
						keepOwnLight(poseStack, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
						dispatcher.render(blockEntity, partialTicks, poseStack, bufferSource);
						poseStack.popPose();
					}
				}
			}
		} finally {
			camera.position = originalCamPos;
		}
	}

	private static void createPendingSections(ClientLevel level, SectionRenderDispatcher current) {
		LongIterator iterator = pendingChunks.iterator();
		while (iterator.hasNext()) {
			long chunkKey = iterator.nextLong();
			iterator.remove();
			LevelChunk chunk = level.getChunkSource().getChunk(ChunkPos.getX(chunkKey), ChunkPos.getZ(chunkKey), false);
			if (chunk == null) {
				continue;
			}
			LevelChunkSection[] chunkSections = chunk.getSections();
			for (int index = 0; index < chunkSections.length; index++) {
				if (chunkSections[index].hasOnlyAir()) {
					continue;
				}
				int sectionY = chunk.getSectionYFromSectionIndex(index);
				long node = SectionPos.asLong(ChunkPos.getX(chunkKey), sectionY, ChunkPos.getZ(chunkKey));
				if (!sections.containsKey(node)) {
					SeamSection kept = adopted.remove(node);
					LoadTraceClient.count(kept != null ? "seamSection.adoptedUsed" : "seamSection.new");
					sections.put(node, kept != null ? kept : allocSeamSection(current, SectionPos.of(node).origin()));
					if (kept == null) {
						dirtySections.add(node);
					}
				}
			}
		}
	}

	private static void compileDirtySections(ClientLevel level, SectionRenderDispatcher current) {
		if (dirtySections.isEmpty()) {
			return;
		}
		RenderRegionCache cache = new RenderRegionCache();
		for (int i = 0; i < COMPILES_PER_FRAME && !dirtySections.isEmpty(); i++) {
			long node = dirtySections.removeFirstLong();
			SeamSection section = sections.get(node);
			if (section != null) {
				LoadTraceClient.count("compile.seam");
				section.rebuildSectionAsync(current, cache);
			}
		}
	}

	@FunctionalInterface
	public interface LayerRenderer {
		void render(RenderType renderType, double camX, double camY, double camZ, Matrix4f frustumMatrix, Matrix4f projectionMatrix);
	}

	private static SeamSection allocSeamSection(SectionRenderDispatcher current, BlockPos origin) {
		SeamSection pooled = sectionPool.pollLast();
		if (pooled != null) {
			pooled.rebind(origin);
			return pooled;
		}
		return new SeamSection(current, origin);
	}

	private static void recycle(SeamSection section) {
		section.reset();
		section.virtualOrigin = null;
		if (sectionPool.size() < MAX_POOL_SIZE) {
			sectionPool.addLast(section);
		} else {
			section.releaseBuffers();
		}
	}

	private static final class SeamSection extends SectionRenderDispatcher.RenderSection {
		BlockPos storageOrigin;
		volatile @Nullable BlockPos virtualOrigin;
		final BlockPos.MutableBlockPos cachedVirtualOrigin = new BlockPos.MutableBlockPos();
		int cachedShownFace = -1;
		@Nullable AABB cachedShownBox;
		int keptSince;

		SeamSection(SectionRenderDispatcher dispatcher, BlockPos origin) {
			dispatcher.super(0, origin.getX(), origin.getY(), origin.getZ());
			this.storageOrigin = origin.immutable();
		}

		void rebind(BlockPos origin) {
			this.setOrigin(origin.getX(), origin.getY(), origin.getZ());
			this.storageOrigin = origin.immutable();
			this.virtualOrigin = null;
			this.cachedShownFace = -1;
			this.cachedShownBox = null;
			this.keptSince = 0;
		}

		AABB shownBox(int[] m, int cameraFace) {
			if (this.cachedShownFace != cameraFace || this.cachedShownBox == null) {
				this.cachedShownFace = cameraFace;
				this.cachedShownBox = SeamRenderer.shownBox(m, this.storageOrigin);
			}
			return this.cachedShownBox;
		}

		@Override
		public BlockPos getOrigin() {
			BlockPos origin = this.virtualOrigin;
			return origin != null && RenderSystem.isOnRenderThread() ? origin : super.getOrigin();
		}
	}

	private record FaceTransform(BlockPos cameraInFace, Matrix4f matrix) {
		static FaceTransform of(SeamLayout layout, int faceF, int faceG, BlockPos cameraBlock, Vec3 cameraPos) {
			int[] r = layout.motion(faceG, faceF);
			int[] t = {r[9], r[10], r[11]};
			int[] relative = {cameraBlock.getX() - t[0], cameraBlock.getY() - t[1], cameraBlock.getZ() - t[2]};
			int[] camera = new int[3];
			for (int j = 0; j < 3; j++) {
				for (int i = 0; i < 3; i++) {
					camera[j] += r[i * 3 + j] * relative[i];
				}
			}

			Matrix4f rotation = new Matrix4f(
				r[0], r[3], r[6], 0,
				r[1], r[4], r[7], 0,
				r[2], r[5], r[8], 0,
				0, 0, 0, 1
			);
			float fx = (float) (cameraPos.x - cameraBlock.getX());
			float fy = (float) (cameraPos.y - cameraBlock.getY());
			float fz = (float) (cameraPos.z - cameraBlock.getZ());
			float rx = r[0] * fx + r[1] * fy + r[2] * fz;
			float ry = r[3] * fx + r[4] * fy + r[5] * fz;
			float rz = r[6] * fx + r[7] * fy + r[8] * fz;
			Matrix4f matrix = new Matrix4f().translation(rx - fx, ry - fy, rz - fz).mul(rotation);
			return new FaceTransform(new BlockPos(camera[0], camera[1], camera[2]), matrix);
		}
	}

	public static Quaternionf motionRotation(int[] m) {
		return new Quaternionf().setFromNormalized(new Matrix3f(m[0], m[3], m[6], m[1], m[4], m[7], m[2], m[5], m[8]));
	}

	public static void applyMotion(PoseStack poseStack, int[] m, Vec3 camera, boolean faceShading) {
		poseStack.translate(m[9] - camera.x, m[10] - camera.y, m[11] - camera.z);
		Quaternionf rotation = motionRotation(m);
		poseStack.mulPose(rotation);
		if (faceShading) {
			poseStack.last().normal().rotate(rotation.conjugate());
		}
	}

	public static void keepOwnLight(PoseStack poseStack, double x, double y, double z) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null) {
			return;
		}
		Vec3 gravity = layout.gravity.airGravity(x, y, z, layout.edgeRounding());
		int region = SeamInteraction.regionFace(layout, x, z);
		if (gravity != null && region >= 0 && region != SeamLayout.SPACE) {
			Vector3f up = new Vector3f((float) -gravity.x, (float) -gravity.y, (float) -gravity.z).normalize();
			Quaternionf lights = new Quaternionf().rotationTo(new Vector3f(0.0F, 1.0F, 0.0F), up).mul(lightTwist(layout, region, up));
			poseStack.last().normal().rotateLocal(lights.conjugate());
		}
		poseStack.last().normal().rotateLocal(SeamClient.lightFrame);
	}

	public static Quaternionf lightTwist(@Nullable SeamLayout layout, int region, Vector3f up) {
		if (layout == null || region < 0 || region == SeamLayout.SPACE) {
			return new Quaternionf();
		}
		float tiltX = (float) Math.atan2(up.x, up.y);
		float tiltZ = (float) Math.atan2(up.z, up.y);
		float twist = edgeTwist(layout, region, new Vector3f(Math.signum(tiltX), 0.0F, 0.0F)) * Math.abs(tiltX)
			+ edgeTwist(layout, region, new Vector3f(0.0F, 0.0F, Math.signum(tiltZ))) * Math.abs(tiltZ);
		return new Quaternionf().rotationY(-twist / Mth.HALF_PI);
	}

	private static float edgeTwist(SeamLayout layout, int region, Vector3f edge) {
		if (edge.lengthSquared() == 0.0F) {
			return 0.0F;
		}
		int[] r = layout.rotation(region);
		Direction across = Direction.getNearest(
			r[0] * edge.x + r[1] * edge.y + r[2] * edge.z,
			r[3] * edge.x + r[4] * edge.y + r[5] * edge.z,
			r[6] * edge.x + r[7] * edge.y + r[8] * edge.z
		);
		int other = SeamLayout.indexOf(across);
		if (other < region) {
			Vector3f back = motionRotation(layout.motion(region, other)).transform(new Vector3f(0.0F, 1.0F, 0.0F));
			return -edgeTwist(layout, other, region, back);
		}
		return edgeTwist(layout, region, other, edge);
	}

	private static float edgeTwist(SeamLayout layout, int region, int other, Vector3f edge) {
		Quaternionf motion = motionRotation(layout.motion(region, other));
		Vector3f up = new Vector3f(edge).add(0.0F, 1.0F, 0.0F).normalize();
		Quaternionf here = new Quaternionf().rotationTo(new Vector3f(0.0F, 1.0F, 0.0F), up);
		Quaternionf there = new Quaternionf().rotationTo(new Vector3f(0.0F, 1.0F, 0.0F), motion.transform(new Vector3f(up)));
		Vector3f side = there.conjugate().mul(motion).mul(here).transform(new Vector3f(1.0F, 0.0F, 0.0F));
		return (float) Math.atan2(-side.z, side.x);
	}
}
