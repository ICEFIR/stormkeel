package dev.projectneutron.ships.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.engine_room.flywheel.lib.visualization.VisualizationHelper;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.joml.Matrix4f;

/**
 * Static blocks of one ship as one vertex buffer per section and layer, using the vanilla block tesselator and chunk
 * shaders. Large hulls will need a cheaper mesh.
 */
final class ShipMesh {
    private static final long BUDGET_NANOS = 4_000_000;

    private final ClientShip ship;
    private final LongOpenHashSet dirty = new LongOpenHashSet();
    private final Long2ObjectOpenHashMap<Map<RenderType, VertexBuffer>> sections = new Long2ObjectOpenHashMap<>();

    ShipMesh(ClientShip ship) {
        this.ship = ship;
    }

    void markDirty(long section) {
        dirty.add(section);
    }

    LongSet sections() {
        return sections.keySet();
    }

    /** Rebuilds for a few milliseconds per frame, so that a flagship coming into sight does not freeze the game. */
    void rebuildDirty() {
        long deadline = System.nanoTime() + BUDGET_NANOS;
        for (LongIterator iterator = dirty.iterator(); iterator.hasNext() && System.nanoTime() < deadline; ) {
            long section = iterator.nextLong();
            iterator.remove();
            free(sections.remove(section));
            Map<RenderType, VertexBuffer> built = ship.level.throughEdge(() -> build(SectionPos.of(section)));
            if (!built.isEmpty()) {
                sections.put(section, built);
            }
        }
    }

    /** Whatever a model does wrong, nothing of the half-built section stays behind. */
    private Map<RenderType, VertexBuffer> build(SectionPos section) {
        Map<RenderType, VertexBuffer> result = new HashMap<>();
        Map<RenderType, ByteBufferBuilder> memory = new HashMap<>();
        boolean done = false;
        try {
            build(section, memory, result);
            done = true;
            return result;
        } finally {
            ModelBlockRenderer.clearCache();
            VertexBuffer.unbind();
            memory.values().forEach(ByteBufferBuilder::close);
            if (!done) {
                free(result);
            }
        }
    }

    private void build(SectionPos section, Map<RenderType, ByteBufferBuilder> memory, Map<RenderType, VertexBuffer> result) {
        if (ship.level.isOutsideBuildHeight(section.minBlockY()) || !ship.level.getChunkSource().hasChunk(section.x(), section.z())
            || ship.level.getChunk(section.x(), section.z()).getSection(ship.level.getSectionIndexFromSectionY(section.y())).hasOnlyAir()) {
            return;
        }
        BlockRenderDispatcher blocks = Minecraft.getInstance().getBlockRenderer();
        Map<RenderType, BufferBuilder> builders = new HashMap<>();
        PoseStack pose = new PoseStack();
        RandomSource random = RandomSource.create();
        ModelBlockRenderer.enableCaching();
        for (BlockPos pos : BlockPos.betweenClosed(section.origin(), section.origin().offset(15, 15, 15))) {
            BlockState state = ship.level.getBlockState(pos);
            if (!state.getFluidState().isEmpty()) {
                RenderType layer = ItemBlockRenderTypes.getRenderLayer(state.getFluidState());
                blocks.renderLiquid(pos, ship.level, builder(layer, memory, builders), state, state.getFluidState());
            }
            if (state.getRenderShape() != RenderShape.MODEL) {
                continue;
            }
            BakedModel model = blocks.getBlockModel(state);
            ModelData data = model.getModelData(ship.level, pos, state, ship.level.getModelData(pos));
            random.setSeed(state.getSeed(pos));
            for (RenderType layer : model.getRenderTypes(state, random, data)) {
                pose.pushPose();
                pose.translate(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15);
                blocks.renderBatched(state, pos, ship.level, pose, builder(layer, memory, builders), true, random, data, layer);
                pose.popPose();
            }
        }
        // Flywheel adds visuals when vanilla compiles a section; this is the ship's section compile.
        for (BlockEntity blockEntity : ship.level.getChunk(section.x(), section.z()).getBlockEntities().values()) {
            if (SectionPos.blockToSectionCoord(blockEntity.getBlockPos().getY()) == section.y()) {
                VisualizationHelper.tryAddBlockEntity(blockEntity);
            }
        }
        builders.forEach((layer, builder) -> {
            MeshData mesh = builder.build();
            if (mesh != null) {
                VertexBuffer buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
                result.put(layer, buffer);
                buffer.bind();
                buffer.upload(mesh);
            }
        });
    }

    private static BufferBuilder builder(RenderType layer, Map<RenderType, ByteBufferBuilder> memory, Map<RenderType, BufferBuilder> builders) {
        return builders.computeIfAbsent(layer, key -> new BufferBuilder(
            memory.computeIfAbsent(key, k -> new ByteBufferBuilder(1 << 18)), VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK
        ));
    }

    /** @param modelView world view matrix times ship rotation; {@code hostCamera} is the camera in host coordinates */
    void draw(RenderType layer, Matrix4f modelView, Matrix4f projection, Vec3 hostCamera) {
        layer.setupRenderState();
        try {
            draw(layer, RenderSystem.getShader(), modelView, projection, hostCamera);
        } finally {
            VertexBuffer.unbind();
            layer.clearRenderState();
        }
    }

    private void draw(RenderType layer, ShaderInstance shader, Matrix4f modelView, Matrix4f projection, Vec3 hostCamera) {
        shader.setDefaultUniforms(VertexFormat.Mode.QUADS, modelView, projection, Minecraft.getInstance().getWindow());
        shader.apply();
        try {
            sections.forEach((key, layers) -> {
                VertexBuffer buffer = layers.get(layer);
                if (buffer != null) {
                    BlockPos origin = SectionPos.of(key).origin();
                    if (shader.CHUNK_OFFSET != null) {
                        shader.CHUNK_OFFSET.set(
                            (float) (origin.getX() - hostCamera.x), (float) (origin.getY() - hostCamera.y), (float) (origin.getZ() - hostCamera.z)
                        );
                        shader.CHUNK_OFFSET.upload();
                    }
                    buffer.bind();
                    buffer.draw();
                }
            });
        } finally {
            if (shader.CHUNK_OFFSET != null) {
                shader.CHUNK_OFFSET.set(0f, 0f, 0f);
            }
            shader.clear();
        }
    }

    void close() {
        sections.values().forEach(ShipMesh::free);
        sections.clear();
    }

    private static void free(Map<RenderType, VertexBuffer> layers) {
        if (layers != null) {
            layers.values().forEach(VertexBuffer::close);
        }
    }
}
