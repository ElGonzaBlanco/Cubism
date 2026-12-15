package dev.cubism.network;

import dev.cubism.CubismMod;
import dev.cubism.cube.SeamLayout;
import dev.cubism.space.PlanetRegistry;
import dev.cubism.worldgen.CubeSettings;
import dev.cubism.worldgen.PlanetMap;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

public final class CubeNetworking {
	public static Consumer<SeamPayload> seamHandler = p -> {};
	public static Consumer<MovingBlockPayload> movingBlockHandler = p -> {};
	public static Consumer<PlanetPayload> planetHandler = p -> {};
	public static Consumer<PlanetsPayload> planetsHandler = p -> {};
	public static Consumer<SubLevelCrossPayload> subLevelCrossHandler = p -> {};
	public static Consumer<SpaceGhostSyncPayload> spaceGhostSyncHandler = p -> {};
	public static Consumer<SpaceGhostPosePayload> spaceGhostPoseHandler = p -> {};
	public static Consumer<SpaceGhostRemovePayload> spaceGhostRemoveHandler = p -> {};
	public static Consumer<ShipWaypointPayload> shipWaypointHandler = p -> {};
	public static Consumer<SeamlessTransitionPayload> seamlessTransitionHandler = p -> {};

	private CubeNetworking() {}

	/**
	 * Tells the client the shape of the overworld cube, and whether the Nether is a cube too. Worlds made before the cube
	 * Nether have a vanilla Nether.
	 */
	public record SeamPayload(int diameterChunks, int edgeRounding, int deepslateDepth, int coreDepth, boolean cubeNether) implements CustomPacketPayload {
		public static final Type<SeamPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CubismMod.MOD_ID, "seam"));
		public static final StreamCodec<RegistryFriendlyByteBuf, SeamPayload> CODEC = StreamCodec.composite(
			ByteBufCodecs.VAR_INT, SeamPayload::diameterChunks,
			ByteBufCodecs.VAR_INT, SeamPayload::edgeRounding,
			ByteBufCodecs.VAR_INT, SeamPayload::deepslateDepth,
			ByteBufCodecs.VAR_INT, SeamPayload::coreDepth,
			ByteBufCodecs.BOOL, SeamPayload::cubeNether,
			SeamPayload::new
		);

		@Override
		public Type<SeamPayload> type() {
			return TYPE;
		}
	}

	/** The coarse map of a planet's surface for the view from space, see {@link dev.cubism.worldgen.PlanetMap}. */
	public record PlanetPayload(ResourceKey<Level> dimension, byte[] data) implements CustomPacketPayload {
		public static final Type<PlanetPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CubismMod.MOD_ID, "planet"));
		public static final StreamCodec<RegistryFriendlyByteBuf, PlanetPayload> CODEC = StreamCodec.composite(
			ResourceKey.streamCodec(Registries.DIMENSION), PlanetPayload::dimension,
			ByteBufCodecs.BYTE_ARRAY, PlanetPayload::data,
			PlanetPayload::new
		);

		@Override
		public Type<PlanetPayload> type() {
			return TYPE;
		}
	}

	/** All registered cube planets, their interplanetary coordinates, and orbital transition radii. */
	public record PlanetsPayload(List<PlanetRegistry.PlanetEntry> planets, long beltSeed) implements CustomPacketPayload {
		public static final Type<PlanetsPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CubismMod.MOD_ID, "planets"));
		public static final StreamCodec<RegistryFriendlyByteBuf, PlanetsPayload> CODEC = StreamCodec.composite(
			PlanetRegistry.PlanetEntry.CODEC.apply(ByteBufCodecs.list()), PlanetsPayload::planets,
			ByteBufCodecs.VAR_LONG, PlanetsPayload::beltSeed,
			PlanetsPayload::new
		);

		@Override
		public Type<PlanetsPayload> type() {
			return TYPE;
		}
	}

	/**
	 * A moving piston block next to a seam. The client runs piston moves itself, but it does not see the blocks across a
	 * seam, so it cannot make the moving blocks that come from or go to the next face.
	 */
	public record MovingBlockPayload(BlockPos pos, BlockState pistonState, BlockState movedState, Direction direction, boolean extending, boolean source)
		implements CustomPacketPayload {
		public static final Type<MovingBlockPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CubismMod.MOD_ID, "moving_block"));
		private static final StreamCodec<ByteBuf, BlockState> STATE = ByteBufCodecs.idMapper(Block.BLOCK_STATE_REGISTRY);
		public static final StreamCodec<RegistryFriendlyByteBuf, MovingBlockPayload> CODEC = StreamCodec.composite(
			BlockPos.STREAM_CODEC, MovingBlockPayload::pos,
			STATE, MovingBlockPayload::pistonState,
			STATE, MovingBlockPayload::movedState,
			Direction.STREAM_CODEC, MovingBlockPayload::direction,
			ByteBufCodecs.BOOL, MovingBlockPayload::extending,
			ByteBufCodecs.BOOL, MovingBlockPayload::source,
			MovingBlockPayload::new
		);

		@Override
		public Type<MovingBlockPayload> type() {
			return TYPE;
		}
	}

	/** Atomic seam crossing notification for a Sable sublevel (and an optional seated player). */
	public record SubLevelCrossPayload(UUID subLevelId, int fromFace, int toFace, boolean seated) implements CustomPacketPayload {
		public static final Type<SubLevelCrossPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CubismMod.MOD_ID, "sublevel_cross"));
		public static final StreamCodec<RegistryFriendlyByteBuf, SubLevelCrossPayload> CODEC = StreamCodec.composite(
			UUIDUtil.STREAM_CODEC, SubLevelCrossPayload::subLevelId,
			ByteBufCodecs.VAR_INT, SubLevelCrossPayload::fromFace,
			ByteBufCodecs.VAR_INT, SubLevelCrossPayload::toFace,
			ByteBufCodecs.BOOL, SubLevelCrossPayload::seated,
			SubLevelCrossPayload::new
		);

		@Override
		public Type<SubLevelCrossPayload> type() {
			return TYPE;
		}
	}

	/** Full block + pose snapshot of a contraption in the closest planet's local SPACE, rendered as a ghost in cubism:space. */
	public record SpaceGhostSyncPayload(
		UUID subLevelId, double x, double y, double z, float qx, float qy, float qz, float qw, int[] packedBlocks
	) implements CustomPacketPayload {
		public static final Type<SpaceGhostSyncPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CubismMod.MOD_ID, "space_ghost_sync"));
		public static final StreamCodec<RegistryFriendlyByteBuf, SpaceGhostSyncPayload> CODEC = new StreamCodec<>() {
			@Override
			public SpaceGhostSyncPayload decode(RegistryFriendlyByteBuf buf) {
				UUID id = UUIDUtil.STREAM_CODEC.decode(buf);
				double x = buf.readDouble(), y = buf.readDouble(), z = buf.readDouble();
				float qx = buf.readFloat(), qy = buf.readFloat(), qz = buf.readFloat(), qw = buf.readFloat();
				int len = ByteBufCodecs.VAR_INT.decode(buf);
				int[] blocks = new int[len];
				for (int i = 0; i < len; i++) {
					blocks[i] = ByteBufCodecs.VAR_INT.decode(buf);
				}
				return new SpaceGhostSyncPayload(id, x, y, z, qx, qy, qz, qw, blocks);
			}

			@Override
			public void encode(RegistryFriendlyByteBuf buf, SpaceGhostSyncPayload p) {
				UUIDUtil.STREAM_CODEC.encode(buf, p.subLevelId());
				buf.writeDouble(p.x());
				buf.writeDouble(p.y());
				buf.writeDouble(p.z());
				buf.writeFloat(p.qx());
				buf.writeFloat(p.qy());
				buf.writeFloat(p.qz());
				buf.writeFloat(p.qw());
				ByteBufCodecs.VAR_INT.encode(buf, p.packedBlocks().length);
				for (int v : p.packedBlocks()) {
					ByteBufCodecs.VAR_INT.encode(buf, v);
				}
			}
		};

		@Override
		public Type<SpaceGhostSyncPayload> type() {
			return TYPE;
		}
	}

	/** Pose update for a synced ghost contraption in cubism:space. */
	public record SpaceGhostPosePayload(
		UUID subLevelId, double x, double y, double z, float qx, float qy, float qz, float qw
	) implements CustomPacketPayload {
		public static final Type<SpaceGhostPosePayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CubismMod.MOD_ID, "space_ghost_pose"));
		public static final StreamCodec<RegistryFriendlyByteBuf, SpaceGhostPosePayload> CODEC = new StreamCodec<>() {
			@Override
			public SpaceGhostPosePayload decode(RegistryFriendlyByteBuf buf) {
				return new SpaceGhostPosePayload(
					UUIDUtil.STREAM_CODEC.decode(buf),
					buf.readDouble(), buf.readDouble(), buf.readDouble(),
					buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readFloat()
				);
			}

			@Override
			public void encode(RegistryFriendlyByteBuf buf, SpaceGhostPosePayload p) {
				UUIDUtil.STREAM_CODEC.encode(buf, p.subLevelId());
				buf.writeDouble(p.x());
				buf.writeDouble(p.y());
				buf.writeDouble(p.z());
				buf.writeFloat(p.qx());
				buf.writeFloat(p.qy());
				buf.writeFloat(p.qz());
				buf.writeFloat(p.qw());
			}
		};

		@Override
		public Type<SpaceGhostPosePayload> type() {
			return TYPE;
		}
	}

	/** Removes a ghost contraption from the client's cubism:space view. */
	public record SpaceGhostRemovePayload(UUID subLevelId) implements CustomPacketPayload {
		public static final Type<SpaceGhostRemovePayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CubismMod.MOD_ID, "space_ghost_remove"));
		public static final StreamCodec<RegistryFriendlyByteBuf, SpaceGhostRemovePayload> CODEC = StreamCodec.composite(
			UUIDUtil.STREAM_CODEC, SpaceGhostRemovePayload::subLevelId,
			SpaceGhostRemovePayload::new
		);

		@Override
		public Type<SpaceGhostRemovePayload> type() {
			return TYPE;
		}
	}

	/** Syncs a player's linked ship position and dimension for the always-on HUD waypoint. */
	public record ShipWaypointPayload(
		UUID subId, ResourceKey<Level> dim, double x, double y, double z, boolean valid
	) implements CustomPacketPayload {
		public static final Type<ShipWaypointPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CubismMod.MOD_ID, "ship_waypoint"));
		public static final StreamCodec<RegistryFriendlyByteBuf, ShipWaypointPayload> CODEC = StreamCodec.composite(
			UUIDUtil.STREAM_CODEC, ShipWaypointPayload::subId,
			ResourceKey.streamCodec(Registries.DIMENSION), ShipWaypointPayload::dim,
			ByteBufCodecs.DOUBLE, ShipWaypointPayload::x,
			ByteBufCodecs.DOUBLE, ShipWaypointPayload::y,
			ByteBufCodecs.DOUBLE, ShipWaypointPayload::z,
			ByteBufCodecs.BOOL, ShipWaypointPayload::valid,
			ShipWaypointPayload::new
		);

		@Override
		public Type<ShipWaypointPayload> type() {
			return TYPE;
		}
	}

	/** Tells the client to suppress {@code ReceivingLevelScreen} during an orbital dimension transition. */
	public record SeamlessTransitionPayload(boolean active) implements CustomPacketPayload {
		public static final Type<SeamlessTransitionPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CubismMod.MOD_ID, "seamless_transition"));
		public static final StreamCodec<RegistryFriendlyByteBuf, SeamlessTransitionPayload> CODEC = StreamCodec.composite(
			ByteBufCodecs.BOOL, SeamlessTransitionPayload::active,
			SeamlessTransitionPayload::new
		);

		@Override
		public Type<SeamlessTransitionPayload> type() {
			return TYPE;
		}
	}

	private record PendingMovingBlock(ServerLevel level, MovingBlockPayload payload) {}

	private static final List<PendingMovingBlock> PENDING_MOVING_BLOCKS = new ArrayList<>();

	/**
	 * Sends the moving block at the end of the level tick. The piston block event goes out when it runs, and the client
	 * runs the move itself, which ends or removes the moving blocks that it finds in front of the piston. A moving block
	 * that came before the event would be lost.
	 */
	public static void sendMovingBlock(ServerLevel level, PistonMovingBlockEntity moving) {
		PENDING_MOVING_BLOCKS.add(new PendingMovingBlock(level, new MovingBlockPayload(
			moving.getBlockPos(), moving.getBlockState(), moving.getMovedState(), moving.getDirection(), moving.isExtending(), moving.isSourcePiston()
		)));
	}

	public static void register(IEventBus modEventBus) {
		modEventBus.addListener((RegisterPayloadHandlersEvent event) -> {
			PayloadRegistrar registrar = event.registrar("1");
			registrar.playToClient(SeamPayload.TYPE, SeamPayload.CODEC, (payload, context) -> seamHandler.accept(payload));
			registrar.playToClient(MovingBlockPayload.TYPE, MovingBlockPayload.CODEC, (payload, context) -> movingBlockHandler.accept(payload));
			registrar.playToClient(PlanetPayload.TYPE, PlanetPayload.CODEC, (payload, context) -> planetHandler.accept(payload));
			registrar.playToClient(PlanetsPayload.TYPE, PlanetsPayload.CODEC, (payload, context) -> planetsHandler.accept(payload));
			registrar.playToClient(SubLevelCrossPayload.TYPE, SubLevelCrossPayload.CODEC, (payload, context) -> subLevelCrossHandler.accept(payload));
			registrar.playToClient(SpaceGhostSyncPayload.TYPE, SpaceGhostSyncPayload.CODEC, (payload, context) -> spaceGhostSyncHandler.accept(payload));
			registrar.playToClient(SpaceGhostPosePayload.TYPE, SpaceGhostPosePayload.CODEC, (payload, context) -> spaceGhostPoseHandler.accept(payload));
			registrar.playToClient(SpaceGhostRemovePayload.TYPE, SpaceGhostRemovePayload.CODEC, (payload, context) -> spaceGhostRemoveHandler.accept(payload));
			registrar.playToClient(ShipWaypointPayload.TYPE, ShipWaypointPayload.CODEC, (payload, context) -> shipWaypointHandler.accept(payload));
			registrar.playToClient(SeamlessTransitionPayload.TYPE, SeamlessTransitionPayload.CODEC, (payload, context) -> seamlessTransitionHandler.accept(payload));
		});

		NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerChangedDimensionEvent event) -> {
			if (event.getEntity() instanceof ServerPlayer player) {
				PacketDistributor.sendToPlayer(player, new SeamlessTransitionPayload(false));
			}
		});

		NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> {
			PlanetMap.clear();
			PlanetRegistry.clear();
			PENDING_MOVING_BLOCKS.clear();
		});
		NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.level.LevelEvent.Unload event) -> {
			if (event.getLevel() instanceof ServerLevel level) {
				PENDING_MOVING_BLOCKS.removeIf(pending -> pending.level() == level);
			}
		});

		NeoForge.EVENT_BUS.addListener((LevelTickEvent.Post event) -> {
			if (!(event.getLevel() instanceof ServerLevel level) || PENDING_MOVING_BLOCKS.isEmpty()) {
				return;
			}
			PENDING_MOVING_BLOCKS.removeIf(pending -> {
				if (pending.level() != level) {
					return false;
				}
				PacketDistributor.sendToPlayersTrackingChunk(level, new ChunkPos(pending.payload().pos()), pending.payload());
				return true;
			});
		});

		NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> {
			if (CubismMod.SABLE && event.getEntity() instanceof ServerPlayer player) {
				dev.cubism.compat.sable.SableCommonLink.onPlayerLogout(player);
			}
		});

		NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent event) -> {
			if (!(event.getEntity() instanceof ServerPlayer player)) {
				return;
			}
			dev.cubism.space.SpaceTransition.markCooldown(player.getUUID(), player.level().getGameTime() + 40L);
			MinecraftServer server = player.server;
			if (CubismMod.SABLE) {
				dev.cubism.compat.sable.SableCommonLink.onPlayerLogin(player);
				dev.cubism.compat.sable.ShipLinkSavedData.get(server).syncPlayer(player);
			}
			if (SeamLayout.of(server.overworld()) != null) {
				PlanetRegistry.rebuildFromServer();
				CubeSettings settings = CubeSettings.of(server.overworld().getChunkSource().getGenerator());
				int[] depths = settings.layerDepths();
				ServerLevel nether = server.getLevel(Level.NETHER);
				PacketDistributor.sendToPlayer(player, new SeamPayload(settings.diameterChunks(), settings.edgeRounding(), depths[0], depths[1], nether != null && SeamLayout.of(nether) != null));
				ServerLevel spaceLevel = server.getLevel(CubismMod.SPACE_DIMENSION);
				long beltSeed = spaceLevel != null
					? spaceLevel.getChunkSource().randomState().getOrCreateRandomFactory(dev.cubism.worldgen.SpaceChunkGenerator.ASTEROID_RANDOM_ID).at(0, 0, 0).nextLong()
					: 0L;
				PacketDistributor.sendToPlayer(player, new PlanetsPayload(PlanetRegistry.all(false), beltSeed));
				// Maps are made in the background and go out when ready.
				for (ResourceKey<Level> dim : SeamLayout.serverLevels().keySet()) {
					ServerLevel planetLevel = server.getLevel(dim);
					if (planetLevel == null) {
						continue;
					}
					PlanetMap.of(planetLevel).thenAccept(data -> server.execute(() -> {
						if (!player.hasDisconnected()) {
							PacketDistributor.sendToPlayer(player, new PlanetPayload(dim, data));
						}
					})).exceptionally(error -> {
						org.slf4j.LoggerFactory.getLogger("cubism").error("The planet map failed for {}", dim.location(), error);
						return null;
					});
				}
			}
		});
	}
}
