package dev.cubism.mixin.loot;

import dev.cubism.loot.ExtraItemSources;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.WanderingTrader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A wandering trader in a world with extra item sources adds an echo shard, a pottery sherd, and a sniffer egg. */
@Mixin(WanderingTrader.class)
public abstract class WanderingTraderMixin {
	@Inject(method = "updateTrades", at = @At("TAIL"))
	private void cubism$addExtraItemTrades(CallbackInfo ci) {
		WanderingTrader self = (WanderingTrader) (Object) this;
		if (self.level() instanceof ServerLevel serverLevel) {
			ExtraItemSources.addWanderingTraderTrades(self, serverLevel);
		}
	}
}
