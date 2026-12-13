package dev.cubism.compat.corpse;

import de.maxhenkel.corpse.entities.CorpseEntity;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3dc;
import dev.ryanhcode.sable.mixinterface.entity.entities_stick_sublevels.EntityStickExtension;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import org.joml.Vector3d;

/**
 * Sticks {@link CorpseEntity} instances spawned on or inside a Sable sub-level to the ship deck via
 * {@link EntityStickExtension}, persisting plot coordinates across world reloads and dimension transfers.
 */
public final class CorpseSableCompat {
	public static final String PLOT_POS_TAG = "CubismShipPlotPos";

	private CorpseSableCompat() {}

	public static void register() {
		NeoForge.EVENT_BUS.addListener(CorpseSableCompat::onEntityJoinLevel);
	}

	private static void onEntityJoinLevel(EntityJoinLevelEvent event) {
		if (event.getLevel().isClientSide()
			|| !(event.getLevel() instanceof ServerLevel level)
			|| !(event.getEntity() instanceof CorpseEntity corpse)
			|| !(corpse instanceof EntityStickExtension stick)) {
			return;
		}

		CompoundTag persistent = corpse.getPersistentData();
		if (persistent.contains(PLOT_POS_TAG)) {
			CompoundTag tag = persistent.getCompound(PLOT_POS_TAG);
			stick.sable$setPlotPosition(new Vec3(tag.getDouble("x"), tag.getDouble("y"), tag.getDouble("z")));
			return;
		}

		if (stick.sable$getPlotPosition() != null) {
			return;
		}

		Vec3 pos = corpse.position();
		ServerSubLevelContainer container = ServerSubLevelContainer.getContainer(level);
		for (ServerSubLevel sub : container.getAllSubLevels()) {
			if (sub.isRemoved()) {
				continue;
			}
			BoundingBox3dc bb = sub.boundingBox();
			if (pos.x >= bb.minX() - 1.5 && pos.x <= bb.maxX() + 1.5
				&& pos.y >= bb.minY() - 1.5 && pos.y <= bb.maxY() + 1.5
				&& pos.z >= bb.minZ() - 1.5 && pos.z <= bb.maxZ() + 1.5) {
				Vector3d local = sub.logicalPose().transformPositionInverse(new Vector3d(pos.x, pos.y, pos.z));
				stick.sable$setPlotPosition(new Vec3(local.x, local.y, local.z));
				CompoundTag tag = new CompoundTag();
				tag.putUUID("subId", sub.getUniqueId());
				tag.putDouble("x", local.x);
				tag.putDouble("y", local.y);
				tag.putDouble("z", local.z);
				persistent.put(PLOT_POS_TAG, tag);
				break;
			}
		}
	}
}
