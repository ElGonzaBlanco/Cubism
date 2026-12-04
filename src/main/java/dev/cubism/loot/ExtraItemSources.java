package dev.cubism.loot;

import com.mojang.serialization.MapCodec;
import dev.cubism.CubismMod;
import dev.cubism.worldgen.CubeSettings;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerData;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.npc.WanderingTrader;
import net.minecraft.world.item.EnchantedBookItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.predicates.LootItemCondition;
import net.minecraft.world.level.storage.loot.predicates.LootItemConditionType;

import java.util.List;

/**
 * The trades, gifts and drops that give a finite cube the items that its structures may not generate. The setting
 * belongs to the overworld generator, so every dimension reads it there.
 */
public final class ExtraItemSources {
	/** True in a cube world that has the setting on. Other worlds keep vanilla loot. */
	public static boolean enabled(ServerLevel level) {
		return CubeSettings.of(level.getServer().overworld().getChunkSource().getGenerator()).extraItemSources();
	}

	/** Loot tables use this as the condition {@code cubism:extra_item_sources}. */
	public record Condition() implements LootItemCondition {
		public static final MapCodec<Condition> CODEC = MapCodec.unit(new Condition());
		public static final LootItemConditionType TYPE = new LootItemConditionType(CODEC);

		@Override
		public LootItemConditionType getType() {
			return TYPE;
		}

		@Override
		public boolean test(LootContext context) {
			return enabled(context.getLevel());
		}
	}

	private static final List<Item> SHERDS = List.of(
		Items.PRIZE_POTTERY_SHERD, Items.ARCHER_POTTERY_SHERD, Items.MINER_POTTERY_SHERD, Items.SKULL_POTTERY_SHERD,
		Items.ARMS_UP_POTTERY_SHERD, Items.BREWER_POTTERY_SHERD, Items.MOURNER_POTTERY_SHERD, Items.PLENTY_POTTERY_SHERD,
		Items.EXPLORER_POTTERY_SHERD, Items.BLADE_POTTERY_SHERD, Items.SHELTER_POTTERY_SHERD, Items.ANGLER_POTTERY_SHERD,
		Items.SNORT_POTTERY_SHERD, Items.HEARTBREAK_POTTERY_SHERD, Items.FRIEND_POTTERY_SHERD, Items.SHEAF_POTTERY_SHERD,
		Items.HEART_POTTERY_SHERD, Items.DANGER_POTTERY_SHERD, Items.BURN_POTTERY_SHERD, Items.HOWL_POTTERY_SHERD
	);
	private static final Item[] ARMORER_L2 = {
		Items.COAST_ARMOR_TRIM_SMITHING_TEMPLATE, Items.TIDE_ARMOR_TRIM_SMITHING_TEMPLATE,
		Items.DUNE_ARMOR_TRIM_SMITHING_TEMPLATE, Items.WILD_ARMOR_TRIM_SMITHING_TEMPLATE
	};
	private static final Item[] ARMORER_L3 = {
		Items.SENTRY_ARMOR_TRIM_SMITHING_TEMPLATE, Items.VEX_ARMOR_TRIM_SMITHING_TEMPLATE,
		Items.SILENCE_ARMOR_TRIM_SMITHING_TEMPLATE, Items.WARD_ARMOR_TRIM_SMITHING_TEMPLATE
	};
	private static final Item[] ARMORER_L4 = {
		Items.WAYFINDER_ARMOR_TRIM_SMITHING_TEMPLATE, Items.RAISER_ARMOR_TRIM_SMITHING_TEMPLATE,
		Items.SHAPER_ARMOR_TRIM_SMITHING_TEMPLATE, Items.HOST_ARMOR_TRIM_SMITHING_TEMPLATE
	};
	private static final Item[] ARMORER_L5 = {
		Items.FLOW_ARMOR_TRIM_SMITHING_TEMPLATE, Items.BOLT_ARMOR_TRIM_SMITHING_TEMPLATE
	};

	public static void addVillagerTrades(Villager villager, ServerLevel level) {
		if (!enabled(level)) {
			return;
		}
		VillagerData data = villager.getVillagerData();
		VillagerProfession profession = data.getProfession();
		int lvl = data.getLevel();
		MerchantOffers offers = villager.getOffers();
		RandomSource random = villager.getRandom();
		if (profession == VillagerProfession.ARMORER) {
			if (lvl == 2) offers.add(offer(12, ARMORER_L2[random.nextInt(ARMORER_L2.length)], 1, 1, 10));
			else if (lvl == 3) offers.add(offer(16, ARMORER_L3[random.nextInt(ARMORER_L3.length)], 1, 1, 15));
			else if (lvl == 4) offers.add(offer(20, ARMORER_L4[random.nextInt(ARMORER_L4.length)], 1, 1, 20));
			else if (lvl == 5) offers.add(offer(24, ARMORER_L5[random.nextInt(ARMORER_L5.length)], 1, 1, 25));
		} else if (profession == VillagerProfession.CARTOGRAPHER) {
			if (lvl == 3) offers.add(offer(16, Items.FLOW_BANNER_PATTERN, 1, 4, 10));
			else if (lvl == 4) offers.add(offer(16, Items.GUSTER_BANNER_PATTERN, 1, 4, 15));
		} else if (profession == VillagerProfession.FISHERMAN) {
			if (lvl == 2) {
				offers.add(offer(1, Items.PRISMARINE_SHARD, 2, 16, 2));
				offers.add(offer(3, Items.PRISMARINE_CRYSTALS, 2, 12, 2));
			} else if (lvl == 3) {
				offers.add(offer(12, Items.SPONGE, 1, 4, 5));
			} else if (lvl == 5) {
				offers.add(offer(64, Items.HEART_OF_THE_SEA, 1, 1, 30));
			}
		} else if (profession == VillagerProfession.LIBRARIAN) {
			if (lvl == 3) offers.add(bookOffer(level, Enchantments.SWIFT_SNEAK, 3, 30, 2, 10));
			else if (lvl == 4) offers.add(bookOffer(level, Enchantments.WIND_BURST, 3, 30, 2, 15));
		} else if (profession == VillagerProfession.WEAPONSMITH && lvl == 5) {
			offers.add(offer(3, Items.WIND_CHARGE, 4, 6, 15));
		}
	}

	public static void addWanderingTraderTrades(WanderingTrader trader, ServerLevel level) {
		if (!enabled(level)) {
			return;
		}
		MerchantOffers offers = trader.getOffers();
		offers.add(offer(2, SHERDS.get(trader.getRandom().nextInt(SHERDS.size())), 1, 1, 0));
		// shortcut: 1.21.1 lacks 1.21.11 nautilus armor items; uncommon pool uses sniffer_egg.
		offers.add(offer(5, Items.SNIFFER_EGG, 1, 1, 0));
		offers.add(offer(6, Items.ECHO_SHARD, 1, 1, 0));
	}

	private static MerchantOffer offer(int emeralds, Item result, int count, int maxUses, int xp) {
		return new MerchantOffer(new ItemCost(Items.EMERALD, emeralds), new ItemStack(result, count), maxUses, xp, 0.05F);
	}

	private static MerchantOffer bookOffer(ServerLevel level, ResourceKey<Enchantment> enchantment, int enchLevel, int emeralds, int maxUses, int xp) {
		var holder = level.registryAccess().registryOrThrow(Registries.ENCHANTMENT).getHolderOrThrow(enchantment);
		ItemStack book = EnchantedBookItem.createForEnchantment(new EnchantmentInstance(holder, enchLevel));
		return new MerchantOffer(new ItemCost(Items.EMERALD, emeralds), book, maxUses, xp, 0.05F);
	}

	private static final net.neoforged.neoforge.registries.DeferredRegister<net.minecraft.world.level.storage.loot.predicates.LootItemConditionType> LOOT_CONDITIONS =
		net.neoforged.neoforge.registries.DeferredRegister.create(Registries.LOOT_CONDITION_TYPE, CubismMod.MOD_ID);

	static {
		LOOT_CONDITIONS.register("extra_item_sources", () -> Condition.TYPE);
	}

	public static void register(net.neoforged.bus.api.IEventBus modEventBus) {
		LOOT_CONDITIONS.register(modEventBus);
	}

	private ExtraItemSources() {
	}
}
