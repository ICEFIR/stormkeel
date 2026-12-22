package dev.projectneutron.ships.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.engine_room.flywheel.api.backend.RenderContext;
import dev.engine_room.flywheel.api.visualization.VisualizationManager;
import dev.engine_room.flywheel.lib.visualization.VisualizationHelper;
import dev.projectneutron.ships.ShipPose;
import net.createmod.catnip.outliner.Outliner;
import net.createmod.catnip.render.DefaultSuperRenderTypeBuffer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderBuffers;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;

/**
 * Draws ships by moving the camera instead of the ship: the level keeps its host coordinates and the camera is mapped
 * into them. Blocks, Flywheel instances and block entity renderers share one matrix, so none can lag behind another.
 */
final class ShipRenderer {
    private ShipRenderer() {}

    static void onRenderStage(RenderLevelStageEvent event) {
        var stage = event.getStage();
        boolean solid = stage == RenderLevelStageEvent.Stage.AFTER_ENTITIES;
        boolean late = stage == RenderLevelStageEvent.Stage.AFTER_PARTICLES;
        if (!solid && !late) {
            return;
        }
        float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        for (ClientShip ship : ClientShips.all()) {
            View view = new View(event, ship, ship.pose(partialTick), partialTick);
            if (solid) {
                ship.mesh.rebuildDirty();
                drawBlocks(ship, view);
                drawFlywheel(ship, view);
                drawBlockEntities(ship, view);
                drawEntities(ship, view);
                drawOutline(ship, view);
            } else {
                drawLate(ship, view);
            }
        }
    }

    /** The camera and matrices of this frame, seen from inside the ship's level. */
    private static final class View {
        final Matrix4f modelView;
        final Matrix4f worldModelView;
        final Vec3 worldCameraPos;
        final Camera worldCamera;
        final Matrix4f projection;
        final Matrix4f rotation;
        final Vec3 cameraPos;
        final HostCamera camera;
        final float partialTick;

        View(RenderLevelStageEvent event, ClientShip ship, ShipPose pose, float partialTick) {
            this.partialTick = partialTick;
            rotation = new Matrix4f().rotation(new Quaternionf(pose.rotation()));
            worldModelView = event.getModelViewMatrix();
            worldCamera = event.getCamera();
            worldCameraPos = event.getCamera().getPosition();
            modelView = new Matrix4f(event.getModelViewMatrix()).mul(rotation);
            projection = event.getProjectionMatrix();
            cameraPos = pose.toHost(event.getCamera().getPosition());
            Vec3 look = pose.directionToHost(new Vec3(event.getCamera().getLookVector()));
            camera = new HostCamera(cameraPos, look);
        }

        PoseStack poseStack() {
            PoseStack stack = new PoseStack();
            stack.mulPose(rotation);
            return stack;
        }
    }

    private static final class HostCamera extends Camera {
        HostCamera(Vec3 position, Vec3 look) {
            setRotation((float) Math.toDegrees(Math.atan2(-look.x, look.z)), (float) Math.toDegrees(-Math.asin(Math.clamp(look.y, -1, 1))));
            setPosition(position);
        }
    }

    private static void drawBlocks(ClientShip ship, View view) {
        ship.mesh.draw(RenderType.solid(), view.modelView, view.projection, view.cameraPos);
        ship.mesh.draw(RenderType.cutoutMipped(), view.modelView, view.projection, view.cameraPos);
        ship.mesh.draw(RenderType.cutout(), view.modelView, view.projection, view.cameraPos);
    }

    private record ShipRenderContext(
        LevelRenderer renderer, ClientLevel level, RenderBuffers buffers, Matrix4fc modelView, Matrix4fc projection, Matrix4fc viewProjection,
        Camera camera, float partialTick
    ) implements RenderContext {}

    private static void drawFlywheel(ClientShip ship, View view) {
        VisualizationManager manager = VisualizationManager.get(ship.level);
        if (manager == null) {
            return; // Flywheel is off, for example under a shader pack; the block entity renderers draw everything.
        }
        Minecraft minecraft = Minecraft.getInstance();
        RenderContext context = new ShipRenderContext(
            minecraft.levelRenderer, ship.level, minecraft.renderBuffers(), view.modelView, view.projection,
            new Matrix4f(view.projection).mul(view.modelView), view.camera, view.partialTick
        );
        manager.renderDispatcher().onStartLevelRender(context);
        manager.renderDispatcher().afterEntities(context);
    }

    private static void drawBlockEntities(ClientShip ship, View view) {
        Minecraft minecraft = Minecraft.getInstance();
        BlockEntityRenderDispatcher dispatcher = minecraft.getBlockEntityRenderDispatcher();
        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
        Camera worldCamera = dispatcher.camera;
        boolean flywheel = VisualizationManager.supportsVisualization(ship.level);
        dispatcher.prepare(ship.level, view.camera, null);
        // Create culls belt items against this frustum, so it must be the ship's view of the camera.
        minecraft.levelRenderer.prepareCullFrustum(view.cameraPos, view.modelView, view.projection);
        try {
            ClientFrame.run(ship, null, () -> drawBlockEntities(ship, view, dispatcher, buffers, flywheel));
            buffers.endBatch();
        } finally { // Or the world would be drawn as seen from the ship.
            dispatcher.prepare(minecraft.level, worldCamera, minecraft.hitResult);
            minecraft.levelRenderer.prepareCullFrustum(view.worldCameraPos, view.worldModelView, view.projection);
        }
    }

    private static void drawBlockEntities(
        ClientShip ship, View view, BlockEntityRenderDispatcher dispatcher, MultiBufferSource buffers, boolean flywheel
    ) {
        for (ChunkPos chunk : ChunkPos.rangeClosed(new ChunkPos(ship.origin), new ChunkPos(ship.origin.offset(ship.size))).toList()) {
            for (BlockEntity blockEntity : ship.level.getChunk(chunk.x, chunk.z).getBlockEntities().values()) {
                if (flywheel && VisualizationHelper.skipVanillaRender(blockEntity)) {
                    continue;
                }
                BlockPos pos = blockEntity.getBlockPos();
                PoseStack stack = view.poseStack();
                stack.translate(pos.getX() - view.cameraPos.x, pos.getY() - view.cameraPos.y, pos.getZ() - view.cameraPos.z);
                dispatcher.render(blockEntity, view.partialTick, stack, buffers);
            }
        }
    }

    private static void drawEntities(ClientShip ship, View view) {
        Minecraft minecraft = Minecraft.getInstance();
        EntityRenderDispatcher dispatcher = minecraft.getEntityRenderDispatcher();
        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
        boolean flywheel = VisualizationManager.supportsVisualization(ship.level);
        dispatcher.prepare(ship.level, view.camera, null);
        try {
            drawEntities(ship, view, dispatcher, buffers, flywheel);
            buffers.endBatch();
        } finally {
            dispatcher.prepare(minecraft.level, view.worldCamera, minecraft.crosshairPickEntity);
        }
    }

    private static void drawEntities(ClientShip ship, View view, EntityRenderDispatcher dispatcher, MultiBufferSource buffers, boolean flywheel) {
        for (Entity entity : ship.level.entitiesForRendering()) {
            if (flywheel && VisualizationHelper.skipVanillaRender(entity)) {
                continue;
            }
            if (entity.tickCount == 0) {
                entity.setOldPosAndRot();
            }
            Vec3 at = new Vec3(
                Mth.lerp(view.partialTick, entity.xOld, entity.getX()), Mth.lerp(view.partialTick, entity.yOld, entity.getY()),
                Mth.lerp(view.partialTick, entity.zOld, entity.getZ())
            ).subtract(view.cameraPos);
            dispatcher.render(
                entity, at.x, at.y, at.z, Mth.lerp(view.partialTick, entity.yRotO, entity.getYRot()), view.partialTick, view.poseStack(), buffers,
                dispatcher.getPackedLightCoords(entity, view.partialTick)
            );
        }
    }

    private static void drawOutline(ClientShip ship, View view) {
        ClientShips.Target target = ClientShips.target();
        if (target == null || target.ship() != ship || !(target.hit() instanceof BlockHitResult hit) || Minecraft.getInstance().options.hideGui) {
            return;
        }
        BlockPos pos = hit.getBlockPos();
        BlockState state = ship.level.getBlockState(pos);
        MultiBufferSource.BufferSource buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        LevelRenderer.renderVoxelShape(
            view.poseStack(), buffers.getBuffer(RenderType.lines()), state.getShape(ship.level, pos, CollisionContext.empty()),
            pos.getX() - view.cameraPos.x, pos.getY() - view.cameraPos.y, pos.getZ() - view.cameraPos.z, 0, 0, 0, 0.4f, true
        );
        buffers.endBatch(RenderType.lines());
    }

    private static void drawLate(ClientShip ship, View view) {
        ship.mesh.draw(RenderType.translucent(), view.modelView, view.projection, view.cameraPos);
        if (ClientShips.target() != null && ClientShips.target().ship() == ship) {
            DefaultSuperRenderTypeBuffer buffer = DefaultSuperRenderTypeBuffer.getInstance();
            try {
                Outliner.getInstance().renderOutlines(view.poseStack(), buffer, view.cameraPos, view.partialTick);
                buffer.draw();
            } finally {
                RenderSystem.enableCull();
            }
        }
    }
}
