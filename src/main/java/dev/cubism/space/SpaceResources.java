package dev.cubism.space;

import dev.cubism.CubismMod;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Blocks and items harvested from the orbital asteroid belt in {@code cubism:space}. */
public final class SpaceResources {
	private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(CubismMod.MOD_ID);
	private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(CubismMod.MOD_ID);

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

	private SpaceResources() {}

	public static void register(IEventBus modEventBus) {
		BLOCKS.register(modEventBus);
		ITEMS.register(modEventBus);
	}
}
