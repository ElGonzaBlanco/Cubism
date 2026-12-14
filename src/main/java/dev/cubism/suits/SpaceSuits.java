package dev.cubism.suits;

import dev.cubism.CubismMod;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.Unbreakable;
import net.minecraft.world.item.crafting.Ingredient;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.EnumMap;
import java.util.List;

/**
 * Unbreakable progression suits: Tier 0 Space Suit (vacuum & underwater O2) and Tier 1 Cold Suit (vacuum O2 + extreme cold immunity).
 */
public final class SpaceSuits {
	private static final DeferredRegister<ArmorMaterial> ARMOR_MATERIALS = DeferredRegister.create(Registries.ARMOR_MATERIAL, CubismMod.MOD_ID);
	private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(CubismMod.MOD_ID);

	public static final TagKey<Item> SPACE_HELMETS_TAG = TagKey.create(Registries.ITEM, id("space_helmets"));
	public static final TagKey<Item> COLD_PROTECTION_TAG = TagKey.create(Registries.ITEM, id("cold_protection"));

	private static final DeferredHolder<ArmorMaterial, ArmorMaterial> SPACE_SUIT_MATERIAL = ARMOR_MATERIALS.register(
		"space_suit",
		() -> new ArmorMaterial(
			Util.make(new EnumMap<>(ArmorItem.Type.class), map -> {
				map.put(ArmorItem.Type.HELMET, 2);
				map.put(ArmorItem.Type.CHESTPLATE, 5);
				map.put(ArmorItem.Type.LEGGINGS, 4);
				map.put(ArmorItem.Type.BOOTS, 2);
			}),
			12, SoundEvents.ARMOR_EQUIP_IRON,
			() -> Ingredient.EMPTY,
			List.of(new ArmorMaterial.Layer(id("space_suit"))),
			0.5F, 0.0F
		)
	);

	private static final DeferredHolder<ArmorMaterial, ArmorMaterial> COLD_SUIT_MATERIAL = ARMOR_MATERIALS.register(
		"cold_suit",
		() -> new ArmorMaterial(
			Util.make(new EnumMap<>(ArmorItem.Type.class), map -> {
				map.put(ArmorItem.Type.HELMET, 3);
				map.put(ArmorItem.Type.CHESTPLATE, 6);
				map.put(ArmorItem.Type.LEGGINGS, 5);
				map.put(ArmorItem.Type.BOOTS, 3);
			}),
			15, SoundEvents.ARMOR_EQUIP_DIAMOND,
			() -> Ingredient.EMPTY,
			List.of(new ArmorMaterial.Layer(id("cold_suit"))),
			1.5F, 0.05F
		)
	);

	public static final DeferredItem<Item> SPACE_HELMET = registerPiece("space_helmet", SPACE_SUIT_MATERIAL, ArmorItem.Type.HELMET, false);
	public static final DeferredItem<Item> SPACE_CHESTPLATE = registerPiece("space_chestplate", SPACE_SUIT_MATERIAL, ArmorItem.Type.CHESTPLATE, false);
	public static final DeferredItem<Item> SPACE_LEGGINGS = registerPiece("space_leggings", SPACE_SUIT_MATERIAL, ArmorItem.Type.LEGGINGS, false);
	public static final DeferredItem<Item> SPACE_BOOTS = registerPiece("space_boots", SPACE_SUIT_MATERIAL, ArmorItem.Type.BOOTS, false);

	public static final DeferredItem<Item> COLD_HELMET = registerPiece("cold_helmet", COLD_SUIT_MATERIAL, ArmorItem.Type.HELMET, true);
	public static final DeferredItem<Item> COLD_CHESTPLATE = registerPiece("cold_chestplate", COLD_SUIT_MATERIAL, ArmorItem.Type.CHESTPLATE, true);
	public static final DeferredItem<Item> COLD_LEGGINGS = registerPiece("cold_leggings", COLD_SUIT_MATERIAL, ArmorItem.Type.LEGGINGS, true);
	public static final DeferredItem<Item> COLD_BOOTS = registerPiece("cold_boots", COLD_SUIT_MATERIAL, ArmorItem.Type.BOOTS, true);

	private SpaceSuits() {}

	private static DeferredItem<Item> registerPiece(String name, Holder<ArmorMaterial> material, ArmorItem.Type type, boolean coldTier) {
		return ITEMS.register(name, () -> new SpaceSuitArmorItem(material, type, new Item.Properties(), coldTier));
	}

	public static void register(IEventBus modEventBus) {
		ARMOR_MATERIALS.register(modEventBus);
		ITEMS.register(modEventBus);
		modEventBus.addListener((BuildCreativeModeTabContentsEvent event) -> {
			if (event.getTabKey() == CreativeModeTabs.COMBAT) {
				ItemStack anchor = new ItemStack(Items.TURTLE_HELMET);
				for (DeferredItem<Item> piece : List.of(
					COLD_BOOTS, COLD_LEGGINGS, COLD_CHESTPLATE, COLD_HELMET,
					SPACE_BOOTS, SPACE_LEGGINGS, SPACE_CHESTPLATE, SPACE_HELMET
				)) {
					event.insertAfter(anchor, new ItemStack(piece.get()), CreativeModeTab.TabVisibility.PARENT_AND_SEARCH_TABS);
				}
			}
		});
	}

	private static ResourceLocation id(String path) {
		return ResourceLocation.fromNamespaceAndPath(CubismMod.MOD_ID, path);
	}

	public static final class SpaceSuitArmorItem extends ArmorItem {
		private final boolean coldTier;

		public SpaceSuitArmorItem(Holder<ArmorMaterial> material, Type type, Properties properties, boolean coldTier) {
			super(material, type, properties.stacksTo(1).component(DataComponents.UNBREAKABLE, new Unbreakable(false)));
			this.coldTier = coldTier;
		}

		@Override
		public boolean isDamageable(ItemStack stack) {
			return false;
		}

		@Override
		public net.minecraft.world.item.component.ItemAttributeModifiers getDefaultAttributeModifiers() {
			net.minecraft.world.item.component.ItemAttributeModifiers base = super.getDefaultAttributeModifiers();
			if (!this.coldTier) {
				return base;
			}
			return base.withModifierAdded(
				net.minecraft.world.entity.ai.attributes.Attributes.SUBMERGED_MINING_SPEED,
				new net.minecraft.world.entity.ai.attributes.AttributeModifier(
					id("cold_suit_submerged_mining_" + this.getType().getName()),
					0.2,
					net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_VALUE
				),
				net.minecraft.world.entity.EquipmentSlotGroup.bySlot(this.getEquipmentSlot())
			);
		}

		@Override
		public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltipComponents, TooltipFlag tooltipFlag) {
			if (this.coldTier) {
				tooltipComponents.add(
					Component.translatable("tooltip.cubism.cold_suit").withStyle(ChatFormatting.AQUA)
						.append(Component.translatable("tooltip.cubism.cold_suit.extra").withStyle(ChatFormatting.GRAY))
				);
			} else {
				tooltipComponents.add(Component.translatable("tooltip.cubism.space_suit").withStyle(ChatFormatting.GRAY));
			}
		}
	}
}
