package dev.cubism.worldgen;

import dev.cubism.CubismMod;
import dev.cubism.core.CoreBlocks;
import dev.cubism.cube.SeamLayout;
import dev.cubism.suits.SpaceSuits;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.saveddata.SavedData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Deterministically places the Overworld launchpad, Gear Locker (4x Space Suits), Recall Pad, and pre-assembled
 * starter Sable ship once per new world on face {@code 0} ({@code UP}).
 */
public final class StarterLaunchpadPlacer {
	private static final Logger LOGGER = LoggerFactory.getLogger(CubismMod.MOD_ID);
	private static final ResourceLocation STARTER_SHIP_ID = ResourceLocation.fromNamespaceAndPath(CubismMod.MOD_ID, "starter_ship");
	private static final int PAD_HALF = 8; // 17x17 pad
	private static final int EDGE_MARGIN = 24;
	private static final int MIN_PAD_Y = 64;

	private StarterLaunchpadPlacer() {}

	public static void placeIfNeeded(ServerLevel overworld) {
		SeamLayout layout = SeamLayout.of(overworld);
		if (layout == null) {
			return;
		}
		if (isAlreadyPlaced(overworld)) {
			return;
		}

		BlockPos spawn = overworld.getSharedSpawnPos();
		int faceCenterX = layout.offsetX(0);
		int faceCenterZ = 0;
		int safeHalf = Math.max(0, layout.radius - EDGE_MARGIN);

		int cx;
		int cz;
		if (layout.faceIndexAt(spawn.getX()) != 0) {
			cx = faceCenterX;
			cz = faceCenterZ;
		} else {
			cx = Mth.clamp(spawn.getX(), faceCenterX - safeHalf, faceCenterX + safeHalf);
			cz = Mth.clamp(spawn.getZ(), faceCenterZ - safeHalf, faceCenterZ + safeHalf);
		}

		int surfaceY = overworld.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, cx, cz);
		int padY = Math.max(MIN_PAD_Y, surfaceY);

		// 1. Clear air above the 17x17 pad
		BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
		for (int dx = -PAD_HALF; dx <= PAD_HALF; dx++) {
			for (int dz = -PAD_HALF; dz <= PAD_HALF; dz++) {
				for (int y = padY + 1; y <= padY + 18; y++) {
					cursor.set(cx + dx, y, cz + dz);
					if (!overworld.getBlockState(cursor).isAir()) {
						overworld.setBlock(cursor, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
					}
				}
			}
		}

		// 2. Build 17x17 launchpad deck
		BlockState stoneBricks = Blocks.STONE_BRICKS.defaultBlockState();
		BlockState ironBlock = Blocks.IRON_BLOCK.defaultBlockState();
		for (int dx = -PAD_HALF; dx <= PAD_HALF; dx++) {
			for (int dz = -PAD_HALF; dz <= PAD_HALF; dz++) {
				boolean border = Math.abs(dx) == PAD_HALF || Math.abs(dz) == PAD_HALF;
				overworld.setBlock(cursor.set(cx + dx, padY, cz + dz), border ? ironBlock : stoneBricks, Block.UPDATE_CLIENTS);
			}
		}

		// 3. Corner support pillars down to solid ground
		int[][] corners = {
			{cx - PAD_HALF, cz - PAD_HALF},
			{cx + PAD_HALF, cz - PAD_HALF},
			{cx - PAD_HALF, cz + PAD_HALF},
			{cx + PAD_HALF, cz + PAD_HALF}
		};
		for (int[] corner : corners) {
			int px = corner[0];
			int pz = corner[1];
			int floorY = overworld.getHeight(Heightmap.Types.OCEAN_FLOOR, px, pz);
			for (int y = Math.max(overworld.getMinBuildHeight(), floorY); y < padY; y++) {
				cursor.set(px, y, pz);
				if (!overworld.getBlockState(cursor).isSolid()) {
					overworld.setBlock(cursor, stoneBricks, Block.UPDATE_CLIENTS);
				}
			}
		}

		// 4. Place Ship Recall Pad
		overworld.setBlock(new BlockPos(cx + 6, padY + 1, cz), CoreBlocks.SHIP_RECALL_PAD.get().defaultBlockState(), Block.UPDATE_ALL);

		// 5. Place Gear Locker Chest with 4x full Space Suit sets
		BlockPos chestPos = new BlockPos(cx - 6, padY + 1, cz);
		overworld.setBlock(chestPos, Blocks.CHEST.defaultBlockState(), Block.UPDATE_ALL);
		BlockEntity chestBe = overworld.getBlockEntity(chestPos);
		if (chestBe instanceof ChestBlockEntity chest) {
			for (int i = 0; i < 4; i++) {
				int base = i * 4;
				chest.setItem(base, new ItemStack(SpaceSuits.SPACE_HELMET.get()));
				chest.setItem(base + 1, new ItemStack(SpaceSuits.SPACE_CHESTPLATE.get()));
				chest.setItem(base + 2, new ItemStack(SpaceSuits.SPACE_LEGGINGS.get()));
				chest.setItem(base + 3, new ItemStack(SpaceSuits.SPACE_BOOTS.get()));
			}
		}

		// 6. Place starter ship (template or fallback raft) and assemble into Sable SubLevel
		List<BlockPos> shipBlocks = new ArrayList<>();
		int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
		int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;

		Optional<StructureTemplate> templateOpt = overworld.getStructureManager().get(STARTER_SHIP_ID);
		if (templateOpt.isPresent() && templateOpt.get().getSize().getX() > 0 && templateOpt.get().getSize().getY() > 0 && templateOpt.get().getSize().getZ() > 0) {
			StructureTemplate template = templateOpt.get();
			Vec3i size = template.getSize();
			BlockPos origin = new BlockPos(cx - size.getX() / 2, padY + 2, cz - size.getZ() / 2);
			StructurePlaceSettings settings = new StructurePlaceSettings().setIgnoreEntities(false);
			template.placeInWorld(overworld, origin, origin, settings, overworld.random, Block.UPDATE_ALL);
			for (int dx = 0; dx < size.getX(); dx++) {
				for (int dy = 0; dy < size.getY(); dy++) {
					for (int dz = 0; dz < size.getZ(); dz++) {
						BlockPos p = origin.offset(dx, dy, dz);
						if (!overworld.getBlockState(p).isAir()) {
							shipBlocks.add(p);
							minX = Math.min(minX, p.getX());
							minY = Math.min(minY, p.getY());
							minZ = Math.min(minZ, p.getZ());
							maxX = Math.max(maxX, p.getX());
							maxY = Math.max(maxY, p.getY());
							maxZ = Math.max(maxZ, p.getZ());
						}
					}
				}
			}
		} else {
			int shipY = padY + 2;
			BlockState oak = Blocks.OAK_PLANKS.defaultBlockState();
			for (int dx = -2; dx <= 2; dx++) {
				for (int dz = -2; dz <= 2; dz++) {
					BlockPos p = new BlockPos(cx + dx, shipY, cz + dz);
					boolean corner = Math.abs(dx) == 2 && Math.abs(dz) == 2;
					overworld.setBlock(p, corner ? ironBlock : oak, Block.UPDATE_ALL);
					shipBlocks.add(p);
				}
			}
			BlockPos transponderPos = new BlockPos(cx, shipY + 1, cz + 1);
			overworld.setBlock(transponderPos, CoreBlocks.SHIP_TRANSPONDER.get().defaultBlockState(), Block.UPDATE_ALL);
			shipBlocks.add(transponderPos);

			BlockPos bedFootPos = new BlockPos(cx - 1, shipY + 1, cz);
			BlockPos bedHeadPos = new BlockPos(cx - 1, shipY + 1, cz - 1);
			overworld.setBlock(bedFootPos, Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.NORTH).setValue(BedBlock.PART, BedPart.FOOT), Block.UPDATE_ALL);
			overworld.setBlock(bedHeadPos, Blocks.RED_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.NORTH).setValue(BedBlock.PART, BedPart.HEAD), Block.UPDATE_ALL);
			shipBlocks.add(bedFootPos);
			shipBlocks.add(bedHeadPos);

			BlockPos shipChestPos = new BlockPos(cx + 1, shipY + 1, cz - 1);
			overworld.setBlock(shipChestPos, Blocks.CHEST.defaultBlockState(), Block.UPDATE_ALL);
			shipBlocks.add(shipChestPos);

			minX = cx - 2;
			minY = shipY;
			minZ = cz - 2;
			maxX = cx + 2;
			maxY = shipY + 1;
			maxZ = cz + 2;
		}

		if (CubismMod.SABLE && !shipBlocks.isEmpty()) {
			BlockPos anchor = new BlockPos(cx, padY + 2, cz);
			dev.cubism.compat.sable.SableLaunchpadHelper.assembleAndRegisterShip(
				overworld, anchor, shipBlocks, minX, minY, minZ, maxX, maxY, maxZ
			);
		}

		markPlaced(overworld);
		overworld.setDefaultSpawnPos(new BlockPos(cx + 6, padY + 1, cz + 2), 0.0F);
		LOGGER.info("Placed Overworld starter launchpad at ({}, {}, {})", cx, padY, cz);
	}

	private static boolean isAlreadyPlaced(ServerLevel overworld) {
		if (CubismMod.SABLE) {
			return dev.cubism.compat.sable.SableLaunchpadHelper.isLaunchpadPlaced(overworld.getServer());
		}
		return FallbackLaunchpadData.get(overworld).placed;
	}

	private static void markPlaced(ServerLevel overworld) {
		if (CubismMod.SABLE) {
			dev.cubism.compat.sable.SableLaunchpadHelper.markLaunchpadPlaced(overworld.getServer());
		} else {
			FallbackLaunchpadData data = FallbackLaunchpadData.get(overworld);
			data.placed = true;
			data.setDirty();
		}
	}

	private static final class FallbackLaunchpadData extends SavedData {
		private static final String NAME = "cubism_launchpad";
		private static final SavedData.Factory<FallbackLaunchpadData> FACTORY = new SavedData.Factory<>(
			FallbackLaunchpadData::new,
			(tag, reg) -> {
				FallbackLaunchpadData d = new FallbackLaunchpadData();
				d.placed = tag.getBoolean("placed");
				return d;
			}
		);
		boolean placed;

		static FallbackLaunchpadData get(ServerLevel overworld) {
			return overworld.getDataStorage().computeIfAbsent(FACTORY, NAME);
		}

		@Override
		public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
			tag.putBoolean("placed", placed);
			return tag;
		}
	}
}
