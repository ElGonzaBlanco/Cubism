package dev.cubism.client.gas;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.cubism.CubismMod;
import dev.cubism.gas.SkyMantaEntity;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

/** Winged manta model for {@link SkyMantaEntity}. */
public class SkyMantaModel extends EntityModel<SkyMantaEntity> {
	public static final ModelLayerLocation LAYER_LOCATION = new ModelLayerLocation(
		ResourceLocation.fromNamespaceAndPath(CubismMod.MOD_ID, "sky_manta"), "main"
	);

	private final ModelPart root;
	private final ModelPart leftWing;
	private final ModelPart rightWing;
	private final ModelPart tail;

	public SkyMantaModel(ModelPart root) {
		this.root = root.getChild("body");
		this.leftWing = this.root.getChild("left_wing");
		this.rightWing = this.root.getChild("right_wing");
		this.tail = this.root.getChild("tail");
	}

	public static LayerDefinition createBodyLayer() {
		MeshDefinition mesh = new MeshDefinition();
		PartDefinition root = mesh.getRoot();

		PartDefinition body = root.addOrReplaceChild(
			"body",
			CubeListBuilder.create()
				.texOffs(0, 0).addBox(-4.0F, -2.0F, -6.0F, 8.0F, 3.0F, 12.0F, CubeDeformation.NONE)
				.texOffs(0, 15).addBox(-3.0F, -1.5F, -10.0F, 6.0F, 2.0F, 4.0F, CubeDeformation.NONE),
			PartPose.offset(0.0F, 20.0F, 0.0F)
		);

		body.addOrReplaceChild(
			"left_wing",
			CubeListBuilder.create()
				.texOffs(20, 15).addBox(0.0F, -0.5F, -5.0F, 12.0F, 1.0F, 10.0F, CubeDeformation.NONE),
			PartPose.offset(4.0F, -0.5F, 0.0F)
		);

		body.addOrReplaceChild(
			"right_wing",
			CubeListBuilder.create()
				.texOffs(20, 15).mirror().addBox(-12.0F, -0.5F, -5.0F, 12.0F, 1.0F, 10.0F, CubeDeformation.NONE),
			PartPose.offset(-4.0F, -0.5F, 0.0F)
		);

		body.addOrReplaceChild(
			"tail",
			CubeListBuilder.create()
				.texOffs(28, 0).addBox(-1.0F, -0.5F, 0.0F, 2.0F, 1.0F, 12.0F, CubeDeformation.NONE),
			PartPose.offset(0.0F, -0.5F, 6.0F)
		);

		return LayerDefinition.create(mesh, 64, 32);
	}

	@Override
	public void setupAnim(
		SkyMantaEntity entity, float limbSwing, float limbSwingAmount, float ageInTicks, float netHeadYaw, float headPitch
	) {
		float flap = Mth.sin(ageInTicks * 0.22F) * 0.38F;
		this.leftWing.zRot = flap;
		this.rightWing.zRot = -flap;
		this.tail.xRot = Mth.cos(ageInTicks * 0.22F) * 0.16F;
	}

	@Override
	public void renderToBuffer(PoseStack poseStack, VertexConsumer buffer, int packedLight, int packedOverlay, int color) {
		this.root.render(poseStack, buffer, packedLight, packedOverlay, color);
	}
}
