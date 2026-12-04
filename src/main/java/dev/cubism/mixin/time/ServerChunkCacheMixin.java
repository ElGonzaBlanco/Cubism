package dev.cubism.mixin.time;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.cubism.time.CubeTime;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Monsters spawn by the darkness of the local time of their chunk. */
@Mixin(ServerChunkCache.class)
public abstract class ServerChunkCacheMixin {
	@Shadow
	@Final
	ServerLevel level;

	@WrapOperation(
		method = "tickChunks",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/NaturalSpawner;spawnForChunk(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/level/chunk/LevelChunk;Lnet/minecraft/world/level/NaturalSpawner$SpawnState;ZZZ)V")
	)
	private void cubism$spawnAtLocalTime(
		ServerLevel level, LevelChunk chunk, NaturalSpawner.SpawnState state, boolean spawnFriendlies, boolean spawnEnemies, boolean spawnPersistent, Operation<Void> original
	) {
		CubeTime.at(this.level, chunk.getPos().getMiddleBlockX(), chunk.getMaxBuildHeight(), chunk.getPos().getMiddleBlockZ(), () -> original.call(level, chunk, state, spawnFriendlies, spawnEnemies, spawnPersistent));
	}
}
