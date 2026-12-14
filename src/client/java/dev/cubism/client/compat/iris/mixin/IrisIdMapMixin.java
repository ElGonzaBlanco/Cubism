package dev.cubism.client.compat.iris.mixin;

import java.nio.file.Path;
import java.util.regex.Pattern;
import net.irisshaders.iris.shaderpack.IdMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Registers {@code cubism:dense_gas} and {@code cubism:condensed_gas} alongside {@code water} in shader pack
 * {@code block.properties} so Iris applies water waves, reflections, refraction, and border foam to Gas Giant fluids.
 */
@Mixin(value = IdMap.class, remap = false)
public abstract class IrisIdMapMixin {
	@Unique
	private static final Pattern CUBISM$WATER_BLOCK = Pattern.compile("(?m)^(\\s*block\\.\\d+\\s*=[^\\r\\n]*?\\b(?:minecraft:)?water\\b)");

	@Inject(method = "readProperties", at = @At("RETURN"), cancellable = true)
	private static void cubism$mapGasFluidsAsWater(Path root, String name, CallbackInfoReturnable<String> cir) {
		String properties = cir.getReturnValue();
		if (properties != null && name.equals("block.properties")) {
			cir.setReturnValue(CUBISM$WATER_BLOCK.matcher(properties).replaceFirst("$1 cubism:dense_gas cubism:condensed_gas"));
		}
	}
}
