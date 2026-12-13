package dev.cubism.suits;

import dev.cubism.space.PlanetRegistry;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/**
 * Handles permanent Space Helmet oxygen (vacuum & underwater), vacuum suffocation, and PlanetHazard.COLD freezing.
 */
public final class EnvironmentHazardHandler {
	private static final EquipmentSlot[] ARMOR_SLOTS = {
		EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
	};

	private EnvironmentHazardHandler() {}

	public static void register() {
		NeoForge.EVENT_BUS.addListener((PlayerTickEvent.Post event) -> {
			if (event.getEntity() instanceof ServerPlayer player) {
				tickServerPlayer(player);
			}
		});
		NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerRespawnEvent event) -> {
			Player player = event.getEntity();
			player.setTicksFrozen(0);
			player.setAirSupply(player.getMaxAirSupply());
		});
	}

	public static boolean isVacuum(Level level) {
		if (PlanetRegistry.isSpace(level)) {
			return true;
		}
		PlanetRegistry.PlanetEntry planet = PlanetRegistry.byDimension(level.dimension(), level.isClientSide());
		return planet != null && planet.hazard() == PlanetRegistry.PlanetHazard.VACUUM;
	}

	public static boolean isCold(Level level) {
		PlanetRegistry.PlanetEntry planet = PlanetRegistry.byDimension(level.dimension(), level.isClientSide());
		return planet != null && planet.hazard() == PlanetRegistry.PlanetHazard.COLD;
	}

	public static boolean isSuffocatingInVacuum(Player player) {
		return !player.isCreative() && !player.isSpectator()
			&& isVacuum(player.level())
			&& !player.getItemBySlot(EquipmentSlot.HEAD).is(SpaceSuits.SPACE_HELMETS_TAG);
	}

	private static void tickServerPlayer(ServerPlayer player) {
		if (player.isCreative() || player.isSpectator()) {
			return;
		}

		Level level = player.level();
		boolean inVacuum = isVacuum(level);
		boolean inCold = isCold(level);
		boolean hasHelmet = player.getItemBySlot(EquipmentSlot.HEAD).is(SpaceSuits.SPACE_HELMETS_TAG);

		if (inVacuum && !hasHelmet) {
			int nextAir = Math.max(-20, player.getAirSupply() - 2);
			player.setAirSupply(nextAir);
			if (nextAir <= -20) {
				player.setAirSupply(0);
				player.hurt(level.damageSources().drown(), 2.0F);
			}
			if (player.tickCount % 20 == 0) {
				player.displayClientMessage(Component.translatable("hud.cubism.no_helmet").withStyle(ChatFormatting.RED), true);
			}
		} else if (hasHelmet && (inVacuum || player.isEyeInFluid(FluidTags.WATER))) {
			player.setAirSupply(player.getMaxAirSupply());
		}

		int coldPieces = 0;
		for (EquipmentSlot slot : ARMOR_SLOTS) {
			if (player.getItemBySlot(slot).is(SpaceSuits.COLD_PROTECTION_TAG)) {
				coldPieces++;
			}
		}

		if (inCold && coldPieces < 4) {
			// Vanilla LivingEntity.aiStep() subtracts 2 ticksFrozen per tick outside powder snow.
			int gain = 3 + (4 - coldPieces);
			player.setTicksFrozen(Math.min(player.getTicksRequiredToFreeze() + 40, player.getTicksFrozen() + gain));
			if (player.tickCount % 40 == 0) {
				player.displayClientMessage(Component.translatable("hud.cubism.extreme_cold").withStyle(ChatFormatting.AQUA), true);
			}
		} else if (inCold && coldPieces == 4 && !player.isInPowderSnow) {
			player.setTicksFrozen(0);
		}
	}
}
