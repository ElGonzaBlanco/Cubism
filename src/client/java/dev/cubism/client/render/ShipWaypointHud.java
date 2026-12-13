package dev.cubism.client.render;

import dev.cubism.client.SeamClient;
import dev.cubism.cube.SeamLayout;
import dev.cubism.network.CubeNetworking;
import dev.cubism.seam.SeamInteraction;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Always-on HUD waypoint for the player's linked Sable ship.
 */
public final class ShipWaypointHud {
	private static volatile CubeNetworking.@Nullable ShipWaypointPayload waypoint;

	private ShipWaypointHud() {}

	public static void setWaypoint(CubeNetworking.ShipWaypointPayload payload) {
		waypoint = payload.valid() ? payload : null;
	}

	public static void clear() {
		waypoint = null;
	}

	public static void render(GuiGraphics graphics, DeltaTracker deltaTracker) {
		CubeNetworking.ShipWaypointPayload wp = waypoint;
		Minecraft mc = Minecraft.getInstance();
		ClientLevel level = mc.level;
		if (wp == null || !wp.valid() || level == null || mc.getCameraEntity() == null || mc.options.hideGui) {
			return;
		}
		Font font = mc.font;
		int screenW = graphics.guiWidth();
		int screenH = graphics.guiHeight();

		if (!level.dimension().equals(wp.dim())) {
			String text = "\u2693 Ship: " + dimensionLabel(wp.dim());
			int textW = font.width(text);
			int boxW = textW + 10;
			int x0 = screenW - boxW - 8;
			int y0 = 8;
			graphics.fill(x0, y0, x0 + boxW, y0 + 14, 0x990A0D14);
			graphics.drawString(font, text, x0 + 5, y0 + 3, 0xFF5CE1E6, true);
			return;
		}

		Camera cam = mc.gameRenderer.getMainCamera();
		Vec3 camPos = cam.getPosition();
		Vec3 target = new Vec3(wp.x(), wp.y(), wp.z());
		SeamLayout layout = SeamClient.layout;
		if (layout != null) {
			int cameraFace = SeamInteraction.regionFace(layout, camPos.x, camPos.z);
			int shipFace = SeamInteraction.regionFace(layout, target.x, target.z);
			if (cameraFace >= 0 && shipFace >= 0 && cameraFace != shipFace) {
				target = SeamInteraction.move(layout.motion(shipFace, cameraFace), target);
			}
		}
		double dist = camPos.distanceTo(target);
		Vec3 rel = target.subtract(camPos);

		double forward = rel.dot(new Vec3(cam.getLookVector()));
		double up = rel.dot(new Vec3(cam.getUpVector()));
		double left = rel.dot(new Vec3(cam.getLeftVector()));

		double halfH = Math.tan(Math.toRadians(mc.options.fov().get()) * 0.5);
		double halfW = halfH * ((double) screenW / Math.max(1, screenH));

		double ndcX;
		double ndcY;
		if (forward > 0.05) {
			ndcX = (-left / forward) / halfW;
			ndcY = (up / forward) / halfH;
		} else {
			double angle = Math.atan2(up, -left);
			ndcX = Math.cos(angle) * 2.0;
			ndcY = Math.sin(angle) * 2.0;
		}

		boolean offScreen = Math.abs(ndcX) > 0.92 || Math.abs(ndcY) > 0.92 || forward <= 0.05;
		double clampedX = Mth.clamp(ndcX, -0.92, 0.92);
		double clampedY = Mth.clamp(ndcY, -0.92, 0.92);

		int sx = (int) ((clampedX * 0.5 + 0.5) * screenW);
		int sy = (int) ((0.5 - clampedY * 0.5) * screenH);

		String label = (offScreen ? "\u25C7 " : "\u2693 ") + (int) Math.round(dist) + "m";
		int textW = font.width(label);
		int boxW = textW + 8;
		int x0 = Mth.clamp(sx - boxW / 2, 4, screenW - boxW - 4);
		int y0 = Mth.clamp(sy - 7, 4, screenH - 18);

		graphics.fill(x0, y0, x0 + boxW, y0 + 13, 0x880A0D14);
		graphics.drawString(font, label, x0 + 4, y0 + 2, 0xFF5CE1E6, true);
	}

	private static String dimensionLabel(ResourceKey<Level> dim) {
		if (dim.equals(Level.OVERWORLD)) {
			return "Overworld";
		}
		if (dim.equals(Level.NETHER)) {
			return "Nether";
		}
		String path = dim.location().getPath().replace('_', ' ');
		return path.isEmpty() ? dim.location().toString() : Character.toUpperCase(path.charAt(0)) + path.substring(1);
	}
}
