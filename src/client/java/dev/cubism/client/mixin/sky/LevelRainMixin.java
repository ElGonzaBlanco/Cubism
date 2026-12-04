package dev.cubism.client.mixin.sky;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.cubism.client.render.CubeSky;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Fades rain and thunder out above the stratosphere on the client.
 */
@Mixin(Level.class)
public abstract class LevelRainMixin {
	@ModifyReturnValue(method = "getRainLevel", at = @At("RETURN"))
	private float cubism$clearOverAir(float rain) {
		if (rain <= 0.0F || !((Level) (Object) this).isClientSide() || !CubeSky.active()) {
			return rain;
		}
		return rain * (1.0F - CubeSky.fogClear());
	}
}
