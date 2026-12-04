package dev.cubism.client.mixin.navigation;

import dev.cubism.client.ClientConfig;
import dev.cubism.client.SeamClient;
import dev.cubism.seam.SeamInteraction;
import dev.cubism.cube.SeamLayout;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import java.util.List;
import java.util.Locale;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * On the cube the position lines show cube coordinates: 0 0 0 is the block at the center of the cube, and X, Y and Z
 * are the same axes on every face. The storage position follows on its own line when the client option showStorageLine is on.
 */
@Mixin(DebugScreenOverlay.class)
public abstract class DebugEntryPositionMixin {
	@ModifyReturnValue(method = "getGameInformation", at = @At("RETURN"))
	private List<String> cubism$cubeCoordinates(List<String> lines) {
		SeamLayout layout = SeamClient.layout;
		Entity camera = Minecraft.getInstance().getCameraEntity();
		if (layout == null || camera == null) {
			return lines;
		}
		int face = SeamInteraction.regionFace(layout, camera.getX(), camera.getZ());
		if (face < 0) {
			return lines;
		}
		int[] m = layout.rotation(face);
		double x = camera.getX() - layout.offsetX(face) - 0.5;
		double y = camera.getY() - layout.centerY - 0.5;
		double z = camera.getZ() - 0.5;
		BlockPos feet = camera.blockPosition();
		int[] block = new int[3];
		layout.toCube(face, feet.getX(), feet.getY(), feet.getZ(), block);
		Direction facing = camera.getDirection();
		Direction cubeFacing = Direction.getNearest(
			m[0] * facing.getStepX() + m[2] * facing.getStepZ(),
			m[3] * facing.getStepX() + m[5] * facing.getStepZ(),
			m[6] * facing.getStepX() + m[8] * facing.getStepZ()
		);
		for (int i = 0; i < lines.size(); i++) {
			String line = lines.get(i);
			if (line.startsWith("XYZ: ")) {
				lines.set(i, String.format(Locale.ROOT, "XYZ: %.3f / %.5f / %.3f",
					m[0] * x + m[1] * y + m[2] * z + 0.5, m[3] * x + m[4] * y + m[5] * z + 0.5, m[6] * x + m[7] * y + m[8] * z + 0.5));
			} else if (line.startsWith("Block: ")) {
				lines.set(i, String.format(Locale.ROOT, "Block: %d %d %d", block[0], block[1] - layout.centerY, block[2]));
				if (ClientConfig.showStorageLine) {
					lines.add(++i, String.format(Locale.ROOT, "Storage: %.3f / %.5f / %.3f (block %d %d %d)",
						camera.getX(), camera.getY(), camera.getZ(), feet.getX(), feet.getY(), feet.getZ()));
				}
			} else if (line.startsWith("Facing: ")) {
				lines.set(i, String.format(Locale.ROOT, "Facing: %s (Towards %s %s) (%.1f / %.1f)", cubeFacing,
					cubeFacing.getAxisDirection() == Direction.AxisDirection.POSITIVE ? "positive" : "negative",
					cubeFacing.getAxis().getName().toUpperCase(Locale.ROOT), Mth.wrapDegrees(camera.getYRot()), Mth.wrapDegrees(camera.getXRot())));
			}
		}
		return lines;
	}
}
