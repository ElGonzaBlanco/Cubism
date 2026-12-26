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
		modEventBus.addListener((net.neoforged.neoforge.client.event.RegisterGuiLayersEvent event) -> {
			event.registerAboveAll(
				net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("cubism", "space_boundary"),
				dev.cubism.client.render.SpaceBoundaryHud::render
			);
			event.registerAboveAll(
				net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("cubism", "ship_waypoint"),
				dev.cubism.client.render.ShipWaypointHud::render
			);
		});
		modEventBus.addListener((net.neoforged.neoforge.client.event.RegisterDimensionSpecialEffectsEvent event) -> {
			event.register(dev.cubism.CubismMod.SPACE_EFFECTS, new net.minecraft.client.renderer.DimensionSpecialEffects(Float.NaN, false, net.minecraft.client.renderer.DimensionSpecialEffects.SkyType.NORMAL, false, false) {
				@Override
				public net.minecraft.world.phys.Vec3 getBrightnessDependentFogColor(net.minecraft.world.phys.Vec3 fogColor, float brightness) {
					return net.minecraft.world.phys.Vec3.ZERO;
				}

				@Override
				public boolean isFoggyAt(int x, int y) {
					return false;
				}
			});
			event.register(
				net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("cubism", "freezing_planet"),
				new net.minecraft.client.renderer.DimensionSpecialEffects.OverworldEffects() {
					@Override
					public net.minecraft.world.phys.Vec3 getBrightnessDependentFogColor(net.minecraft.world.phys.Vec3 fogColor, float brightness) {
						return fogColor.scale(0.55F + 0.45F * brightness);
					}

					@Override
					public boolean isFoggyAt(int x, int y) {
						return true;
					}
				}
			);
			event.register(
				dev.cubism.CubismMod.SUN_EFFECTS,
				new net.minecraft.client.renderer.DimensionSpecialEffects.OverworldEffects() {
					@Override
					public net.minecraft.world.phys.Vec3 getBrightnessDependentFogColor(net.minecraft.world.phys.Vec3 fogColor, float brightness) {
						return fogColor;
					}

					@Override
					public boolean isFoggyAt(int x, int y) {
						return false;
					}
				}
			);
		});

		modEventBus.addListener((net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent event) -> {
			event.registerFluidType(new net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions() {
				private static final net.minecraft.resources.ResourceLocation STILL = net.minecraft.resources.ResourceLocation.withDefaultNamespace("block/water_still");
				private static final net.minecraft.resources.ResourceLocation FLOW = net.minecraft.resources.ResourceLocation.withDefaultNamespace("block/water_flow");

				@Override
				public net.minecraft.resources.ResourceLocation getStillTexture() {
					return STILL;
				}

				@Override
				public net.minecraft.resources.ResourceLocation getFlowingTexture() {
					return FLOW;
				}

				@Override
				public int getTintColor() {
					return 0xD8E08A3C;
				}

				@Override
				public org.joml.Vector3f modifyFogColor(
					net.minecraft.client.Camera camera, float partialTick, ClientLevel level,
					int renderDistance, float darkenWorldAmount, org.joml.Vector3f fluidFogColor
				) {
					return new org.joml.Vector3f(0.76F, 0.45F, 0.20F);
				}

				@Override
				public void modifyFogRender(
					net.minecraft.client.Camera camera, net.minecraft.client.renderer.FogRenderer.FogMode mode,
					float renderDistance, float partialTick, float nearDistance, float farDistance,
					com.mojang.blaze3d.shaders.FogShape shape
				) {
					com.mojang.blaze3d.systems.RenderSystem.setShaderFogShape(com.mojang.blaze3d.shaders.FogShape.SPHERE);
					com.mojang.blaze3d.systems.RenderSystem.setShaderFogStart(2.0F);
					com.mojang.blaze3d.systems.RenderSystem.setShaderFogEnd(16.0F);
				}
			}, dev.cubism.gas.GasFluids.DENSE_GAS_TYPE.get());

			event.registerFluidType(new net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions() {
				private static final net.minecraft.resources.ResourceLocation STILL = net.minecraft.resources.ResourceLocation.withDefaultNamespace("block/water_still");
				private static final net.minecraft.resources.ResourceLocation FLOW = net.minecraft.resources.ResourceLocation.withDefaultNamespace("block/water_flow");

				@Override
				public net.minecraft.resources.ResourceLocation getStillTexture() {
					return STILL;
				}

				@Override
				public net.minecraft.resources.ResourceLocation getFlowingTexture() {
					return FLOW;
				}

				@Override
				public int getTintColor() {
					return 0xE8F0A850;
				}
			}, dev.cubism.gas.GasFluids.CONDENSED_GAS_TYPE.get());
		});
		modEventBus.addListener((net.neoforged.fml.event.lifecycle.FMLClientSetupEvent event) -> {
			event.enqueueWork(() -> {
				net.minecraft.client.renderer.ItemBlockRenderTypes.setRenderLayer(
					dev.cubism.gas.GasFluids.DENSE_GAS.get(), net.minecraft.client.renderer.RenderType.translucent()
				);
				net.minecraft.client.renderer.ItemBlockRenderTypes.setRenderLayer(
					dev.cubism.gas.GasFluids.DENSE_GAS_FLOWING.get(), net.minecraft.client.renderer.RenderType.translucent()
				);
				net.minecraft.client.renderer.ItemBlockRenderTypes.setRenderLayer(
					dev.cubism.gas.GasFluids.CONDENSED_GAS.get(), net.minecraft.client.renderer.RenderType.translucent()
				);
				net.minecraft.client.renderer.ItemBlockRenderTypes.setRenderLayer(
					dev.cubism.gas.GasFluids.CONDENSED_GAS_FLOWING.get(), net.minecraft.client.renderer.RenderType.translucent()
				);
			});
		});

		modEventBus.addListener((net.neoforged.neoforge.client.event.EntityRenderersEvent.RegisterRenderers event) -> {
			event.registerEntityRenderer(dev.cubism.gas.SkyMantaEntity.TYPE.get(), dev.cubism.client.gas.SkyMantaRenderer::new);
		});
		modEventBus.addListener((net.neoforged.neoforge.client.event.EntityRenderersEvent.RegisterLayerDefinitions event) -> {
			event.registerLayerDefinition(
				dev.cubism.client.gas.SkyMantaModel.LAYER_LOCATION,
				dev.cubism.client.gas.SkyMantaModel::createBodyLayer
			);
		});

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
				if (SeamClient.SABLE) {
					event.getDispatcher().register(
						Commands.literal("cubereentry")
							.then(Commands.literal("off").executes(ctx -> { dev.cubism.client.compat.sable.SableOrbitVfx.debugMode = 0; return 1; }))
							.then(Commands.literal("plasma").executes(ctx -> { dev.cubism.client.compat.sable.SableOrbitVfx.debugMode = 1; return 1; }))
							.then(Commands.literal("cone").executes(ctx -> { dev.cubism.client.compat.sable.SableOrbitVfx.debugMode = 2; return 1; }))
							.then(Commands.literal("both").executes(ctx -> { dev.cubism.client.compat.sable.SableOrbitVfx.debugMode = 3; return 1; }))
					);
				}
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
		CubeNetworking.planetsHandler = payload -> {
			dev.cubism.space.PlanetRegistry.setClient(payload.planets());
			dev.cubism.client.render.AsteroidRingView.setBeltSeed(payload.beltSeed());
			SeamLayout overworld = SeamLayout.ofClient(net.minecraft.world.level.Level.OVERWORLD);
			for (dev.cubism.space.PlanetRegistry.PlanetEntry entry : payload.planets()) {
				if (SeamLayout.ofClient(entry.dimension()) != null) {
					continue;
				}
				if (entry.nether()) {
					if (overworld != null) {
						SeamLayout.registerClient(entry.dimension(), SeamLayout.nether(overworld));
					}
				} else {
					SeamLayout.registerClient(entry.dimension(), new SeamLayout(
						entry.diameterChunks(), entry.deepslateDepth(), entry.coreDepth()
					).setEdgeRounding(entry.edgeRounding()));
				}
			}
			ClientLevel level = Minecraft.getInstance().level;
			SeamClient.layout = level == null ? null : SeamLayout.of(level);
		};

		NeoForge.EVENT_BUS.addListener(dev.cubism.client.render.OverworldRingView::onRenderStage);
		if (SeamClient.SABLE) {
			CubeNetworking.subLevelCrossHandler = dev.cubism.client.compat.sable.SableClientRender::handleCross;
			CubeNetworking.spaceGhostSyncHandler = dev.cubism.client.compat.sable.SpaceGhostSubLevels::handleSync;
			CubeNetworking.spaceGhostPoseHandler = dev.cubism.client.compat.sable.SpaceGhostSubLevels::handlePose;
			CubeNetworking.spaceGhostRemoveHandler = dev.cubism.client.compat.sable.SpaceGhostSubLevels::handleRemove;
			NeoForge.EVENT_BUS.addListener(dev.cubism.client.compat.sable.SpaceGhostSubLevels::onRenderStage);
			NeoForge.EVENT_BUS.addListener(dev.cubism.client.compat.sable.SableOrbitVfx::onClientTick);
			NeoForge.EVENT_BUS.addListener(dev.cubism.client.compat.sable.SableOrbitVfx::onRenderStage);
		}
		CubeNetworking.shipWaypointHandler = dev.cubism.client.render.ShipWaypointHud::setWaypoint;
		CubeNetworking.seamlessTransitionHandler = payload -> {
			if (payload.active()) {
				SeamlessSpaceTransition.begin();
			} else {
				SeamlessSpaceTransition.end();
			}
		};
		NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> {
			dev.cubism.client.render.ShipWaypointHud.clear();
		});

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
				CubeFlight.reset();
				SeamClient.layout = SeamLayout.of(level);
				PlanetView.ensurePlaceholderTexture();
				dev.cubism.client.render.SkyReflectionAtlas.ensureTexture();
				if (SeamClient.SABLE) {
					dev.cubism.client.compat.sable.SableOrbitVfx.clear();
					if (!dev.cubism.space.PlanetRegistry.isSpace(level)) {
						dev.cubism.client.compat.sable.SpaceGhostSubLevels.clear();
					}
				}
			}
		});

		NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post event) -> {
			SeamlessSpaceTransition.tick();
			Minecraft client = Minecraft.getInstance();
			if (!client.isPaused() && client.player != null && client.level != null
				&& client.player.tickCount % 100 == 0
				&& client.player.getTicksFrozen() > 40
				&& dev.cubism.suits.EnvironmentHazardHandler.isCold(client.level)) {
				client.player.playSound(net.minecraft.sounds.SoundEvents.BREEZE_IDLE_AIR, 0.25F, 0.85F);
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
			dev.cubism.client.render.SkyReflectionAtlas.close();
			SeamlessSpaceTransition.clear();
			if (SeamClient.SABLE) {
				dev.cubism.client.compat.sable.SableOrbitVfx.close();
			}
		});
	}
}
