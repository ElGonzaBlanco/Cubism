package dev.cubism.client.gas;

import dev.cubism.CubismMod;
import dev.cubism.gas.SkyMantaEntity;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.resources.ResourceLocation;

/** Renderer for {@link SkyMantaEntity}. */
public class SkyMantaRenderer extends MobRenderer<SkyMantaEntity, SkyMantaModel> {
	private static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath(
		CubismMod.MOD_ID, "textures/entity/sky_manta.png"
	);

	public SkyMantaRenderer(EntityRendererProvider.Context context) {
		super(context, new SkyMantaModel(context.bakeLayer(SkyMantaModel.LAYER_LOCATION)), 0.7F);
	}

	@Override
	public ResourceLocation getTextureLocation(SkyMantaEntity entity) {
		return TEXTURE;
	}
}
