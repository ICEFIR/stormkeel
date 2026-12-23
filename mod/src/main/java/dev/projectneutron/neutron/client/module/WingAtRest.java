package dev.projectneutron.neutron.client.module;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.projectneutron.neutron.client.mesh.Kept;
import dev.projectneutron.neutron.client.mesh.SolidMesh;
import dev.projectneutron.neutron.module.ModuleFootEntity;
import dev.projectneutron.neutron.module.Wing;
import dev.projectneutron.neutron.module.WingShape.Pose;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Direction;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.TextureAtlasStitchedEvent;

/**
 * The solid faces of each wing at rest, kept on the graphics card. Only the wing's own renderer draws them, in the place of the ones it would
 * send, so a wing can neither be missing nor be there twice.
 */
public final class WingAtRest {
    /** All that the finished faces depend on. */
    record Look(int heard, Direction out, Pose pose, double opened, List<Integer> light, VertexFormat format) {}

    private static final Kept<ModuleFootEntity, Look, SolidMesh> KEPT = new Kept<>();

    private WingAtRest() {}

    /** `faces` writes them, counted from the foot's corner. */
    static void draw(ModuleFootEntity foot, List<Integer> light, PoseStack pose, Consumer<VertexConsumer> faces) {
        Wing wing = foot.wing();
        KEPT.of(foot, new Look(wing.heard(), wing.out(), wing.pose(), wing.opened(0), light, SolidMesh.format()), () -> new SolidMesh(faces)).draw(pose.last());
    }

    /** It stirs, and is sent anew each frame until it rests again. */
    static void stirs(ModuleFootEntity foot) {
        KEPT.drop(foot);
    }

    public static void onClientTick(ClientTickEvent.Post event) {
        KEPT.dropIf(foot -> foot.isRemoved() || foot.getLevel() != Minecraft.getInstance().level);
    }

    /** The places of the textures may be others now. */
    public static void onTextures(TextureAtlasStitchedEvent event) {
        RenderSystem.recordRenderCall(() -> KEPT.dropIf(foot -> true));
    }
}
