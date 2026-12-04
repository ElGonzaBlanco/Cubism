package dev.cubism.client.mixin.render;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.client.render.CubeShade;
import net.fabricmc.fabric.impl.client.indigo.renderer.aocalc.AoCalculator;
import net.fabricmc.fabric.impl.client.indigo.renderer.render.BlockRenderInfo;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Smooth block face shading over rounded cube edges in Indigo's AO calculator. */
@Mixin(AoCalculator.class)
public abstract class IndigoAoCalculatorMixin {
	@Shadow @Final protected BlockRenderInfo blockInfo;

	@WrapOperation(
		method = "computeFace(Lnet/fabricmc/fabric/impl/client/indigo/renderer/aocalc/AoFaceData;Lnet/minecraft/core/Direction;ZZ)V",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/BlockAndTintGetter;getShade(Lnet/minecraft/core/Direction;Z)F")
	)
	private float cubism$shadeOverEdge(BlockAndTintGetter level, Direction direction, boolean shade, Operation<Float> original) {
		return CubeShade.at(level, this.blockInfo.blockPos, direction, shade, original.call(level, direction, shade));
	}
}
