package dev.cubism.loot;

import com.mojang.serialization.MapCodec;
import dev.cubism.CubismMod;
import dev.cubism.worldgen.CubeSettings;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.predicates.LootItemCondition;
import net.minecraft.world.level.storage.loot.predicates.LootItemConditionType;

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

	public static void register() {
		Registry.register(BuiltInRegistries.LOOT_CONDITION_TYPE, ResourceLocation.fromNamespaceAndPath(CubismMod.MOD_ID, "extra_item_sources"), Condition.TYPE);
	}

	private ExtraItemSources() {
	}
}
