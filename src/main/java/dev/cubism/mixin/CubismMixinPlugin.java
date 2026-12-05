package dev.cubism.mixin;

import java.util.List;
import java.util.Set;
import net.neoforged.fml.loading.FMLLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Skips core mixins whose vanilla targets are overwritten by a loaded compat mod (e.g. Sable's PlayerList#broadcast).
 */
public final class CubismMixinPlugin implements IMixinConfigPlugin {
	private boolean sableLoaded;

	@Override
	public void onLoad(String mixinPackage) {
		this.sableLoaded = FMLLoader.getLoadingModList().getModFileById("sable") != null;
	}

	@Override
	public String getRefMapperConfig() {
		return null;
	}

	@Override
	public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
		if ("dev.cubism.mixin.tracking.PlayerListBroadcastMixin".equals(mixinClassName)) {
			return !this.sableLoaded;
		}
		return true;
	}

	@Override
	public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

	@Override
	public List<String> getMixins() {
		return null;
	}

	@Override
	public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

	@Override
	public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
