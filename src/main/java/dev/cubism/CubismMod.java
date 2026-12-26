package dev.cubism;

import dev.cubism.core.CoreBlocks;
import dev.cubism.core.CoreCavern;
import dev.cubism.core.CoreTabs;
import dev.cubism.cube.CubePlanetMath;
import dev.cubism.gravity.GravityLock;
import dev.cubism.loot.ExtraItemSources;
import dev.cubism.network.CubeNetworking;
import dev.cubism.seam.SeamCrossing;
import dev.cubism.seam.SeamLight;
import dev.cubism.seam.SeamTrackingView;
import dev.cubism.space.SpaceResources;
import dev.cubism.suits.EnvironmentHazardHandler;
import dev.cubism.suits.SpaceSuits;
import dev.cubism.worldgen.SpaceChunkGenerator;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Comparator;

@Mod(CubismMod.MOD_ID)
public class CubismMod {
	public static final String MOD_ID = "cubism";
	public static final boolean SABLE = net.neoforged.fml.ModList.get().isLoaded("sable");
	private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	public static final ResourceKey<WorldPreset> CUBE_PRESET = ResourceKey.create(
		Registries.WORLD_PRESET,
		ResourceLocation.fromNamespaceAndPath(MOD_ID, "cube")
	);

	public static final ResourceKey<net.minecraft.world.level.Level> SPACE_DIMENSION = ResourceKey.create(
		Registries.DIMENSION,
		ResourceLocation.fromNamespaceAndPath(MOD_ID, "space")
	);

	public static final ResourceKey<net.minecraft.world.level.Level> SUN_DIMENSION = ResourceKey.create(
		Registries.DIMENSION,
		ResourceLocation.fromNamespaceAndPath(MOD_ID, "sun")
	);

	public static final ResourceLocation SPACE_EFFECTS = ResourceLocation.fromNamespaceAndPath(MOD_ID, "space");
	public static final ResourceLocation SUN_EFFECTS = ResourceLocation.fromNamespaceAndPath(MOD_ID, "sun");

	public static final ResourceKey<DimensionType> CUBE_OVERWORLD_TYPE = ResourceKey.create(
		Registries.DIMENSION_TYPE,
		ResourceLocation.fromNamespaceAndPath(MOD_ID, "cube_overworld")
	);

	/** The type of a cube overworld whose column reaches down to {@code minY}, see {@link CubePlanetMath#columnMinY}. */
	public static ResourceKey<DimensionType> cubeOverworldType(int minY) {
		return minY == CubePlanetMath.COLUMN_MIN_Y
			? CUBE_OVERWORLD_TYPE
			: ResourceKey.create(Registries.DIMENSION_TYPE, ResourceLocation.fromNamespaceAndPath(MOD_ID, "cube_overworld_" + -minY));
	}

	public static boolean isCubeOverworld(Holder<DimensionType> type) {
		return type.unwrapKey().filter(key -> key.location().getNamespace().equals(MOD_ID) && key.location().getPath().startsWith("cube_overworld")).isPresent();
	}

	/** Noise settings that make a vanilla noise generator store the cube as six face regions joined by seams. */
	public static final ResourceKey<NoiseGeneratorSettings> SEAM_SETTINGS = ResourceKey.create(
		Registries.NOISE_SETTINGS,
		ResourceLocation.fromNamespaceAndPath(MOD_ID, "seam")
	);

	/** The vanilla Nether on the faces of a small core, see {@code SeamLayout#nether}. */
	public static final ResourceKey<NoiseGeneratorSettings> NETHER_SEAM_SETTINGS = ResourceKey.create(
		Registries.NOISE_SETTINGS,
		ResourceLocation.fromNamespaceAndPath(MOD_ID, "seam_nether")
	);

	/** Keeps seam chunks loaded. It expires unless {@link SeamTrackingView#refreshTickets} runs again within its timeout. */
	public static final TicketType<ChunkPos> SEAM_TICKET = TicketType.create(
		"cubism:seam", Comparator.comparingLong(ChunkPos::toLong), 3 * SeamTrackingView.REFRESH_TICKS
	);
	/** Runs entities and block ticks in the seam chunks within simulation distance, refreshed like {@link #SEAM_TICKET}. */
	public static final TicketType<ChunkPos> SEAM_SIMULATION_TICKET = TicketType.create(
		"cubism:seam_simulation", Comparator.comparingLong(ChunkPos::toLong), 3 * SeamTrackingView.REFRESH_TICKS
	);

	/** Added to every biome. The feature acts only in the overworld cube. */
	public static final ResourceKey<PlacedFeature> CORE_CAVERN = ResourceKey.create(
		Registries.PLACED_FEATURE,
		ResourceLocation.fromNamespaceAndPath(MOD_ID, "core_cavern")
	);

	private static final DeferredRegister<Feature<?>> FEATURES = DeferredRegister.create(Registries.FEATURE, MOD_ID);

	static {
		FEATURES.register("core_cavern", CoreCavern::new);
	}

	public CubismMod(IEventBus modEventBus, Dist dist) {
		FEATURES.register(modEventBus);
		SpaceChunkGenerator.register(modEventBus);
		CoreBlocks.register(modEventBus);
		SpaceResources.register(modEventBus);
		dev.cubism.gas.GasFluids.register(modEventBus);
		dev.cubism.gas.SkyMantaEntity.register(modEventBus);
		dev.cubism.gas.GasHarvesterBlockEntity.register(modEventBus);
		ExtraItemSources.register(modEventBus);
		GravityLock.register(modEventBus);
		SpaceSuits.register(modEventBus);
		CoreTabs.register(modEventBus);
		EnvironmentHazardHandler.register();
		CubeNetworking.register(modEventBus);
		if (SABLE && net.neoforged.fml.ModList.get().isLoaded("corpse")) {
			dev.cubism.compat.corpse.CorpseSableCompat.register();
		}
		if (net.neoforged.fml.ModList.get().isLoaded("offroad")) {
			dev.cubism.compat.offroad.OffroadCompat.register(modEventBus);
		}

		NeoForge.EVENT_BUS.addListener((ChunkEvent.Load event) -> {
			if (event.getLevel() instanceof ServerLevel level && event.getChunk() instanceof LevelChunk chunk) {
				SeamLight.onChunkLoad(level, chunk);
			}
		});
		NeoForge.EVENT_BUS.addListener((LevelTickEvent.Post event) -> {
			if (event.getLevel() instanceof ServerLevel level) {
				SeamCrossing.tick(level);
				dev.cubism.space.SpaceTransition.tick(level);
				if (SABLE) {
					dev.cubism.compat.sable.SeamSubLevels.tickPendingMounts(level);
					dev.cubism.compat.sable.SpaceGhostSubLevelSync.tick(level);
					dev.cubism.compat.sable.ShipLinkSavedData.tickLevel(level);
					dev.cubism.compat.sable.ShipRecallService.tick(level);
				}
				if (level.getGameTime() % SeamTrackingView.REFRESH_TICKS == 0) {
					SeamTrackingView.refreshTickets(level);
				}
			}
		});
		NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.server.ServerStoppedEvent event) -> {
			dev.cubism.space.SpaceTransition.clear();
			if (SABLE) {
				dev.cubism.compat.sable.SeamSubLevels.clearPendingMounts();
				dev.cubism.compat.sable.SpaceGhostSubLevelSync.clear();
				dev.cubism.compat.sable.ShipRecallService.clear();
			}
		});
		NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.AddReloadListenerEvent event) -> {
			event.addListener((net.minecraft.server.packs.resources.ResourceManagerReloadListener) resourceManager -> {
				dev.cubism.space.PlanetRegistry.loadDefinitions(resourceManager);
				dev.cubism.space.PlanetRegistry.rebuildFromServer();
			});
		});
		NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.EntityJoinLevelEvent event) -> {
			if (!event.getLevel().isClientSide() && event.getEntity() instanceof net.minecraft.world.entity.LivingEntity living) {
				applyPlanetAttributes(living, event.getLevel());
			}
		});
		NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerChangedDimensionEvent event) -> {
			applyPlanetAttributes(event.getEntity(), event.getEntity().level());
		});
		NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerRespawnEvent event) -> {
			applyPlanetAttributes(event.getEntity(), event.getEntity().level());
		});
		NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent event) -> {
			if (event.getDimension().equals(net.minecraft.world.level.Level.END)) {
				event.setCanceled(true);
			} else if (event.getDimension().equals(net.minecraft.world.level.Level.NETHER)
				&& event.getEntity().portalProcess != null
				&& event.getEntity().portalProcess.isInsidePortalThisTick()) {
				event.setCanceled(true);
			}
		});
		NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.level.BlockEvent.PortalSpawnEvent event) -> {
			event.setCanceled(true);
		});
		NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock event) -> {
			if (event.getItemStack().is(net.minecraft.world.item.Items.ENDER_EYE)
				&& event.getLevel().getBlockState(event.getPos()).is(net.minecraft.world.level.block.Blocks.END_PORTAL_FRAME)) {
				event.setCanceled(true);
				event.setCancellationResult(net.minecraft.world.InteractionResult.FAIL);
			}
		});

		if (dist.isClient()) {
			dev.cubism.client.CubismClient.init(modEventBus);
		}
	}

	private static final ResourceLocation PLANET_GRAVITY_ID = ResourceLocation.fromNamespaceAndPath(MOD_ID, "planet_gravity");
	private static final ResourceLocation PLANET_SAFE_FALL_ID = ResourceLocation.fromNamespaceAndPath(MOD_ID, "planet_safe_fall");

	private static void applyPlanetAttributes(net.minecraft.world.entity.LivingEntity entity, net.minecraft.world.level.Level level) {
		var gravityAttr = entity.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.GRAVITY);
		var safeFallAttr = entity.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.SAFE_FALL_DISTANCE);
		dev.cubism.space.PlanetRegistry.PlanetEntry entry = dev.cubism.space.PlanetRegistry.byDimension(level.dimension(), false);
		float gMult = entry != null ? entry.gravityMultiplier() : 1.0F;
		boolean defaultGravity = dev.cubism.space.PlanetRegistry.isSpace(level) || Math.abs(gMult - 1.0F) < 1.0E-4F;
		if (gravityAttr != null) {
			gravityAttr.removeModifier(PLANET_GRAVITY_ID);
			if (!defaultGravity) {
				gravityAttr.addTransientModifier(new net.minecraft.world.entity.ai.attributes.AttributeModifier(
					PLANET_GRAVITY_ID, gMult - 1.0,
					net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL
				));
			}
		}
		if (safeFallAttr != null) {
			safeFallAttr.removeModifier(PLANET_SAFE_FALL_ID);
			if (!defaultGravity && gMult < 1.0F) {
				double safeFallMult = (1.0 / Math.max(0.1, gMult)) - 1.0;
				safeFallAttr.addTransientModifier(new net.minecraft.world.entity.ai.attributes.AttributeModifier(
					PLANET_SAFE_FALL_ID, safeFallMult,
					net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL
				));
			}
		}
	}
}
