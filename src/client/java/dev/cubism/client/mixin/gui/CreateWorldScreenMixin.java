package dev.cubism.client.mixin.gui;

import dev.cubism.CubismMod;
import dev.cubism.client.debug.LoadTraceClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;
import java.util.OptionalLong;

@Mixin(CreateWorldScreen.class)
public abstract class CreateWorldScreenMixin {
	@Shadow @Final private WorldCreationUiState uiState;

	@Inject(method = "<init>", at = @At("TAIL"))
	private void cubism$defaultToCubePreset(
		Minecraft minecraft,
		Screen lastScreen,
		WorldCreationContext settings,
		Optional<ResourceKey<WorldPreset>> preset,
		OptionalLong seed,
		CallbackInfo ci
	) {
		if (preset.isPresent() && preset.get().equals(WorldPresets.NORMAL)) {
			this.uiState.getSettings().worldgenLoadContext()
				.lookup(Registries.WORLD_PRESET)
				.flatMap(lookup -> lookup.get(CubismMod.CUBE_PRESET))
				.ifPresent(holder -> this.uiState.setWorldType(new WorldCreationUiState.WorldTypeEntry(holder)));
		}
	}

	@Inject(method = "onCreate", at = @At("HEAD"))
	private void cubism$beginTrace(CallbackInfo ci) {
		LoadTraceClient.begin("Create World clicked");
	}
}
