package dev.cubism.client;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import dev.cubism.client.debug.DebugLight;
import dev.cubism.client.debug.LoadTraceClient;
import dev.cubism.client.render.CubeSky;
import dev.cubism.client.render.PlanetView;
import dev.cubism.client.render.SeamRenderer;
import dev.cubism.cube.CubePlanetMath;
import dev.cubism.cube.SeamLayout;
import dev.cubism.debug.LoadTrace;
import dev.cubism.network.CubeNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.piston.MovingPistonBlock;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;

import java.io.File;

public class CubismClient {
	public static void init(IEventBus modEventBus) {
		LoadTrace.enabled |= ClientConfig.traceLoads;
		CubeSky.init(modEventBus);

		// Debug: writes a trace of the next seconds to logs/cubism-load-<time>.log, with the lines of DebugTrace.
		NeoForge.EVENT_BUS.addListener((RegisterClientCommandsEvent event) -> {
			event.getDispatcher().register(
				Commands.literal("cubetrace").then(Commands.argument("seconds", IntegerArgumentType.integer(1, 600)).executes(context -> {
					LoadTrace.enabled = true;
					LoadTraceClient.begin("/cubetrace");
					LoadTrace.endAfter(IntegerArgumentType.getInteger(context, "seconds") * 1000L);
					context.getSource().sendSuccess(() -> Component.literal("Tracing to logs/cubism-load-*.log"), false);
					return 1;
				})));
			if (ClientConfig.debugCommands) {
				event.getDispatcher().register(
					Commands.literal("cubelight").executes(context -> DebugLight.print()));
				event.getDispatcher().register(
					Commands.literal("cubevoxy").then(Commands.literal("hide").then(
						Commands.argument("mode", IntegerArgumentType.integer(0, 2)).executes(context -> {
							ClientConfig.voxyHide = IntegerArgumentType.getInteger(context, "mode");
							return 1;
						}))).then(Commands.literal("only").then(
						Commands.argument("face", IntegerArgumentType.integer(-1, 6)).executes(context -> {
							ClientConfig.voxyOnly = IntegerArgumentType.getInteger(context, "face");
							return 1;
						}))));
			}
		});

		CubeNetworking.seamHandler = payload -> {
			CubePlanetMath.setEdgeRounding(payload.edgeRounding());
			SeamLayout overworld = new SeamLayout(payload.diameterChunks(), payload.deepslateDepth(), payload.coreDepth());
			SeamLayout.setClient(overworld, payload.cubeNether() ? SeamLayout.nether(overworld) : null);
			ClientLevel level = Minecraft.getInstance().level;
			SeamClient.layout = level == null ? null : SeamLayout.of(level);
		};

		CubeNetworking.planetHandler = PlanetView::receive;

		if (SeamClient.SABLE) {
			CubeNetworking.subLevelCrossHandler = dev.cubism.client.compat.sable.SableClientRender::handleCross;
		}

		CubeNetworking.movingBlockHandler = payload -> {
			ClientLevel level = Minecraft.getInstance().level;
			if (level == null) {
				return;
			}
			BlockPos pos = payload.pos();
			// A move that the client ran itself already has its moving block. A new one would restart the animation.
			if (level.getBlockEntity(pos) instanceof PistonMovingBlockEntity own && own.getMovedState() == payload.movedState()
				&& own.getDirection() == payload.direction() && own.isExtending() == payload.extending()) {
				return;
			}
			// The payload comes before the block update of the same tick.
			level.setBlock(pos, payload.pistonState(), Block.UPDATE_CLIENTS);
			level.setBlockEntity(MovingPistonBlock.newMovingBlockEntity(
				pos, payload.pistonState(), payload.movedState(), payload.direction(), payload.extending(), payload.source()
			));
		};

		// The seam chunks of the old level are of another cube, or of none.
		NeoForge.EVENT_BUS.addListener((LevelEvent.Load event) -> {
			if (event.getLevel() instanceof ClientLevel level) {
				SeamRenderer.clear();
				SeamClient.layout = SeamLayout.of(level);
			}
		});

		if (!FMLEnvironment.production) {
			// Lets test scripts take a screenshot of the game without a keypress: create screenshot.request in the game directory.
			NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> {
				Minecraft client = Minecraft.getInstance();
				File request = new File(client.gameDirectory, "screenshot.request");
				if (request.delete()) {
					Screenshot.grab(client.gameDirectory, client.getMainRenderTarget(), msg -> {});
				}
			});
		}

		NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> {
			PlanetView.clear();
			LoadTrace.end("disconnected");
			SeamClient.layout = null;
			SeamLayout.setClient(null, null);
			SeamRenderer.clear();
			CubeFlight.reset();
			dev.cubism.client.render.FaceLightmaps.close();
			dev.cubism.client.render.CubeClouds.close();
			CubeSky.close();
		});
	}
}
