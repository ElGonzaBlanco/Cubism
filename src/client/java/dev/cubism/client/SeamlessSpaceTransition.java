package dev.cubism.client;

import dev.cubism.CubismMod;
import dev.cubism.space.PlanetRegistry;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

/**
 * Tracks orbital dimension transitions between planets and {@code cubism:space} so
 * {@code ReceivingLevelScreen} is suppressed (matching Create-Cosmonautics' seamless swap flow).
 */
public final class SeamlessSpaceTransition {
	private static final int MAX_TICKS = 100;
	private static int remainingTicks;

	private SeamlessSpaceTransition() {}

	public static boolean isOrbitalSwap(@Nullable ResourceKey<Level> from, @Nullable ResourceKey<Level> to) {
		if (!ClientConfig.seamlessSpaceTransition || from == null || to == null || from.equals(to)) {
			return false;
		}
		if (CubismMod.SPACE_DIMENSION.equals(from)) {
			return PlanetRegistry.byDimension(to, true) != null;
		}
		if (CubismMod.SPACE_DIMENSION.equals(to)) {
			return PlanetRegistry.byDimension(from, true) != null;
		}
		return false;
	}

	public static void begin() {
		if (ClientConfig.seamlessSpaceTransition) {
			remainingTicks = MAX_TICKS;
		}
	}

	public static void end() {
		remainingTicks = 0;
	}

	public static void clear() {
		remainingTicks = 0;
	}

	public static boolean active() {
		return remainingTicks > 0;
	}

	public static void tick() {
		if (remainingTicks > 0) {
			remainingTicks--;
		}
	}
}
