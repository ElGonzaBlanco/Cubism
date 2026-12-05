package dev.cubism.compat.sable.mixin;

import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Allows rewriting decoded move-packet coordinates after Sable resolves sublevel plot positions. */
@Mixin(ServerboundMovePlayerPacket.class)
public interface ServerboundMovePlayerPacketAccessor {
	@Mutable
	@Accessor("x")
	void cubism$setX(double x);

	@Mutable
	@Accessor("y")
	void cubism$setY(double y);

	@Mutable
	@Accessor("z")
	void cubism$setZ(double z);
}
