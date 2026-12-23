package dev.projectneutron.neutron.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.projectneutron.neutron.NeutronMod;
import dev.projectneutron.neutron.block.DeckGunBlockEntity;
import dev.projectneutron.neutron.block.NeutronBlocks;
import dev.projectneutron.neutron.net.NeutronPullTriggerPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.network.PacketDistributor;

/** Draws what of a gun turns, and hands the attack key to the gun that this player mans. */
final class DeckGunRenderer implements BlockEntityRenderer<DeckGunBlockEntity> {
    private static final ModelResourceLocation HOUSING = part("deck_gun_housing");
    private static final ModelResourceLocation BARREL = part("deck_gun_barrel");
    /** So far a shot throws the barrel back, in blocks. */
    private static final float KICK = 0.35f;

    private static ModelResourceLocation part(String name) {
        return ModelResourceLocation.standalone(ResourceLocation.fromNamespaceAndPath(NeutronMod.MOD_ID, "block/" + name));
    }

    static void register(IEventBus modEventBus) {
        modEventBus.addListener((ModelEvent.RegisterAdditional event) -> {
            event.register(HOUSING);
            event.register(BARREL);
        });
        modEventBus.addListener((EntityRenderersEvent.RegisterRenderers event) ->
            event.registerBlockEntityRenderer(NeutronBlocks.DECK_GUN_ENTITY.get(), context -> new DeckGunRenderer()));
    }

    static void onAttackKey(InputEvent.InteractionKeyMappingTriggered event) {
        if (event.isAttack() && DeckGunBlockEntity.isLocalPlayerAtGun()) {
            event.setCanceled(true);
            event.setSwingHand(false);
            PacketDistributor.sendToServer(NeutronPullTriggerPayload.INSTANCE);
        }
    }

    /** The models point south. */
    @Override
    public void render(DeckGunBlockEntity gun, float partial, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        Vec3 pivot = DeckGunBlockEntity.PIVOT;
        pose.pushPose();
        pose.translate(pivot.x, pivot.y, pivot.z);
        pose.mulPose(Axis.YP.rotationDegrees(-gun.shownYaw(partial)));
        draw(HOUSING, pose, buffers, light, overlay);
        pose.mulPose(Axis.XP.rotationDegrees(-gun.shownUp(partial)));
        pose.translate(0.0f, 0.0f, -KICK * gun.shownKick(partial));
        draw(BARREL, pose, buffers, light, overlay);
        pose.popPose();
    }

    private static void draw(ModelResourceLocation part, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        Minecraft mc = Minecraft.getInstance();
        Vec3 pivot = DeckGunBlockEntity.PIVOT;
        pose.pushPose();
        pose.translate(-pivot.x, -pivot.y, -pivot.z);
        mc.getBlockRenderer().getModelRenderer().renderModel(
            pose.last(), buffers.getBuffer(RenderType.solid()), null, mc.getModelManager().getModel(part), 1.0f, 1.0f, 1.0f, light, overlay, ModelData.EMPTY, null
        );
        pose.popPose();
    }

    @Override
    public AABB getRenderBoundingBox(DeckGunBlockEntity gun) {
        return new AABB(gun.getBlockPos()).inflate(1.5);
    }
}
