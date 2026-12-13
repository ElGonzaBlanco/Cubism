package dev.cubism.core;

import dev.cubism.CubismMod;
import dev.cubism.ship.ShipRecallPadBlock;
import dev.cubism.ship.ShipTransponderBlock;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/** The blocks of the core cavern, see {@link CoreCavern}. */
public final class CoreBlocks {
	private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(CubismMod.MOD_ID);
	private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(CubismMod.MOD_ID);

	/** Acts as bedrock in every way except that it grows heavy cores. */
	public static final DeferredBlock<Block> BUDDING_BEDROCK = BLOCKS.register(
		"budding_bedrock", () -> new BuddingBedrockBlock(BlockBehaviour.Properties.ofFullCopy(Blocks.BEDROCK).randomTicks())
	);
	public static final DeferredItem<Item> BUDDING_BEDROCK_ITEM = ITEMS.register(
		"budding_bedrock", () -> new BlockItem(BUDDING_BEDROCK.get(), new Item.Properties())
	);

	public static final DeferredBlock<Block> SHIP_TRANSPONDER = BLOCKS.register(
		"ship_transponder", () -> new ShipTransponderBlock(BlockBehaviour.Properties.ofFullCopy(Blocks.IRON_BLOCK).strength(3.0F, 6.0F))
	);
	public static final DeferredItem<Item> SHIP_TRANSPONDER_ITEM = ITEMS.register(
		"ship_transponder", () -> new BlockItem(SHIP_TRANSPONDER.get(), new Item.Properties())
	);

	public static final DeferredBlock<Block> SHIP_RECALL_PAD = BLOCKS.register(
		"ship_recall_pad", () -> new ShipRecallPadBlock(BlockBehaviour.Properties.ofFullCopy(Blocks.IRON_BLOCK).strength(3.0F, 6.0F))
	);
	public static final DeferredItem<Item> SHIP_RECALL_PAD_ITEM = ITEMS.register(
		"ship_recall_pad", () -> new BlockItem(SHIP_RECALL_PAD.get(), new Item.Properties())
	);

	private CoreBlocks() {}

	public static void register(IEventBus modEventBus) {
		BLOCKS.register(modEventBus);
		ITEMS.register(modEventBus);
		modEventBus.addListener((BuildCreativeModeTabContentsEvent event) -> {
			if (event.getTabKey() == CreativeModeTabs.NATURAL_BLOCKS) {
				event.insertAfter(
					new ItemStack(Items.BUDDING_AMETHYST),
					new ItemStack(BUDDING_BEDROCK_ITEM.get()),
					CreativeModeTab.TabVisibility.PARENT_AND_SEARCH_TABS
				);
			}
		});
	}
}
