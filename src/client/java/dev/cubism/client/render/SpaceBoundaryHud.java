package dev.cubism.client.render;

import dev.cubism.client.SeamClient;
import dev.cubism.cube.SeamLayout;
import dev.cubism.space.PlanetRegistry;
import dev.cubism.space.SolarSystem;
import dev.cubism.space.SpaceTransition;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * Subtle HUD warning when approaching an orbital transition boundary between a Planet's local {@code SPACE}
 * and {@code cubism:space}.
 */
public final class SpaceBoundaryHud {
	private SpaceBoundaryHud() {}

	public static void render(GuiGraphics graphics, DeltaTracker deltaTracker) {
		Minecraft mc = Minecraft.getInstance();
		ClientLevel level = mc.level;
		Entity cameraEntity = mc.getCameraEntity();
		if (level == null || cameraEntity == null || mc.options.hideGui) {
			return;
		}
		Vec3 pos = cameraEntity.position();
		double remaining;
		double band = SpaceTransition.WARNING_BAND;
		String label;
		int accentColor;
		if (PlanetRegistry.isSpace(level)) {
			double sunDist = pos.distanceTo(SolarSystem.SUN_CENTER);
			if (sunDist < SolarSystem.SUN_CORONA_WARN_RADIUS) {
				remaining = Math.max(0.0, sunDist - SolarSystem.SUN_RADIUS);
				band = Math.max(1.0, SolarSystem.SUN_CORONA_WARN_RADIUS - SolarSystem.SUN_RADIUS);
				label = "Solar Corona Heat";
				accentColor = 0xFF9A2E;
			} else {
				double worldTicks = SolarSystem.worldTicks(level, deltaTracker.getGameTimeDeltaPartialTick(false));
				PlanetRegistry.PlanetEntry closest = PlanetRegistry.closest(pos.x, pos.y, pos.z, worldTicks, true);
				if (closest == null) {
					return;
				}
				double dist = pos.distanceTo(closest.positionAt(worldTicks));
				remaining = dist - closest.entryRadius();
				if (remaining > SpaceTransition.WARNING_BAND || remaining < 0.0) {
					return;
				}
				label = "Entering " + planetLabel(closest.dimension()) + " Orbit";
				accentColor = closest.atmosphereColor();
			}
		} else {
			SeamLayout layout = SeamClient.layout;
			if (layout == null || !layout.hasSpace() || !layout.inSpace(Mth.floor(pos.x), Mth.floor(pos.z))) {
				return;
			}
			PlanetRegistry.PlanetEntry planet = PlanetRegistry.byDimension(level.dimension(), true);
			if (planet == null) {
				return;
			}
			double dist = layout.cubeOffset(SeamLayout.SPACE, pos.x, pos.y, pos.z).length();
			remaining = planet.exitRadius() - dist;
			if (remaining > SpaceTransition.WARNING_BAND || remaining < 0.0) {
				return;
			}
			label = "Leaving " + planetLabel(planet.dimension()) + " Orbit";
			accentColor = planet.atmosphereColor();
		}

		float progress = (float) Mth.clamp(1.0 - remaining / band, 0.0, 1.0);
		int width = graphics.guiWidth();
		int y = 26;
		Font font = mc.font;
		String text = label + " — " + (int) Math.ceil(remaining) + "m";
		int textWidth = font.width(text);
		int boxWidth = Math.max(140, textWidth + 16);
		int x0 = (width - boxWidth) / 2;

		int alpha = (int) (140 + 80 * progress);
		graphics.fill(x0, y - 4, x0 + boxWidth, y + 16, (alpha << 24) | 0x0A0D14);
		graphics.drawString(font, text, (width - textWidth) / 2, y, 0xFFE8EEF8, true);

		int barWidth = boxWidth - 12;
		int barX = x0 + 6;
		int barY = y + 11;
		graphics.fill(barX, barY, barX + barWidth, barY + 2, 0x66303848);
		int fillW = Math.max(1, (int) (barWidth * progress));
		graphics.fill(barX, barY, barX + fillW, barY + 2, 0xFF000000 | accentColor);
	}

	private static String planetLabel(ResourceKey<Level> dim) {
		if (dim.equals(Level.OVERWORLD)) {
			return "Overworld";
		}
		if (dim.equals(Level.NETHER)) {
			return "Nether";
		}
		String path = dim.location().getPath();
		return path.isEmpty() ? dim.location().toString() : Character.toUpperCase(path.charAt(0)) + path.substring(1);
	}
}
