package dev.cubism.gas;

import dev.cubism.CubismMod;
import dev.cubism.space.PlanetRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import net.minecraft.core.registries.Registries;

/** BlockEntity for {@link GasHarvesterBlock}: fills an 8,000 mB tank with {@code cubism:condensed_gas} on Gas Giants. */
public class GasHarvesterBlockEntity extends BlockEntity {
	private static final int CAPACITY_MB = 8000;
	private static final int BASE_RATE_MB = 5;
	private static final int MAX_SPEED_BONUS_MB = 20;
	private static final DustParticleOptions INTAKE_PARTICLE = new DustParticleOptions(new Vector3f(0.88F, 0.54F, 0.24F), 0.9F);

	private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(CubismMod.MOD_ID);
	private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(CubismMod.MOD_ID);
	private static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
		DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, CubismMod.MOD_ID);

	public static final DeferredBlock<Block> BLOCK = BLOCKS.register("gas_harvester", GasHarvesterBlock::new);
	public static final DeferredItem<Item> ITEM = ITEMS.register(
		"gas_harvester", () -> new BlockItem(BLOCK.get(), new Item.Properties())
	);
	public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<GasHarvesterBlockEntity>> TYPE =
		BLOCK_ENTITIES.register(
			"gas_harvester",
			() -> BlockEntityType.Builder.of(GasHarvesterBlockEntity::new, BLOCK.get()).build(null)
		);

	private final FluidTank tank = new FluidTank(CAPACITY_MB, stack -> stack.getFluid().isSame(GasFluids.CONDENSED_GAS.get())) {
		@Override
		protected void onContentsChanged() {
			GasHarvesterBlockEntity.this.setChanged();
			if (GasHarvesterBlockEntity.this.level != null && !GasHarvesterBlockEntity.this.level.isClientSide) {
				GasHarvesterBlockEntity.this.level.sendBlockUpdated(
					GasHarvesterBlockEntity.this.worldPosition,
					GasHarvesterBlockEntity.this.getBlockState(),
					GasHarvesterBlockEntity.this.getBlockState(),
					Block.UPDATE_CLIENTS
				);
			}
		}
	};

	private final IFluidHandler extractOnlyTank = new IFluidHandler() {
		@Override
		public int getTanks() {
			return tank.getTanks();
		}

		@Override
		public FluidStack getFluidInTank(int tankIdx) {
			return tank.getFluidInTank(tankIdx).copy();
		}

		@Override
		public int getTankCapacity(int tankIdx) {
			return tank.getTankCapacity(tankIdx);
		}

		@Override
		public boolean isFluidValid(int tankIdx, FluidStack stack) {
			return false;
		}

		@Override
		public int fill(FluidStack resource, FluidAction action) {
			return 0;
		}

		@Override
		public FluidStack drain(FluidStack resource, FluidAction action) {
			return tank.drain(resource, action);
		}

		@Override
		public FluidStack drain(int maxDrain, FluidAction action) {
			return tank.drain(maxDrain, action);
		}
	};

	public GasHarvesterBlockEntity(BlockPos pos, BlockState state) {
		super(TYPE.get(), pos, state);
	}

	public static void register(IEventBus modEventBus) {
		BLOCKS.register(modEventBus);
		ITEMS.register(modEventBus);
		BLOCK_ENTITIES.register(modEventBus);
		modEventBus.addListener((RegisterCapabilitiesEvent event) ->
			event.registerBlockEntity(
				Capabilities.FluidHandler.BLOCK,
				TYPE.get(),
				(be, side) -> side == be.getBlockState().getValue(GasHarvesterBlock.FACING)
					? null
					: be.getExtractOnlyTank()
			)
		);
	}

	public IFluidHandler getExtractOnlyTank() {
		return this.extractOnlyTank;
	}

	public int getFluidAmount() {
		return this.tank.getFluidAmount();
	}

	public int getCapacity() {
		return this.tank.getCapacity();
	}

	public static void serverTick(Level level, BlockPos pos, BlockState state, GasHarvesterBlockEntity be) {
		PlanetRegistry.PlanetEntry planet = PlanetRegistry.byDimension(level.dimension(), false);
		if (planet == null || !planet.gasGiant()) {
			return;
		}
		Direction facing = state.getValue(GasHarvesterBlock.FACING);
		BlockPos front = pos.relative(facing);
		if (!level.getBlockState(front).isAir()) {
			return;
		}
		int rate = BASE_RATE_MB;
		if (CubismMod.SABLE) {
			double speed = dev.cubism.compat.sable.SeamSubLevels.getContainingSubLevelSpeed(level, pos);
			rate += Math.min(MAX_SPEED_BONUS_MB, (int) Math.round(speed * 1.5));
		}
		int filled = be.tank.fill(new FluidStack(GasFluids.CONDENSED_GAS.get(), rate), IFluidHandler.FluidAction.EXECUTE);
		if (filled > 0 && level instanceof ServerLevel serverLevel && (level.getGameTime() & 3L) == 0L) {
			double px = pos.getX() + 0.5 + facing.getStepX() * 0.75 + (level.random.nextDouble() - 0.5) * 0.35;
			double py = pos.getY() + 0.5 + facing.getStepY() * 0.75 + (level.random.nextDouble() - 0.5) * 0.35;
			double pz = pos.getZ() + 0.5 + facing.getStepZ() * 0.75 + (level.random.nextDouble() - 0.5) * 0.35;
			serverLevel.sendParticles(INTAKE_PARTICLE, px, py, pz, 1, 0.0, 0.0, 0.0, 0.0);
		}
	}

	@Override
	protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
		super.saveAdditional(tag, registries);
		this.tank.writeToNBT(registries, tag);
	}

	@Override
	protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
		super.loadAdditional(tag, registries);
		this.tank.readFromNBT(registries, tag);
	}

	@Override
	public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
		return this.saveWithoutMetadata(registries);
	}

	@Override
	public @Nullable Packet<ClientGamePacketListener> getUpdatePacket() {
		return ClientboundBlockEntityDataPacket.create(this);
	}
}
