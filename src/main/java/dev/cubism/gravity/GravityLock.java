package dev.cubism.gravity;

import dev.cubism.CubismMod;
import dev.cubism.cube.SeamLayout;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Mth;
import net.minecraft.Util;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SmithingTemplateItem;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.brewing.RegisterBrewingRecipesEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.EnumMap;
import java.util.List;

/**
 * Steadfast keeps an entity in the region of the face it stands on: it does not cross a diagonal, so its down stays
 * the down of that face. Past the diagonal the collision of the region reads the turned blocks of the next face (see
 * {@code BlockCollisionsMixin}), so the entity walks on that rock as on a wall, under the vanilla pull.
 */
public final class GravityLock {
	private static final DeferredRegister<MobEffect> MOB_EFFECTS = DeferredRegister.create(Registries.MOB_EFFECT, CubismMod.MOD_ID);
	private static final DeferredRegister<Potion> POTIONS = DeferredRegister.create(Registries.POTION, CubismMod.MOD_ID);
	private static final DeferredRegister<ArmorMaterial> ARMOR_MATERIALS = DeferredRegister.create(Registries.ARMOR_MATERIAL, CubismMod.MOD_ID);
	private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(CubismMod.MOD_ID);

	public static final Holder<MobEffect> STEADFAST = MOB_EFFECTS.register(
		"steadfast", () -> new MobEffect(MobEffectCategory.BENEFICIAL, 0x9A5CC6) {}
	);
	public static final Holder<Potion> STEADFAST_POTION = POTIONS.register(
		"steadfast", () -> new Potion("steadfast", new MobEffectInstance(STEADFAST, 3600))
	);
	public static final Holder<Potion> LONG_STEADFAST_POTION = POTIONS.register(
		"long_steadfast", () -> new Potion("steadfast", new MobEffectInstance(STEADFAST, 9600))
	);

	// Diamond values with the knockback resistance of netherite.
	private static final DeferredHolder<ArmorMaterial, ArmorMaterial> HEAVY = ARMOR_MATERIALS.register(
		"heavy_boots",
		() -> new ArmorMaterial(
			Util.make(new EnumMap<>(ArmorItem.Type.class), map -> map.put(ArmorItem.Type.BOOTS, 3)),
			10, SoundEvents.ARMOR_EQUIP_NETHERITE,
			() -> Ingredient.of(TagKey.create(Registries.ITEM, id("repairs_heavy_boots"))),
			List.of(new ArmorMaterial.Layer(id("heavy_boots"))),
			2.0F, 0.1F
		)
	);
	public static final DeferredItem<Item> HEAVY_BOOTS = ITEMS.register(
		"heavy_boots",
		() -> new ArmorItem(HEAVY, ArmorItem.Type.BOOTS, new Item.Properties().durability(ArmorItem.Type.BOOTS.getDurability(33)))
	);
	public static final DeferredItem<Item> HEAVY_UPGRADE_TEMPLATE = ITEMS.register(
		"heavy_upgrade_smithing_template",
		() -> new SmithingTemplateItem(
			templateText("applies_to"), templateText("ingredients"), templateText("upgrade_description"),
			templateText("base_slot_description"), templateText("additions_slot_description"),
			List.of(ResourceLocation.withDefaultNamespace("item/empty_armor_slot_boots")),
			List.of(ResourceLocation.withDefaultNamespace("item/empty_slot_ingot"))
		)
	);

	private static final int BOOTS_TICKS = 200;

	private GravityLock() {}

	public static void register(IEventBus modEventBus) {
		MOB_EFFECTS.register(modEventBus);
		POTIONS.register(modEventBus);
		ARMOR_MATERIALS.register(modEventBus);
		ITEMS.register(modEventBus);
		modEventBus.addListener((BuildCreativeModeTabContentsEvent event) -> {
			if (event.getTabKey() == CreativeModeTabs.COMBAT) {
				event.insertAfter(new ItemStack(Items.TURTLE_HELMET), new ItemStack(HEAVY_BOOTS.get()), CreativeModeTab.TabVisibility.PARENT_AND_SEARCH_TABS);
			} else if (event.getTabKey() == CreativeModeTabs.INGREDIENTS) {
				event.insertAfter(new ItemStack(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE), new ItemStack(HEAVY_UPGRADE_TEMPLATE.get()), CreativeModeTab.TabVisibility.PARENT_AND_SEARCH_TABS);
			}
		});
		NeoForge.EVENT_BUS.addListener((RegisterBrewingRecipesEvent event) -> {
			event.getBuilder().addMix(Potions.AWKWARD, Items.SHULKER_SHELL, STEADFAST_POTION);
			event.getBuilder().addMix(STEADFAST_POTION, Items.REDSTONE, LONG_STEADFAST_POTION);
		});
	}

	private static Component templateText(String part) {
		MutableComponent text = Component.translatable(Util.makeDescriptionId("item", id("smithing_template.heavy_upgrade." + part)));
		return part.endsWith("slot_description") ? text : text.withStyle(ChatFormatting.BLUE);
	}

	private static ResourceLocation id(String path) {
		return ResourceLocation.fromNamespaceAndPath(CubismMod.MOD_ID, path);
	}

	/** True while the down of the entity stays with its face region. Elytra flight ignores the lock. */
	public static boolean locked(Entity entity) {
		return entity instanceof LivingEntity living && living.hasEffect(STEADFAST) && !living.isFallFlying();
	}

	/**
	 * The face that a level 1 to 6 of the effect forces, or -1. The level names the face in the order of
	 * {@link Direction#from3DDataValue}: down, up, north, south, west, east. So {@code /effect give @s cubism:steadfast
	 * 30 2} keeps a player on the up face, wherever it is. Level 0 keeps the face the entity is on.
	 */
	public static int forcedFace(Entity entity) {
		if (!locked(entity)) {
			return -1;
		}
		int amplifier = ((LivingEntity) entity).getEffect(STEADFAST).getAmplifier();
		return amplifier < 1 || amplifier > 6 ? -1 : SeamLayout.indexOf(Direction.from3DDataValue(amplifier - 1));
	}

	/**
	 * The face whose down a locked entity keeps, or -1 without a lock: the forced face, else the face region it is in.
	 * In space it is the face that the entity left for space, or for a lock that started in space, the face under it.
	 */
	public static int lockFace(SeamLayout layout, Entity entity) {
		if (!locked(entity)) {
			return -1;
		}
		int forced = forcedFace(entity);
		if (forced >= 0) {
			return forced;
		}
		int region = layout.regionAt(Mth.floor(entity.getX()), Mth.floor(entity.getZ()));
		if (region != SeamLayout.SPACE) {
			return region;
		}
		int left = ((GravityEntityAccess) entity).cubism$spaceFace();
		if (left < 0) {
			Vec3 p = layout.cubeOffset(region, entity.getX(), entity.getY(), entity.getZ());
			left = layout.ownerFace(Mth.floor(p.x), Mth.floor(p.y) + layout.centerY, Mth.floor(p.z));
			((GravityEntityAccess) entity).cubism$setSpaceFace(left);
		}
		return left;
	}

	/**
	 * True when a locked entity below the bottom of the world must not fall out of it. Past a diagonal a locked fall runs
	 * along the side of the next face, and the storage ends at the top of the inner bedrock, so the fall leaves the
	 * storage halfway down that face. It goes on there, and collision still reads the blocks of the faces it passes
	 * (see {@code BlockCollisionsMixin}). Only inside the inner bedrock cube, the core, does the void still kill.
	 */
	public static boolean fallsOn(Entity entity) {
		SeamLayout layout = locked(entity) ? SeamLayout.of(entity.level()) : null;
		if (layout == null) {
			return false;
		}
		// The strip of the position, not its region: a fall that drifts out past the region in z is still the same face.
		int face = layout.faceIndexAt(Mth.floor(entity.getX()));
		double cx = Math.abs(entity.getX() - layout.offsetX(face) - 0.5);
		double cy = Math.abs(entity.getY() - layout.centerY - 0.5);
		double cz = Math.abs(entity.getZ() - 0.5);
		return Math.max(cx, Math.max(cy, cz)) > layout.innerBedrockRadius;
	}

	/**
	 * Worn heavy boots give the effect as the turtle shell gives water breathing: on both sides, every tick, for 10 s, so the
	 * icon has the normal frame and does not blink. Unlike the shell, the boots take their effect away on the tick that
	 * they come off. Their effect has no particles, which a potion or a command effect has, so a running potion stays.
	 */
	public static void tickBoots(Player player) {
		if (player.getItemBySlot(EquipmentSlot.FEET).is(HEAVY_BOOTS.get())) {
			player.addEffect(new MobEffectInstance(STEADFAST, BOOTS_TICKS, 0, false, false, true));
			return;
		}
		MobEffectInstance effect = player.getEffect(STEADFAST);
		if (effect != null && effect.getAmplifier() == 0 && !effect.isVisible() && !effect.isInfiniteDuration()
			&& effect.getDuration() <= BOOTS_TICKS) {
			player.removeEffect(STEADFAST);
		}
	}
}
