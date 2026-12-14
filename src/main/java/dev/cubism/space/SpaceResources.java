package dev.cubism.space;

import dev.cubism.CubismMod;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Blocks and items harvested from orbital asteroids, outer planets, and planetary crusts. */
public final class SpaceResources {
	private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(CubismMod.MOD_ID);
	private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(CubismMod.MOD_ID);

	public static final TagKey<Block> PLANETARY_CRUST_TAG = TagKey.create(
		Registries.BLOCK,
		ResourceLocation.fromNamespaceAndPath(CubismMod.MOD_ID, "planetary_crust")
	);

	public static final DeferredBlock<Block> SPACE_ORE = BLOCKS.register(
		"space_ore",
		() -> new Block(
			BlockBehaviour.Properties.ofFullCopy(Blocks.DEEPSLATE_IRON_ORE)
				.strength(3.5F, 6.0F)
				.requiresCorrectToolForDrops()
				.lightLevel(state -> 5)
		)
	);
	public static final DeferredItem<Item> SPACE_ORE_ITEM = ITEMS.register(
		"space_ore", () -> new BlockItem(SPACE_ORE.get(), new Item.Properties())
	);

	public static final DeferredItem<Item> RAW_SPACE_ORE = ITEMS.register(
		"raw_space_ore", () -> new Item(new Item.Properties())
	);

	public static final DeferredItem<Item> SPACE_INGOT = ITEMS.register(
		"space_ingot", () -> new Item(new Item.Properties())
	);

	public static final DeferredBlock<Block> DENSE_ICE_ORE = BLOCKS.register(
		"dense_ice_ore",
		() -> new Block(
			BlockBehaviour.Properties.ofFullCopy(Blocks.DEEPSLATE_IRON_ORE)
				.strength(3.5F, 6.0F)
				.requiresCorrectToolForDrops()
		)
	);
	public static final DeferredItem<Item> DENSE_ICE_ORE_ITEM = ITEMS.register(
		"dense_ice_ore", () -> new BlockItem(DENSE_ICE_ORE.get(), new Item.Properties())
	);

	public static final DeferredItem<Item> DENSE_ICE_ALLOY = ITEMS.register(
		"dense_ice_alloy", () -> new Item(new Item.Properties())
	);

	public static final DeferredBlock<Block> NETHER_CRUST = BLOCKS.register(
		"nether_crust", PlanetaryCrustBlock::new
	);
	public static final DeferredItem<Item> NETHER_CRUST_ITEM = ITEMS.register(
		"nether_crust", () -> new BlockItem(NETHER_CRUST.get(), new Item.Properties())
	);

	public static final DeferredBlock<Block> SUB_CRUST_ORE = BLOCKS.register(
		"sub_crust_ore",
		() -> new Block(
			BlockBehaviour.Properties.ofFullCopy(Blocks.NETHER_GOLD_ORE)
				.strength(4.0F, 6.0F)
				.requiresCorrectToolForDrops()
		)
	);
	public static final DeferredItem<Item> SUB_CRUST_ORE_ITEM = ITEMS.register(
		"sub_crust_ore", () -> new BlockItem(SUB_CRUST_ORE.get(), new Item.Properties())
	);

	public static final DeferredItem<Item> RAW_SUB_CRUST_METAL = ITEMS.register(
		"raw_sub_crust_metal", () -> new Item(new Item.Properties())
	);

	public static final DeferredItem<Item> SUB_CRUST_INGOT = ITEMS.register(
		"sub_crust_ingot", () -> new Item(new Item.Properties())
	);

	public static final DeferredBlock<Block> PLANETARY_CUTTING_WHEEL = BLOCKS.register(
		"planetary_cutting_wheel",
		() -> {
			BlockBehaviour.Properties props = BlockBehaviour.Properties.ofFullCopy(Blocks.IRON_BLOCK)
				.strength(5.0F, 12.0F)
				.noOcclusion();
			return ModList.get().isLoaded("offroad")
				? dev.cubism.compat.offroad.OffroadCompat.createPlanetaryWheelBlock(props)
				: new Block(props);
		}
	);
	public static final DeferredItem<Item> PLANETARY_CUTTING_WHEEL_ITEM = ITEMS.register(
		"planetary_cutting_wheel", () -> new BlockItem(PLANETARY_CUTTING_WHEEL.get(), new Item.Properties())
	);

	private SpaceResources() {}

	public static void register(IEventBus modEventBus) {
		BLOCKS.register(modEventBus);
		ITEMS.register(modEventBus);
	}
}
