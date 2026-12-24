package dev.projectneutron.neutron.client.module;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.projectneutron.neutron.client.mesh.KeptFaces;
import dev.projectneutron.neutron.module.StillModelEntity;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.world.phys.AABB;

/** Draws all still models of a keeper as one mesh. */
public final class StillModelRenderer implements BlockEntityRenderer<StillModelEntity> {
    private static final int FAR = 512;

    @Override
    public void render(StillModelEntity keeper, float partial, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        StillModels.Lie lie = StillModels.of(keeper);
        if (lie == null) {
            return;
        }
        if (!lie.solid.isEmpty()) {
            KeptFaces.draw(keeper, 0, lie.look, pose, buffers, 1, (at, out) -> StillModels.write(keeper, lie.solid, at.last(), out));
        }
        if (!lie.clear.isEmpty()) {
            StillModels.write(keeper, lie.clear, pose.last(), buffers.getBuffer(RenderType.translucent()));
        }
    }

    /** Its models reach out of the section of its block, which may be out of sight. */
    @Override
    public boolean shouldRenderOffScreen(StillModelEntity keeper) {
        return true;
    }

    @Override
    public int getViewDistance() {
        return FAR;
    }

    @Override
    public AABB getRenderBoundingBox(StillModelEntity keeper) {
        StillModels.Lie lie = StillModels.of(keeper);
        return lie == null ? new AABB(keeper.getBlockPos()) : lie.box;
    }
}
