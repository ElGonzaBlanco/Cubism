package dev.cubism.client.mixin.render;

import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(SectionRenderDispatcher.RenderSection.class)
public interface RenderSectionAccessor {
	@Accessor("compiled")
	AtomicReference<SectionRenderDispatcher.CompiledSection> cubism$compiled();
}
