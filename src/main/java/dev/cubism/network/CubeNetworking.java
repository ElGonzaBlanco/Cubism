package dev.cubism.network;

import dev.cubism.CubismMod;
import dev.cubism.cube.SeamLayout;
import dev.cubism.worldgen.CubeSettings;
import dev.cubism.worldgen.PlanetMap;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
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
	public static Consumer<SubLevelCrossPayload> subLevelCrossHandler = p -> {};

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

	/** The coarse map of the surface for the view from space, see {@link dev.cubism.worldgen.PlanetMap}. */
	public record PlanetPayload(byte[] data) implements CustomPacketPayload {
		public static final Type<PlanetPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CubismMod.MOD_ID, "planet"));
		public static final StreamCodec<RegistryFriendlyByteBuf, PlanetPayload> CODEC = StreamCodec.composite(
			ByteBufCodecs.BYTE_ARRAY, PlanetPayload::data,
			PlanetPayload::new
		);

		@Override
		public Type<PlanetPayload> type() {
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
			registrar.playToClient(SubLevelCrossPayload.TYPE, SubLevelCrossPayload.CODEC, (payload, context) -> subLevelCrossHandler.accept(payload));
		});

		NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event) -> {
			PlanetMap.clear();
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

		NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent event) -> {
			if (!(event.getEntity() instanceof ServerPlayer player)) {
				return;
			}
			MinecraftServer server = player.server;
			if (SeamLayout.of(server.overworld()) != null) {
				CubeSettings settings = CubeSettings.of(server.overworld().getChunkSource().getGenerator());
				int[] depths = settings.layerDepths();
				ServerLevel nether = server.getLevel(Level.NETHER);
				PacketDistributor.sendToPlayer(player, new SeamPayload(settings.diameterChunks(), settings.edgeRounding(), depths[0], depths[1], nether != null && SeamLayout.of(nether) != null));
				// The map is made in the background and goes out when it is ready.
				PlanetMap.of(server.overworld()).thenAccept(data -> server.execute(() -> {
					if (!player.hasDisconnected()) {
						PacketDistributor.sendToPlayer(player, new PlanetPayload(data));
					}
				})).exceptionally(error -> {
					org.slf4j.LoggerFactory.getLogger("cubism").error("The planet map failed", error);
					return null;
				});
			}
		});
	}
}
