package dev.cubism.mixin.loot;

import dev.cubism.gravity.GravityLock;
import java.util.Optional;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerData;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * An armorer of level 2 always adds the heavy upgrade template, in every world, because the heavy boots have no other recipe.
 * shortcut: 1.21.1 lacks data-driven TradeSet; extra_item_sources villager/wandering-trader sets are deferred until needed.
 */
@Mixin(Villager.class)
public abstract class VillagerMixin {
	@Inject(method = "updateTrades", at = @At("TAIL"))
	private void cubism$addExtraItemTrades(CallbackInfo ci) {
		Villager self = (Villager) (Object) this;
		VillagerData data = self.getVillagerData();
		if (data.getLevel() == 2 && data.getProfession() == VillagerProfession.ARMORER) {
			self.getOffers().add(new MerchantOffer(
				new ItemCost(Items.EMERALD, 12),
				Optional.of(new ItemCost(Items.DIAMOND, 2)),
				new ItemStack(GravityLock.HEAVY_UPGRADE_TEMPLATE),
				3, 5, 0.2F
			));
		}
	}
}
