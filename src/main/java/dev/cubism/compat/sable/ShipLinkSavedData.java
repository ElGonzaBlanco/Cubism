package dev.cubism.compat.sable;

import dev.cubism.network.CubeNetworking;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Overworld-persisted registry of player-linked Sable ships, live ship coordinates, and cross-dimension ship bed spawns.
 */
public final class ShipLinkSavedData extends SavedData {
	private static final String DATA_NAME = "cubism_ship_links";
	private static final UUID EMPTY_UUID = new UUID(0L, 0L);

	public record ShipRecord(
		UUID subLevelId,
		ResourceKey<Level> dimension,
		double x,
		double y,
		double z,
		int chunkX,
		int chunkZ,
		String displayName
	) {}

	public record ShipBedRecord(UUID subLevelId, BlockPos plotBedPos) {}

	private static final SavedData.Factory<ShipLinkSavedData> FACTORY = new SavedData.Factory<>(
		ShipLinkSavedData::new,
		ShipLinkSavedData::load
	);

	private final Map<UUID, ShipRecord> ships = new HashMap<>();
	private final Map<UUID, UUID> playerToShip = new HashMap<>();
	private final Map<UUID, ShipBedRecord> playerShipBeds = new HashMap<>();
	private boolean launchpadPlaced;

	public static ShipLinkSavedData get(MinecraftServer server) {
		return server.overworld().getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
	}

	public boolean isLaunchpadPlaced() {
		return launchpadPlaced;
	}

	public void setLaunchpadPlaced(boolean placed) {
		if (this.launchpadPlaced != placed) {
			this.launchpadPlaced = placed;
			setDirty();
		}
	}

	public @Nullable ShipRecord getShip(UUID subLevelId) {
		return ships.get(subLevelId);
	}

	public @Nullable UUID getLinkedShipId(UUID playerId) {
		return playerToShip.get(playerId);
	}

	public @Nullable ShipRecord getShipForPlayer(UUID playerId) {
		UUID subId = playerToShip.get(playerId);
		return subId == null ? null : ships.get(subId);
	}

	public @Nullable ShipBedRecord getPlayerBed(UUID playerId) {
		return playerShipBeds.get(playerId);
	}

	public void linkPlayer(UUID playerId, ServerSubLevel sub, ServerLevel level) {
		UUID subId = sub.getUniqueId();
		playerToShip.put(playerId, subId);
		ensureShip(sub, level);
		setDirty();
	}

	public void ensureShip(ServerSubLevel sub, ServerLevel level) {
		UUID subId = sub.getUniqueId();
		Vector3d pos = sub.logicalPose().position();
		ShipRecord existing = ships.get(subId);
		String name = existing != null ? existing.displayName() : "Ship";
		int cx = Mth.floor(pos.x) >> 4;
		int cz = Mth.floor(pos.z) >> 4;
		ships.put(subId, new ShipRecord(subId, level.dimension(), pos.x, pos.y, pos.z, cx, cz, name));
		setDirty();
	}

	public void updateShipPosition(UUID subId, ResourceKey<Level> dimension, double x, double y, double z) {
		ShipRecord existing = ships.get(subId);
		if (existing == null) {
			return;
		}
		int cx = Mth.floor(x) >> 4;
		int cz = Mth.floor(z) >> 4;
		boolean changed = !existing.dimension().equals(dimension)
			|| Math.abs(existing.x() - x) > 0.5
			|| Math.abs(existing.y() - y) > 0.5
			|| Math.abs(existing.z() - z) > 0.5;
		ships.put(subId, new ShipRecord(subId, dimension, x, y, z, cx, cz, existing.displayName()));
		if (changed) {
			setDirty();
		}
	}

	public void setPlayerBed(UUID playerId, UUID subId, BlockPos plotBedPos) {
		playerShipBeds.put(playerId, new ShipBedRecord(subId, plotBedPos.immutable()));
		setDirty();
	}

	public void clearPlayerBed(UUID playerId) {
		if (playerShipBeds.remove(playerId) != null) {
			setDirty();
		}
	}

	public void syncPlayer(ServerPlayer player) {
		if (getLinkedShipId(player.getUUID()) == null && ships.size() == 1) {
			UUID starterId = ships.keySet().iterator().next();
			playerToShip.put(player.getUUID(), starterId);
			setDirty();
		}
		ShipRecord rec = getShipForPlayer(player.getUUID());
		if (rec == null) {
			PacketDistributor.sendToPlayer(player, new CubeNetworking.ShipWaypointPayload(EMPTY_UUID, Level.OVERWORLD, 0.0, 0.0, 0.0, false));
		} else {
			PacketDistributor.sendToPlayer(player, new CubeNetworking.ShipWaypointPayload(
				rec.subLevelId(), rec.dimension(), rec.x(), rec.y(), rec.z(), true
			));
		}
	}

	public void syncLinkedPlayers(MinecraftServer server, UUID subId) {
		ShipRecord rec = ships.get(subId);
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			if (subId.equals(playerToShip.get(player.getUUID()))) {
				if (rec == null) {
					PacketDistributor.sendToPlayer(player, new CubeNetworking.ShipWaypointPayload(EMPTY_UUID, Level.OVERWORLD, 0.0, 0.0, 0.0, false));
				} else {
					PacketDistributor.sendToPlayer(player, new CubeNetworking.ShipWaypointPayload(
						rec.subLevelId(), rec.dimension(), rec.x(), rec.y(), rec.z(), true
					));
				}
			}
		}
	}

	public static boolean tryLinkAt(ServerLevel level, BlockPos pos, ServerPlayer player) {
		if (!(dev.ryanhcode.sable.Sable.HELPER.getContaining(level, pos) instanceof ServerSubLevel sub)) {
			player.displayClientMessage(net.minecraft.network.chat.Component.translatable("message.cubism.transponder_not_ship"), true);
			return false;
		}
		ShipLinkSavedData data = get(level.getServer());
		data.linkPlayer(player.getUUID(), sub, level);
		data.syncPlayer(player);
		level.playSound(null, pos, net.minecraft.sounds.SoundEvents.BEACON_ACTIVATE, net.minecraft.sounds.SoundSource.BLOCKS, 0.8F, 1.2F);
		player.displayClientMessage(net.minecraft.network.chat.Component.translatable("message.cubism.transponder_linked"), true);
		return true;
	}

	public static void tickLevel(ServerLevel level) {
		if (level.getGameTime() % 20L != 0L) {
			return;
		}
		ShipLinkSavedData data = get(level.getServer());
		if (data.ships.isEmpty()) {
			return;
		}
		ServerSubLevelContainer container = ServerSubLevelContainer.getContainer(level);
		for (ServerSubLevel sub : container.getAllSubLevels()) {
			if (sub.isRemoved()) {
				continue;
			}
			UUID id = sub.getUniqueId();
			if (data.ships.containsKey(id)) {
				Vector3d pos = sub.logicalPose().position();
				data.updateShipPosition(id, level.dimension(), pos.x, pos.y, pos.z);
				data.syncLinkedPlayers(level.getServer(), id);
			}
		}
	}

	@Override
	public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
		ListTag shipList = new ListTag();
		for (ShipRecord rec : ships.values()) {
			CompoundTag entry = new CompoundTag();
			entry.putUUID("subId", rec.subLevelId());
			entry.putString("dim", rec.dimension().location().toString());
			entry.putDouble("x", rec.x());
			entry.putDouble("y", rec.y());
			entry.putDouble("z", rec.z());
			entry.putInt("cx", rec.chunkX());
			entry.putInt("cz", rec.chunkZ());
			entry.putString("name", rec.displayName());
			shipList.add(entry);
		}
		tag.put("ships", shipList);

		ListTag linkList = new ListTag();
		for (Map.Entry<UUID, UUID> e : playerToShip.entrySet()) {
			CompoundTag entry = new CompoundTag();
			entry.putUUID("player", e.getKey());
			entry.putUUID("subId", e.getValue());
			linkList.add(entry);
		}
		tag.put("playerToShip", linkList);

		ListTag bedList = new ListTag();
		for (Map.Entry<UUID, ShipBedRecord> e : playerShipBeds.entrySet()) {
			CompoundTag entry = new CompoundTag();
			entry.putUUID("player", e.getKey());
			entry.putUUID("subId", e.getValue().subLevelId());
			entry.putInt("bx", e.getValue().plotBedPos().getX());
			entry.putInt("by", e.getValue().plotBedPos().getY());
			entry.putInt("bz", e.getValue().plotBedPos().getZ());
			bedList.add(entry);
		}
		tag.put("playerShipBeds", bedList);
		tag.putBoolean("launchpadPlaced", launchpadPlaced);
		return tag;
	}

	private static ShipLinkSavedData load(CompoundTag tag, HolderLookup.Provider registries) {
		ShipLinkSavedData data = new ShipLinkSavedData();
		data.launchpadPlaced = tag.getBoolean("launchpadPlaced");
		ListTag shipList = tag.getList("ships", Tag.TAG_COMPOUND);
		for (int i = 0; i < shipList.size(); i++) {
			CompoundTag entry = shipList.getCompound(i);
			UUID subId = entry.getUUID("subId");
			ResourceKey<Level> dim = ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(entry.getString("dim")));
			data.ships.put(subId, new ShipRecord(
				subId,
				dim,
				entry.getDouble("x"),
				entry.getDouble("y"),
				entry.getDouble("z"),
				entry.getInt("cx"),
				entry.getInt("cz"),
				entry.contains("name", Tag.TAG_STRING) ? entry.getString("name") : "Ship"
			));
		}

		ListTag linkList = tag.getList("playerToShip", Tag.TAG_COMPOUND);
		for (int i = 0; i < linkList.size(); i++) {
			CompoundTag entry = linkList.getCompound(i);
			data.playerToShip.put(entry.getUUID("player"), entry.getUUID("subId"));
		}

		ListTag bedList = tag.getList("playerShipBeds", Tag.TAG_COMPOUND);
		for (int i = 0; i < bedList.size(); i++) {
			CompoundTag entry = bedList.getCompound(i);
			data.playerShipBeds.put(
				entry.getUUID("player"),
				new ShipBedRecord(entry.getUUID("subId"), new BlockPos(entry.getInt("bx"), entry.getInt("by"), entry.getInt("bz")))
			);
		}
		return data;
	}
}
