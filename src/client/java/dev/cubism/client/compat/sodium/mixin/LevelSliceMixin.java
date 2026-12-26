package dev.cubism.client.compat.sodium.mixin;

import dev.cubism.client.SeamClient;
import dev.cubism.client.render.CubeShade;
import dev.cubism.client.compat.sodium.ShadeSlice;
import dev.cubism.seam.SeamStates;
import dev.cubism.cube.SeamLayout;
import net.caffeinemc.mods.sodium.client.world.LevelSlice;
import net.caffeinemc.mods.sodium.client.world.cloned.ChunkRenderContext;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The mesher of Sodium reads blocks and light through its slice of the level. A section next to a seam reads the
 * blocks of the neighbor face as the vanilla mesher does, see {@code RenderSectionRegionMixin}, and shades the faces of
 * a block over a rounded edge by their direction to the surface, see {@link CubeShade}.
 */
@Mixin(value = LevelSlice.class, remap = false)
public abstract class LevelSliceMixin implements ShadeSlice {
	@Shadow private ClientLevel level;
	@Shadow private int originBlockX;
	@Shadow private int originBlockY;
	@Shadow private int originBlockZ;

	@Unique private final BlockPos.MutableBlockPos cubism$shadePos = new BlockPos.MutableBlockPos();
	@Unique private boolean cubism$shadeSet;
	@Unique private boolean cubism$skipSeamRead;
	@Unique private final int[] cubism$owner = new int[3];
	@Unique private final BlockPos.MutableBlockPos cubism$ownerPos = new BlockPos.MutableBlockPos();

	@Inject(method = "copyData", at = @At("TAIL"))
	private void cubism$classifySlice(ChunkRenderContext context, CallbackInfo ci) {
		SeamLayout layout = SeamClient.layout;
		if (layout == null) {
			this.cubism$skipSeamRead = true;
			return;
		}
		int x0 = this.originBlockX;
		int x1 = x0 + 47;
		int z0 = this.originBlockZ;
		int z1 = z0 + 47;
		if (layout.inSpace(x0, z0) && layout.inSpace(x1, z1)) {
			this.cubism$skipSeamRead = true;
			return;
		}
		if (layout.inRegion(x0, z0) && layout.inRegion(x1, z1)) {
			int f0 = layout.faceIndexAt(x0);
			if (f0 == layout.faceIndexAt(x1)) {
				int ox = layout.offsetX(f0);
				int maxLat = Math.max(
					Math.max(Math.abs(x0 - ox), Math.abs(x1 - ox)),
					Math.max(Math.abs(z0), Math.abs(z1))
				);
				this.cubism$skipSeamRead = this.originBlockY - layout.centerY > maxLat;
				return;
			}
		}
		this.cubism$skipSeamRead = false;
	}

	@Inject(method = "reset", at = @At("HEAD"))
	private void cubism$resetShade(CallbackInfo ci) {
		this.cubism$shadeSet = false;
		this.cubism$skipSeamRead = false;
	}

	@Override
	public void cubism$setShadePos(int x, int y, int z) {
		this.cubism$shadePos.set(x, y, z);
		this.cubism$shadeSet = true;
	}

	@Inject(method = "getShade", at = @At("RETURN"), cancellable = true)
	private void cubism$shadeOverEdge(Direction direction, boolean shade, CallbackInfoReturnable<Float> cir) {
		if (this.cubism$shadeSet && SeamClient.layout != null) {
			cir.setReturnValue(CubeShade.at(this.level, this.cubism$shadePos, direction, shade, cir.getReturnValueF()));
		}
	}

	@Inject(method = "getBlockState(III)Lnet/minecraft/world/level/block/state/BlockState;", at = @At("HEAD"), cancellable = true)
	private void cubism$readBlockAcrossSeam(int x, int y, int z, CallbackInfoReturnable<BlockState> cir) {
		if (this.cubism$skipSeamRead) {
			return;
		}
		SeamLayout layout = SeamClient.layout;
		BlockPos owner = this.cubism$ownerPos(layout, x, y, z);
		if (owner != null) {
			cir.setReturnValue(SeamStates.turnForMesh(layout, this.level.getBlockState(owner), layout.faceIndexAt(owner.getX()), layout.faceIndexAt(x)));
		}
	}

	@Inject(method = "getBrightness", at = @At("HEAD"), cancellable = true)
	private void cubism$readLightAcrossSeam(LightLayer layer, BlockPos pos, CallbackInfoReturnable<Integer> cir) {
		if (this.cubism$skipSeamRead) {
			return;
		}
		BlockPos owner = this.cubism$ownerPos(SeamClient.layout, pos.getX(), pos.getY(), pos.getZ());
		if (owner != null) {
			cir.setReturnValue(this.level.getLightEngine().getLayerListener(layer).getLightValue(owner));
		}
	}

	@Inject(method = "getRawBrightness", at = @At("HEAD"), cancellable = true)
	private void cubism$readRawLightAcrossSeam(BlockPos pos, int darkening, CallbackInfoReturnable<Integer> cir) {
		if (this.cubism$skipSeamRead) {
			return;
		}
		BlockPos owner = this.cubism$ownerPos(SeamClient.layout, pos.getX(), pos.getY(), pos.getZ());
		if (owner != null) {
			cir.setReturnValue(this.level.getLightEngine().getRawBrightness(owner, darkening));
		}
	}

	/** The position of the real block, or null when the position is inside its wedge or in no region. */
	@Unique
	private @Nullable BlockPos cubism$ownerPos(@Nullable SeamLayout layout, int x, int y, int z) {
		if (layout == null || layout.insideWedge(x, y, z)) {
			return null;
		}
		return layout.ownerStorage(x, y, z, this.cubism$owner)
			? this.cubism$ownerPos.set(this.cubism$owner[0], this.cubism$owner[1], this.cubism$owner[2])
			: null;
	}
}
