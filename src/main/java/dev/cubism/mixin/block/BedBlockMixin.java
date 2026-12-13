package dev.cubism.mixin.block;

import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BedBlock.class)
public abstract class BedBlockMixin {
	@Inject(method = "canSetSpawn", at = @At("HEAD"), cancellable = true)
	private static void cubism$allowBedsEverywhere(Level level, CallbackInfoReturnable<Boolean> cir) {
		cir.setReturnValue(true);
	}
}
